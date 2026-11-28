#!/usr/bin/env python3
"""拾光课表导入工具 —— 本地交互服务（点击 启动.bat 后自动打开浏览器）。

只用 Python 标准库 + PyMuPDF，全程 127.0.0.1 离线运行，不上传任何数据。
浏览器负责「浏览选择 PDF / 拖拽 / 设定 / 查看逐项校验 / 下载产物」。
"""
from __future__ import annotations

import base64
import csv
import json
import os
import sys
import tempfile
import threading
import traceback
import urllib.parse
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import fitz

# 保证能 import 同目录模块（无论从哪个盘符启动）
ROOT = Path(__file__).resolve().parent
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from config import CONFIG_KEYS, DEFAULT_CONFIG          # noqa: E402
from course_parser import CourseRecord                  # noqa: E402
from format_check import (DEFAULT_CHECK_SETTINGS, PROFILES, inspect,   # noqa: E402
                          write_report_json, write_report_txt)
from json_exporter import apply_overrides, build_document, write_json   # noqa: E402
from preview import (DAY_NAMES, write_errors_txt, write_preview_csv)   # noqa: E402
from validator import validate                                          # noqa: E402
from week_parser import parse_weeks                                     # noqa: E402
from wecom_sync import (build_public_report, merge_courses, parse_wecom_json,  # noqa: E402
                        report_lines)

OUT_DIR = ROOT / "输出"
SETTINGS_PATH = ROOT / "settings.json"
WEB_INDEX = ROOT / "web" / "index.html"
ADDRESS_FILE = ROOT / "访问地址.txt"
MAX_BODY = 60 * 1024 * 1024

OUTPUT_NAMES = ("schedule.json", "preview.csv", "errors.txt",
                "format_check.txt", "format_check.json",
                "公选课计分.csv", "公选课计分.txt")


# ---------------------------------------------------------------------------
# 设定持久化
# ---------------------------------------------------------------------------

def default_settings() -> dict:
    cfg = {k: DEFAULT_CONFIG[k] for k in CONFIG_KEYS}
    return {
        "config": cfg,
        "timeSlots": [],
        "assignColors": True,
        "formatCheck": dict(DEFAULT_CHECK_SETTINGS),
    }


def load_settings() -> dict:
    base = default_settings()
    if SETTINGS_PATH.exists():
        try:
            raw = json.loads(SETTINGS_PATH.read_text(encoding="utf-8"))
            if isinstance(raw.get("config"), dict):
                base["config"].update({k: v for k, v in raw["config"].items() if k in CONFIG_KEYS})
            if isinstance(raw.get("timeSlots"), list):
                base["timeSlots"] = raw["timeSlots"]
            if "assignColors" in raw:
                base["assignColors"] = bool(raw["assignColors"])
            if isinstance(raw.get("formatCheck"), dict):
                base["formatCheck"].update(raw["formatCheck"])
        except Exception as exc:
            print(f"[WARN] 读取 settings.json 失败，使用默认设定: {exc}")
    return base


def save_settings(payload: dict) -> dict:
    cur = load_settings()
    if isinstance(payload.get("config"), dict):
        for k in CONFIG_KEYS:
            if k in payload["config"]:
                cur["config"][k] = payload["config"][k]
    if isinstance(payload.get("timeSlots"), list):
        cur["timeSlots"] = payload["timeSlots"]
    if "assignColors" in payload:
        cur["assignColors"] = bool(payload["assignColors"])
    if isinstance(payload.get("formatCheck"), dict):
        cur["formatCheck"].update(payload["formatCheck"])
    SETTINGS_PATH.write_text(json.dumps(cur, ensure_ascii=False, indent=2), encoding="utf-8")
    return cur


# ---------------------------------------------------------------------------
# 业务流水线
# ---------------------------------------------------------------------------

def _decode_files(files: list, tmp: Path, suffix: str = ".pdf") -> list[Path]:
    out: list[Path] = []
    for f in files or []:
        if not isinstance(f, dict) or not f.get("data"):
            continue
        name = Path(str(f.get("name") or "upload")).name
        if not name.lower().endswith(suffix):
            name = name + suffix
        try:
            data = base64.b64decode(str(f["data"]), validate=True)
        except Exception as exc:
            raise ValueError(f"文件 {name} 的编码数据无效：{exc}") from exc
        p = tmp / name
        n = 1
        while p.exists():
            p = tmp / f"{Path(name).stem}_{n}{Path(name).suffix}"
            n += 1
        p.write_bytes(data)
        out.append(p)
    return out


def _effective_config(options: dict, settings: dict) -> dict:
    cfg = dict(settings["config"])
    src = options.get("config") or {}
    for k in CONFIG_KEYS:
        if k in src and src[k] not in (None, ""):
            cfg[k] = src[k]
        elif k == "semesterStartDate" and src.get(k) == "":
            cfg[k] = None
    cfg["semesterTotalWeeks"] = int(cfg["semesterTotalWeeks"] or 20)
    for k in ("defaultClassDuration", "defaultBreakDuration", "firstDayOfWeek"):
        cfg[k] = int(cfg[k])
    if isinstance(options.get("timeSlots"), list):
        cfg["timeSlots"] = options["timeSlots"]
    else:
        cfg["timeSlots"] = settings.get("timeSlots") or []
    cfg["assignColors"] = bool(options.get("assignColors", settings.get("assignColors", True)))
    return cfg


def _process(pdf: Path, out_dir: Path, options: dict, settings: dict,
             generate: bool) -> dict:
    check_settings = dict(settings.get("formatCheck") or DEFAULT_CHECK_SETTINGS)
    check_settings.update(options.get("formatCheck") or {})
    enabled = bool(check_settings.get("enabled", True))
    strict = bool(check_settings.get("strict", True))
    allow_warn = bool(check_settings.get("allowWarn", True))
    force = bool(options.get("force", False))

    cfg = _effective_config(options, settings)
    total_weeks = int(cfg["semesterTotalWeeks"])

    info, result, check = inspect(
        pdf,
        settings=check_settings,
        total_weeks=total_weeks,
        ocr=not bool(options.get("noOcr", False)),
        merge=bool(options.get("merge", True)),
    )

    out_dir.mkdir(parents=True, exist_ok=True)
    # outputs 里统一存「相对输出目录」的路径，供 /api/download 使用
    rel_dir = "" if out_dir.resolve() == OUT_DIR.resolve() else out_dir.name

    def rel(name: str) -> str:
        return f"{rel_dir}/{name}" if rel_dir else name

    # 体检报告无论是否生成都落盘，方便人工查看「为什么被拦下」
    # 浏览器上传的文件落在临时目录，报告里只展示原始文件名，避免误导
    write_report_txt(out_dir / "format_check.txt", check, pdf.name + "（浏览器上传）")
    write_report_json(out_dir / "format_check.json", check)

    proceed = True
    if enabled and not force:
        proceed = check.can_proceed(strict=strict, allow_warn=allow_warn)

    item: dict = {
        "name": pdf.name,
        "pages": info.page_count,
        "kind": info.kind,
        "check": check.as_dict(),
        "checkEnabled": enabled,
        "strict": strict,
        "force": force,
        "proceed": proceed,
        "outDir": str(out_dir.relative_to(ROOT)).replace("\\", "/"),
        "outputs": [],
        "stats": {
            "courses": len(result.records),
            "uniqueNames": len({r.name.strip() for r in result.records if r.name.strip()}),
            "failures": len(result.issues),
            "conflicts": 0,
            "jsonValid": None,
        },
    }

    if not proceed:
        item["message"] = (
            f"格式体检未通过（{check.verdict}，FAIL {check.fail_count} 项）。"
            "严格模式已阻止生成。可调整设定后重试，或点击『仍要强制生成』。"
        )
        item["outputs"] = [rel("format_check.txt"), rel("format_check.json")]
        return item

    doc = build_document(result.records, cfg, assign_colors=cfg["assignColors"])
    overrides = options.get("overrides")
    if isinstance(overrides, dict) and overrides:
        doc = apply_overrides(doc, overrides)
        item["overridesApplied"] = True

    report = validate(doc, issues=result.issues, parse_stats=result.stats)
    json_check = {
        "ok": report.ok,
        "errors": report.errors,
        "warnings": report.warnings,
        "conflicts": report.conflicts,
        "stats": report.stats,
    }
    item["json"] = json_check
    item["stats"].update({
        "courses": report.stats.get("courses", len(result.records)),
        "uniqueNames": report.stats.get("unique_names", item["stats"]["uniqueNames"]),
        "conflicts": report.conflict_course_count,
        "jsonValid": report.ok,
    })
    item["courses"] = [
        {
            "no": i + 1,
            "name": c.get("name", ""),
            "teacher": c.get("teacher", ""),
            "position": c.get("position", ""),
            "day": c.get("day"),
            "dayName": DAY_NAMES[c["day"]] if 1 <= int(c.get("day") or 0) <= 7 else str(c.get("day")),
            "section": f"{c.get('startSection')}-{c.get('endSection')}",
            "weeks": c.get("weeks", []),
        }
        for i, c in enumerate(doc["courses"])
    ]
    # PDF 尾注「其他课程」：已解析出名称/教师/周次，但缺星期与节次（供简单界面补录）
    item["unplaced"] = [
        {"name": d.get("name", ""), "teacher": d.get("teacher", ""),
         "weeks": d.get("weeks", []), "raw": d.get("raw", "")}
        for d in (result.stats.get("unplaced_details") or [])
    ]
    item["issues"] = [
        {"level": i.level, "category": i.category, "message": i.message, "raw": i.raw[:400]}
        for i in result.issues
    ]

    if generate:
        write_json(out_dir / "schedule.json", doc)
        write_preview_csv(out_dir / "preview.csv", result, report)
        write_errors_txt(out_dir / "errors.txt", result, report, info.page_count,
                         pdf.name + "（浏览器上传）")
        item["outputs"] = [rel(n) for n in (
            "schedule.json", "preview.csv", "errors.txt",
            "format_check.txt", "format_check.json",
        )]
        if not report.ok:
            item["message"] = (
                "已生成文件，但最终 JSON 校验未通过：请勿直接导入，"
                "先按 errors.txt / 校验错误列表修正后用纠错补丁重新生成。"
            )
        else:
            item["message"] = "生成完成，JSON 校验通过，可直接导入拾光课程表。"
    else:
        item["outputs"] = [rel("format_check.txt"), rel("format_check.json")]
        item["message"] = (
            "仅体检完成（未生成 schedule.json）。"
            f"体检结论 {check.verdict}；预估可解析 {len(result.records)} 条课程记录。"
        )
    return item


# ---------------------------------------------------------------------------
# 简单界面：编辑后的课程列表 → 校验 → 写 schedule.json
# ---------------------------------------------------------------------------

def export_edited(payload: dict) -> dict:
    """接收浏览器里编辑好的课程列表，校验后直接生成可导入的 schedule.json。

    课程字段支持 weeks（整数数组）或 weeksText（"1-16"、"1-8,10-16"、"单周" 等表达式）。
    学期 config / 作息 timeSlots 沿用 settings.json 中的默认设定。
    """
    settings = load_settings()
    cfg = _effective_config({}, settings)
    total_weeks = int(cfg["semesterTotalWeeks"])

    raw_courses = payload.get("courses") or []
    if not isinstance(raw_courses, list) or not raw_courses:
        return {"ok": False, "error": "课程列表为空，请至少保留一门课程"}

    errors: list[str] = []
    records: list[CourseRecord] = []
    for i, c in enumerate(raw_courses, 1):
        if not isinstance(c, dict):
            continue
        name = str(c.get("name") or "").strip()
        if not name:
            errors.append(f"第 {i} 行缺少课程名称")
            continue
        try:
            day = int(c.get("day"))
            if not 1 <= day <= 7:
                raise ValueError
        except (TypeError, ValueError):
            errors.append(f"「{name}」的星期不合法（请选周一~周日）")
            continue
        try:
            ss = int(c.get("startSection"))
            se = int(c.get("endSection"))
            if ss < 1 or se < ss:
                raise ValueError
        except (TypeError, ValueError):
            errors.append(f"「{name}」的节次不合法（结束节次不能早于开始节次）")
            continue

        weeks = None
        if isinstance(c.get("weeks"), list):
            try:
                weeks = sorted({int(w) for w in c["weeks"]})
            except (TypeError, ValueError):
                weeks = None
        if weeks is None:
            wtext = str(c.get("weeksText") or "").strip()
            if not wtext:
                errors.append(f"「{name}」的周次为空（例如填 1-16 或 1-8,10-16）")
                continue
            wk = parse_weeks(wtext, total_weeks)
            if wk is None or not wk.weeks:
                msg = f"「{name}」的周次「{wtext}」无法识别"
                if wk is not None and wk.reason:
                    msg += f"：{wk.reason}"
                errors.append(msg)
                continue
            weeks = wk.weeks

        remark = str(c.get("remark") or "").strip() or None
        records.append(CourseRecord(
            name=name, teacher=str(c.get("teacher") or "").strip(),
            position=str(c.get("position") or "").strip(),
            day=day, startSection=ss, endSection=se, weeks=weeks,
            remark=remark,
        ))

    if errors:
        return {"ok": False, "error": "；".join(errors[:6])}
    if not records:
        return {"ok": False, "error": "没有可保存的课程"}

    doc = build_document(records, cfg, assign_colors=cfg["assignColors"])
    report = validate(doc)
    write_json(OUT_DIR / "schedule.json", doc)
    return {
        "ok": True,
        "jsonValid": report.ok,
        "errors": report.errors,
        "warnings": report.warnings,
        "conflicts": report.conflicts,
        "stats": {
            "courses": len(records),
            "uniqueNames": len({r.name.strip() for r in records}),
            "conflicts": len(report.conflicts),
        },
    }


def handle_request(payload: dict, generate: bool) -> dict:
    files = payload.get("files") or []
    if not files:
        return {"ok": False, "error": "请先选择至少一个 PDF 课表文件"}
    if len(files) > 20:
        return {"ok": False, "error": "一次最多处理 20 个 PDF"}

    options = payload.get("options") or {}
    settings = load_settings()
    results: list[dict] = []
    with tempfile.TemporaryDirectory(prefix="sgs_upload_") as td:
        tmp = Path(td)
        try:
            pdfs = _decode_files(files, tmp, ".pdf")
        except ValueError as exc:
            return {"ok": False, "error": str(exc)}
        if not pdfs:
            return {"ok": False, "error": "没有收到有效的 PDF 数据"}

        multi = len(pdfs) > 1
        for pdf in pdfs:
            out_dir = OUT_DIR / pdf.stem if multi else OUT_DIR
            try:
                results.append(_process(pdf, out_dir, options, settings, generate))
            except Exception as exc:
                out_dir.mkdir(parents=True, exist_ok=True)
                (out_dir / "errors.txt").write_text(
                    f"[ERROR] 处理失败: {type(exc).__name__}: {exc}\n{traceback.format_exc()}\n",
                    encoding="utf-8",
                )
                fatal_rel = "" if out_dir.resolve() == OUT_DIR.resolve() else out_dir.name
                results.append({
                    "name": pdf.name, "proceed": False, "fatal": True,
                    "outDir": str(out_dir.relative_to(ROOT)).replace("\\", "/"),
                    "outputs": [f"{fatal_rel}/errors.txt" if fatal_rel else "errors.txt"],
                    "message": f"处理失败：{type(exc).__name__}: {exc}",
                    "stats": {}, "courses": [], "issues": [],
                })
                traceback.print_exc()

    blocked = [r for r in results if not r.get("proceed")]
    return {
        "ok": True,
        "generate": generate,
        "outputDir": str(OUT_DIR),
        "files": results,
        "blocked": bool(blocked),
        "blockedNames": [r["name"] for r in blocked],
        "version": "2.0",
    }


# ---------------------------------------------------------------------------
# 企业微信 JSON 同步：只处理用户粘贴的文本，不联网、不留原文
# ---------------------------------------------------------------------------

def wecom_parse(payload: dict) -> dict:
    text = payload.get("jsonText") or payload.get("text") or ""
    if not isinstance(text, str):
        return {"ok": False, "error": "粘贴内容必须是文本"}
    try:
        total_weeks = int(payload.get("totalWeeks") or 0) or None
    except (TypeError, ValueError):
        total_weeks = None
    try:
        result = parse_wecom_json(text, total_weeks)
    except ValueError as exc:
        return {"ok": False, "error": str(exc)}
    data = result.to_dict()
    if not data["ok"]:
        return data
    existing = payload.get("existingCourses") or []
    if isinstance(existing, list) and existing:
        merged = merge_courses(existing, data["courses"])
        data["courses"] = merged
        data["publicElectives"] = build_public_report(merged)
        data["merged"] = True
    return data


def _write_public_report(report: dict, out_dir: Path) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    lines = report_lines(report)
    (out_dir / "公选课计分.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    with (out_dir / "公选课计分.csv").open("w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(["课程名称", "课程性质", "学分", "成绩", "绩点", "学期", "周次"])
        for r in report.get("detail") or []:
            w.writerow([r.get("name"), r.get("nature"), r.get("credit"),
                        r.get("grade"), r.get("gradePoint"), r.get("term"), r.get("weeksText")])
        w.writerow([])
        w.writerow(["合计", f"{report.get('total', 0)} 门", report.get("credit", 0)])


def wecom_export(payload: dict) -> dict:
    """把界面里核对过的课程写成拾光 JSON + 公选课计分报告。"""
    settings = load_settings()
    cfg = _effective_config({}, settings)
    raw = payload.get("courses") or []
    if not isinstance(raw, list) or not raw:
        return {"ok": False, "error": "课程列表为空，请至少保留一门课程"}
    errors: list[str] = []
    records: list[CourseRecord] = []
    for i, c in enumerate(raw, 1):
        if not isinstance(c, dict):
            continue
        name = str(c.get("name") or "").strip()
        if not name:
            errors.append(f"第 {i} 行缺少课程名称")
            continue
        try:
            day = int(c.get("day"))
            if not 1 <= day <= 7:
                raise ValueError
        except (TypeError, ValueError):
            errors.append(f"「{name}」的星期不合法")
            continue
        try:
            ss, se = int(c.get("startSection")), int(c.get("endSection"))
            if ss < 1 or se < ss:
                raise ValueError
        except (TypeError, ValueError):
            errors.append(f"「{name}」的节次不合法")
            continue
        weeks = c.get("weeks")
        if isinstance(weeks, list):
            try:
                weeks = sorted({int(w) for w in weeks})
            except (TypeError, ValueError):
                weeks = None
        else:
            weeks = None
        if not weeks:
            wk = parse_weeks(str(c.get("weeksText") or ""), int(cfg["semesterTotalWeeks"]))
            weeks = wk.weeks if wk.ok else None
        if not weeks:
            errors.append(f"「{name}」的周次为空或无法识别")
            continue
        remark_parts = []
        if c.get("teacher"):
            remark_parts.append(f"教师：{c['teacher']}")
        if c.get("position"):
            remark_parts.append(f"地点：{c['position']}")
        for issue in (c.get("issues") or []):
            remark_parts.append(str(issue))
        records.append(CourseRecord(
            name=name, teacher=str(c.get("teacher") or "").strip(),
            position=str(c.get("position") or "").strip(),
            day=day, startSection=ss, endSection=se, weeks=weeks,
            remark="；".join(remark_parts) or None,
        ))
    if errors:
        return {"ok": False, "error": "；".join(errors[:6])}
    if not records:
        return {"ok": False, "error": "没有可保存的课程"}

    out_dir = OUT_DIR / "企业微信同步"
    doc = build_document(records, cfg, assign_colors=cfg["assignColors"])
    report = validate(doc)
    write_json(out_dir / "schedule.json", doc)
    public = payload.get("publicElectives")
    if not isinstance(public, dict):
        public = build_public_report(raw)
    _write_public_report(public, out_dir)
    rel = "企业微信同步"
    return {
        "ok": True,
        "jsonValid": report.ok,
        "errors": report.errors,
        "warnings": report.warnings,
        "conflicts": report.conflicts,
        "outputDir": str(out_dir),
        "files": [
            {"path": f"{rel}/schedule.json", "label": "schedule.json"},
            {"path": f"{rel}/公选课计分.csv", "label": "公选课计分.csv"},
            {"path": f"{rel}/公选课计分.txt", "label": "公选课计分.txt"},
        ],
        "stats": {
            "courses": len(records),
            "uniqueNames": len({r.name.strip() for r in records}),
            "conflicts": len(report.conflicts),
        },
    }


# ---------------------------------------------------------------------------
# HTTP
# ---------------------------------------------------------------------------

class Server(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True


class Handler(BaseHTTPRequestHandler):
    server_version = "ShiGuangImporter/2.0"

    def log_message(self, fmt: str, *args) -> None:
        print("[HTTP] " + (fmt % args))

    # ---- 基础响应 ----
    def _send(self, code: int, body: bytes, ctype: str, extra: dict | None = None) -> None:
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        for k, v in (extra or {}).items():
            self.send_header(k, v)
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def _json(self, obj: dict, code: int = 200) -> None:
        self._send(code, json.dumps(obj, ensure_ascii=False).encode("utf-8"),
                   "application/json; charset=utf-8")

    def _body(self) -> dict:
        try:
            n = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            n = 0
        if n <= 0:
            return {}
        if n > MAX_BODY:
            raise ValueError("请求体过大（超过 60MB）")
        raw = self.rfile.read(n)
        return json.loads(raw.decode("utf-8")) if raw else {}

    # ---- GET ----
    def do_GET(self) -> None:
        u = urllib.parse.urlparse(self.path)
        p = u.path
        try:
            if p in ("/", "/index.html"):
                body = WEB_INDEX.read_bytes()
                self._send(200, body, "text/html; charset=utf-8")
                return
            if p == "/advanced.html":
                body = (ROOT / "web" / "advanced.html").read_bytes()
                self._send(200, body, "text/html; charset=utf-8")
                return
            if p == "/api/status":
                self._json({
                    "ok": True,
                    "version": "2.0",
                    "root": str(ROOT),
                    "outputDir": str(OUT_DIR),
                    "python": sys.version.split()[0],
                    "pymupdf": getattr(fitz, "VersionBind", "unknown"),
                    "port": self.server.server_address[1],
                    "settings": load_settings(),
                    "profiles": [{"id": k, "label": v["label"]} for k, v in PROFILES.items()],
                })
                return
            if p == "/api/download":
                q = urllib.parse.parse_qs(u.query)
                rel = (q.get("path") or [""])[0]
                target = (OUT_DIR / rel).resolve()
                if OUT_DIR.resolve() not in target.parents and target != OUT_DIR.resolve():
                    self._json({"ok": False, "error": "非法路径"}, 400)
                    return
                if not target.is_file() or target.name not in OUTPUT_NAMES:
                    self._json({"ok": False, "error": "文件不存在或不允许下载"}, 404)
                    return
                data = target.read_bytes()
                quoted = urllib.parse.quote(target.name)
                self._send(200, data, "application/octet-stream", {
                    "Content-Disposition": f"attachment; filename*=UTF-8''{quoted}",
                })
                return
            if p == "/api/open-folder":
                OUT_DIR.mkdir(parents=True, exist_ok=True)
                os.startfile(str(OUT_DIR))  # noqa: S606 - 仅本地用户主动点击
                self._json({"ok": True})
                return
            self._json({"ok": False, "error": "未知接口"}, 404)
        except Exception as exc:
            self._json({"ok": False, "error": f"{type(exc).__name__}: {exc}"}, 500)

    # ---- POST ----
    def do_POST(self) -> None:
        u = urllib.parse.urlparse(self.path)
        try:
            payload = self._body()
            if u.path == "/api/check":
                self._json(handle_request(payload, generate=False))
            elif u.path == "/api/generate":
                self._json(handle_request(payload, generate=True))
            elif u.path == "/api/export-edited":
                self._json(export_edited(payload))
            elif u.path == "/api/wecom-parse":
                self._json(wecom_parse(payload))
            elif u.path == "/api/wecom-export":
                self._json(wecom_export(payload))
            elif u.path == "/api/settings":
                self._json({"ok": True, "settings": save_settings(payload)})
            elif u.path == "/api/shutdown":
                self._json({"ok": True, "message": "服务已停止，可以关闭本窗口"})
                threading.Thread(target=self.server.shutdown, daemon=True).start()
            else:
                self._json({"ok": False, "error": "未知接口"}, 404)
        except Exception as exc:
            traceback.print_exc()
            self._json({"ok": False, "error": f"{type(exc).__name__}: {exc}"}, 500)


def main() -> int:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    if not WEB_INDEX.exists():
        print(f"[ERROR] 找不到界面文件: {WEB_INDEX}")
        return 1
    httpd = Server(("127.0.0.1", 0), Handler)
    port = httpd.server_address[1]
    url = f"http://127.0.0.1:{port}/"
    ADDRESS_FILE.write_text(
        f"拾光课表导入工具 本地地址：{url}\n"
        "（此文件仅作备用：正常情况下双击 启动.bat 会自动打开浏览器）\n",
        encoding="utf-8",
    )
    print("=" * 66)
    print("  拾光课表导入工具 · 本地交互服务已启动")
    print(f"  访问地址: {url}")
    print(f"  输出目录: {OUT_DIR}")
    print("  全程离线运行，仅监听 127.0.0.1，不会上传任何文件。")
    print("  关闭此窗口，或点击网页右上角『退出工具』即可停止。")
    print("=" * 66)
    if os.environ.get("SGS_NO_BROWSER") == "1":
        print("[INFO] 已设置 SGS_NO_BROWSER=1，跳过自动打开浏览器（用于自动化测试）。")
    else:
        try:
            webbrowser.open(url)
        except Exception as exc:
            print(f"[WARN] 未能自动打开浏览器（{exc}），请手动打开: {url}")
    try:
        httpd.serve_forever(poll_interval=0.3)
    except KeyboardInterrupt:
        pass
    finally:
        httpd.server_close()
        try:
            ADDRESS_FILE.unlink()
        except OSError:
            pass
    print("服务已停止。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
