"""学期与作息配置。

配置严格对齐源码 CourseImportExport.kt 的 CourseConfigJsonModel：

    semesterStartDate: String? = null      // YYYY-MM-DD，未知时保持 null，绝不猜测
    semesterTotalWeeks: Int = 20
    defaultClassDuration: Int = 45
    defaultBreakDuration: Int = 10
    firstDayOfWeek: Int = 1

timeSlots 对应 TimeSlotJsonModel；只有用户或 PDF 提供可靠时间时才生成。
"""
from __future__ import annotations

import json
import re
from pathlib import Path

CONFIG_KEYS = (
    "semesterStartDate",
    "semesterTotalWeeks",
    "defaultClassDuration",
    "defaultBreakDuration",
    "firstDayOfWeek",
)

# 与 Kotlin 源码一致的默认值
DEFAULT_CONFIG: dict = {
    "semesterStartDate": None,
    "semesterTotalWeeks": 20,
    "defaultClassDuration": 45,
    "defaultBreakDuration": 10,
    "firstDayOfWeek": 1,
    "timeSlots": [],
    # 本地工具专用开关（不会写进导出 JSON）
    "assignColors": True,
}

_DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")


def _coerce_config(d: dict) -> dict:
    cfg = dict(DEFAULT_CONFIG)
    for k in CONFIG_KEYS:
        if k in d and d[k] is not None:
            cfg[k] = d[k]
    if "semesterStartDate" in d and d["semesterStartDate"] is None:
        cfg["semesterStartDate"] = None
    if "timeSlots" in d and isinstance(d["timeSlots"], list):
        cfg["timeSlots"] = d["timeSlots"]
    if "assignColors" in d:
        cfg["assignColors"] = bool(d["assignColors"])

    for k in ("semesterTotalWeeks", "defaultClassDuration", "defaultBreakDuration", "firstDayOfWeek"):
        cfg[k] = int(cfg[k])
    if cfg["semesterStartDate"] is not None and not _DATE_RE.match(str(cfg["semesterStartDate"])):
        raise ValueError(f"semesterStartDate 必须为 YYYY-MM-DD，当前为 {cfg['semesterStartDate']!r}")
    if cfg["semesterTotalWeeks"] <= 0:
        raise ValueError("semesterTotalWeeks 必须为正整数")
    return cfg


def load_config(path: str | Path | None) -> dict:
    """读取 config.json；不存在时返回内置默认值。"""
    if path is None:
        return dict(DEFAULT_CONFIG)
    p = Path(path)
    if not p.exists():
        return dict(DEFAULT_CONFIG)
    with p.open("r", encoding="utf-8") as f:
        raw = json.load(f)
    # 允许两种写法：直接是配置对象，或包在 "config" 键里
    d = raw.get("config", raw) if isinstance(raw, dict) else {}
    return _coerce_config(d)


def save_config(path: str | Path, cfg: dict) -> None:
    p = Path(path)
    p.parent.mkdir(parents=True, exist_ok=True)
    payload = {k: cfg[k] for k in (*CONFIG_KEYS, "timeSlots", "assignColors")}
    with p.open("w", encoding="utf-8") as f:
        json.dump(payload, f, ensure_ascii=False, indent=2)


def config_from_template(template_path: str | Path, current: dict | None = None) -> dict:
    """从一份已有的拾光课程表 JSON（导出文件）继承 config 与 timeSlots。

    只借用「学期配置 + 作息时间」，绝不会把模板里的 courses 带进来。
    这是用户提供的可靠数据来源，不属于凭空编造。
    """
    cfg = dict(current or DEFAULT_CONFIG)
    with Path(template_path).open("r", encoding="utf-8") as f:
        doc = json.load(f)
    if not isinstance(doc, dict):
        raise ValueError("模板 JSON 顶层必须是对象")

    src = doc.get("config") or {}
    for k in CONFIG_KEYS:
        if k in src and src[k] is not None:
            cfg[k] = src[k]
    if isinstance(doc.get("timeSlots"), list) and doc["timeSlots"]:
        cfg["timeSlots"] = [
            {
                "number": int(s["number"]),
                "startTime": s["startTime"],
                "endTime": s["endTime"],
                "alias": s.get("alias"),
            }
            for s in doc["timeSlots"]
        ]
    return _coerce_config(cfg)


def prompt_config(cfg: dict) -> dict:
    """命令行交互式补充/确认学期与作息配置。"""
    print("\n--- 学期与作息配置（回车 = 采用当前值）---")
    cur_start = cfg.get("semesterStartDate") or "（未设置）"
    v = input(f"学期开始日期 YYYY-MM-DD [{cur_start}]: ").strip()
    if v:
        cfg["semesterStartDate"] = v
    elif cfg.get("semesterStartDate") is None:
        print("  ! 未提供学期开始日期，将写入 null（软件仍可导入，但周次日期显示需自行设置）")

    v = input(f"学期总周数 [{cfg['semesterTotalWeeks']}]: ").strip()
    if v:
        cfg["semesterTotalWeeks"] = int(v)
    v = input(f"单节时长(分钟) [{cfg['defaultClassDuration']}]: ").strip()
    if v:
        cfg["defaultClassDuration"] = int(v)
    v = input(f"课间休息(分钟) [{cfg['defaultBreakDuration']}]: ").strip()
    if v:
        cfg["defaultBreakDuration"] = int(v)

    slots = cfg.get("timeSlots") or []
    print(f"作息时间段：当前 {len(slots)} 段")
    if not slots:
        print("  （PDF 未提供可靠作息时间。留空是允许的：软件会使用其已有的默认作息。）")
        print("  如需填写，可直接编辑 config.json 的 timeSlots，或用 --template 从已有导出文件继承。")
    return _coerce_config(cfg)
