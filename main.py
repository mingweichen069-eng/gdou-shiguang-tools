#!/usr/bin/env python3
"""PDF 大学课表 -> 拾光课程表（ShiGuangSchedule）单课表 JSON 导入文件。

用法示例：
    python main.py --pdf D:\\DestTop\\KEBIAO.pdf --template D:\\DestTop\\shiguangschedule_xxx.json --yes
    python main.py --pdf ./pdfs --yes                    # 批量
    python main.py --pdf KEBIAO.pdf --edit              # 交互式逐条纠错

产物（每个 PDF）：
    schedule.json   可直接导入拾光课程表
    preview.csv     课程识别结果，便于人工检查
    errors.txt      识别失败 / 歧义 / 冲突记录
    edits.json      交互纠错补丁（可用 --overrides 复现）
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

import config as config_mod
from course_parser import parse
from json_exporter import COURSE_FIELDS, apply_overrides, build_document, write_json
from pdf_reader import read_pdf
from preview import (DAY_NAMES, render_conflicts, render_grid, write_errors_txt,
                     write_preview_csv)
from validator import validate

HERE = Path(__file__).resolve().parent


# ---------------------------------------------------------------------------
# 交互纠错
# ---------------------------------------------------------------------------

_EDITABLE_INT = {"day", "startSection", "endSection"}


def _print_course_table(doc: dict) -> None:
    print("\n  序号 | 星期 | 节次   | 课程名称                       | 教师   | 地点")
    print("  " + "-" * 100)
    for i, c in enumerate(doc["courses"], start=1):
        day = DAY_NAMES[c["day"]] if 1 <= c.get("day", 0) <= 7 else c.get("day")
        print(
            f"  {i:>4} | {day}  | "
            f"{str(c.get('startSection')) + '-' + str(c.get('endSection')):<6} | "
            f"{str(c.get('name', ''))[:30]:<30} | "
            f"{str(c.get('teacher', ''))[:6]:<6} | {str(c.get('position', ''))[:20]}"
        )


def interactive_edit(doc: dict) -> dict:
    """逐条修改，不必重新处理整个 PDF。返回可持久化的 overrides 补丁。"""
    overrides: dict = {"set": {}, "drop": [], "add": []}
    while True:
        _print_course_table(doc)
        print("\n  格式: <序号> <字段>=<值>   例如: 3 teacher=张三  |  5 weeks=1,2,3  |  7 drop")
        print("  可改字段: name teacher position day startSection endSection weeks")
        cmd = input("  回车结束 / 输入修改: ").strip()
        if not cmd:
            break
        parts = cmd.split(None, 1)
        if len(parts) < 2 or not parts[0].isdigit():
            print("  ! 格式不对，请按 '<序号> <字段>=<值>' 输入")
            continue
        idx_s, expr = parts
        idx = int(idx_s)
        if not (1 <= idx <= len(doc["courses"])):
            print(f"  ! 序号超出范围 1..{len(doc['courses'])}")
            continue
        if expr.strip() == "drop":
            overrides["drop"].append(idx)
            print(f"  已标记删除 #{idx}")
            continue
        if "=" not in expr:
            print("  ! 缺少 '='")
            continue
        field, value = expr.split("=", 1)
        field, value = field.strip(), value.strip()
        if field not in COURSE_FIELDS:
            print(f"  ! 不支持的字段 {field!r}")
            continue
        if field in _EDITABLE_INT:
            try:
                value = int(value)
            except ValueError:
                print("  ! 该字段需要整数")
                continue
        elif field == "weeks":
            value = [int(x) for x in value.replace("，", ",").split(",") if x.strip().isdigit()]
        elif field == "color":
            value = None if value.lower() in ("null", "none", "") else int(value)
        overrides["set"].setdefault(str(idx), {})[field] = value
        doc["courses"][idx - 1][field] = value  # 立即反映在预览里
        print(f"  已修改 #{idx}.{field}")
    return overrides


# ---------------------------------------------------------------------------
# 单个 PDF 的处理流水线
# ---------------------------------------------------------------------------

def process_one(pdf_path: Path, out_dir: Path, args, base_cfg: dict) -> dict:
    out_dir.mkdir(parents=True, exist_ok=True)
    print(f"\n{'=' * 72}\n处理: {pdf_path}\n{'=' * 72}")

    info = read_pdf(pdf_path, ocr=not args.no_ocr)
    print(f"PDF 类型: {info.kind} | 页数: {info.page_count} | 识别单元格: {len(info.cells)}")

    cfg = dict(base_cfg)
    if args.template:
        cfg = config_mod.config_from_template(args.template, cfg)
        print(f"已从模板继承 config/timeSlots: {args.template}")
    if args.start_date:
        cfg["semesterStartDate"] = args.start_date
    if args.total_weeks:
        cfg["semesterTotalWeeks"] = args.total_weeks
    if not args.yes:
        cfg = config_mod.prompt_config(cfg)
    total_weeks = cfg["semesterTotalWeeks"]

    result = parse(info, total_weeks=total_weeks, merge=not args.no_merge)
    print(f"节次锚点 {result.stats['marker_count']} 个 -> 课程记录 {result.stats['records_after_merge']} 条"
          f"（合并 {result.stats['merged_count']} 条）")
    print(f"待确认/异常 {len(result.issues)} 条，其中未定位课程 {result.stats['unplaced_count']} 条")

    doc = build_document(
        result.records, cfg,
        combo_schedule=None,
        assign_colors=cfg.get("assignColors", True),
    )

    if args.overrides and args.overrides.exists():
        with args.overrides.open("r", encoding="utf-8") as f:
            doc = apply_overrides(doc, json.load(f))
        print(f"已应用纠错补丁: {args.overrides}")

    if args.edit and not args.yes:
        print("\n--- 课程预览 ---")
        print(render_grid(result.records))
        edits = interactive_edit(doc)
        if any(edits[k] for k in edits):
            edit_path = out_dir / "edits.json"
            edit_path.write_text(json.dumps(edits, ensure_ascii=False, indent=2), encoding="utf-8")
            print(f"纠错补丁已保存到 {edit_path}（下次用 --overrides 传入即可复现）")

    # 校验（生成文件前必须执行）
    report = validate(doc, issues=result.issues, parse_stats=result.stats)
    print(f"JSON 校验: {'PASS' if report.ok else 'FAIL'}")
    for e in report.errors:
        print(f"  [ERROR] {e}")
    for w in report.warnings[:10]:
        print(f"  [WARN ] {w}")
    print(render_conflicts(report, result.records))

    json_path = out_dir / "schedule.json"
    csv_path = out_dir / "preview.csv"
    err_path = out_dir / "errors.txt"
    write_json(json_path, doc)
    write_preview_csv(csv_path, result, report)
    write_errors_txt(err_path, result, report, info.page_count, str(pdf_path))

    stats = {
        "pdf": str(pdf_path),
        "pages": info.page_count,
        "kind": info.kind,
        "courses": report.stats.get("courses", 0),
        "unique_names": report.stats.get("unique_names", 0),
        "failures": len(result.issues),
        "conflicts": report.conflict_course_count,
        "json_valid": report.ok,
        "outputs": [str(json_path), str(csv_path), str(err_path)],
    }
    print("\n--- 统计 ---")
    print(f"  PDF 总页数              : {stats['pages']}")
    print(f"  识别出的课程记录数量    : {stats['courses']}")
    print(f"  识别出的课程名称数量    : {stats['unique_names']}")
    print(f"  识别失败/待确认数量     : {stats['failures']}")
    print(f"  存在冲突的课程数量      : {stats['conflicts']}")
    print(f"  JSON 校验结果           : {'PASS' if stats['json_valid'] else 'FAIL'}")
    print(f"  输出                    : {json_path}")
    return stats


# ---------------------------------------------------------------------------
# CLI
# ---------------------------------------------------------------------------

def collect_pdfs(inputs: list[str]) -> list[Path]:
    files: list[Path] = []
    for raw in inputs:
        p = Path(raw)
        if p.is_dir():
            files.extend(sorted(p.glob("*.pdf")))
            files.extend(sorted(p.glob("*.PDF")))
        elif p.is_file():
            files.append(p)
        else:
            print(f"! 找不到输入: {p}", file=sys.stderr)
    # 去重并保持顺序
    seen, out = set(), []
    for p in files:
        k = str(p.resolve())
        if k not in seen:
            seen.add(k)
            out.append(p)
    return out


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(
        description="把 PDF 大学课表转换为拾光课程表可直接导入的单课表 JSON",
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    ap.add_argument("--pdf", nargs="+", required=True, help="PDF 文件路径或含 PDF 的目录（可多个 = 批量）")
    ap.add_argument("--out", default=str(HERE / "output"), help="输出目录（默认 ./output）")
    ap.add_argument("--config", default=str(HERE / "config.json"), help="学期与作息配置 JSON")
    ap.add_argument("--template", help="已有的拾光导出 JSON，仅继承其 config 与 timeSlots（不带入 courses）")
    ap.add_argument("--overrides", type=Path, help="人工纠错补丁 JSON")
    ap.add_argument("--start-date", help="学期开始日期 YYYY-MM-DD（覆盖配置）")
    ap.add_argument("--total-weeks", type=int, help="学期总周数（覆盖配置）")
    ap.add_argument("--yes", action="store_true", help="非交互，直接采用当前配置并生成")
    ap.add_argument("--edit", action="store_true", help="交互式逐条修改课程（结果保存为 edits.json）")
    ap.add_argument("--no-merge", action="store_true", help="不合并同课程同时间同教师的周次")
    ap.add_argument("--no-ocr", action="store_true", help="禁用扫描页 OCR 兜底")
    args = ap.parse_args(argv)

    pdfs = collect_pdfs(args.pdf)
    if not pdfs:
        print("没有找到任何 PDF 文件", file=sys.stderr)
        return 2

    base_cfg = config_mod.load_config(args.config)
    out_root = Path(args.out)
    all_stats = []
    failed = 0
    for pdf in pdfs:
        out_dir = out_root if len(pdfs) == 1 else out_root / pdf.stem
        try:
            all_stats.append(process_one(pdf, out_dir, args, base_cfg))
        except Exception as exc:  # 单个文件失败不影响批量
            failed += 1
            print(f"!! 处理 {pdf} 失败: {type(exc).__name__}: {exc}", file=sys.stderr)
            (out_dir / "errors.txt").write_text(
                f"[ERROR] 处理失败: {type(exc).__name__}: {exc}\n", encoding="utf-8"
            )

    if len(pdfs) > 1:
        print(f"\n{'=' * 72}\n批量汇总: {len(pdfs)} 个 PDF，成功 {len(all_stats)}，失败 {failed}")
        for s in all_stats:
            print(f"  {Path(s['pdf']).name}: {s['courses']} 条课程, "
                  f"冲突 {s['conflicts']}, 校验 {'PASS' if s['json_valid'] else 'FAIL'}")
        (out_root / "summary.json").write_text(
            json.dumps(all_stats, ensure_ascii=False, indent=2), encoding="utf-8"
        )

    return 0 if failed == 0 and all(s["json_valid"] for s in all_stats) else 1


if __name__ == "__main__":
    raise SystemExit(main())
