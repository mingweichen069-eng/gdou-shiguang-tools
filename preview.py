"""人工检查用的课表预览、CSV、异常报告。"""
from __future__ import annotations

import csv
import datetime
from pathlib import Path

from course_parser import CourseRecord, Issue, ParseResult
from timetable_parser import format_weeks
from validator import ValidationReport

DAY_NAMES = ["", "周一", "周二", "周三", "周四", "周五", "周六", "周日"]

CSV_HEADER = [
    "序号", "状态", "课程名称", "教师", "上课地点", "星期",
    "开始节次", "结束节次", "周次(展开)", "周次原文", "异常标记",
]


def write_preview_csv(path: str | Path, result: ParseResult,
                      report: ValidationReport | None = None) -> None:
    conflict_ids: set[int] = set()
    if report:
        for c in report.conflicts:
            conflict_ids.add(c["a"])
            conflict_ids.add(c["b"])

    p = Path(path)
    p.parent.mkdir(parents=True, exist_ok=True)
    # utf-8-sig 便于 Windows Excel 直接打开不乱码
    with p.open("w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(CSV_HEADER)
        for i, r in enumerate(result.records, start=1):
            status = "冲突" if i in conflict_ids else ("待确认" if any("歧义" in x or "异常" in x for x in r.flags) else "OK")
            w.writerow([
                i, status, r.name, r.teacher, r.position, DAY_NAMES[r.day] if 1 <= r.day <= 7 else r.day,
                r.startSection, r.endSection, ",".join(map(str, r.weeks)), r.weekRaw,
                ";".join(r.flags),
            ])
        for issue in result.issues:
            if issue.category == "课程未定位":
                w.writerow([
                    "-", "未定位（见 errors.txt）", issue.raw[:60], "", "", "",
                    "", "", "", "", "缺少星期与节次",
                ])


def render_grid(records: list[CourseRecord], limit: int = 20) -> str:
    """输出按天/节次的文本网格，便于在终端快速核对布局。"""
    grid: dict[tuple[int, int], list[str]] = {}
    for r in records:
        for s in range(r.startSection, r.endSection + 1):
            grid.setdefault((r.day, s), []).append(r.name)
    out = ["  节次 | " + " | ".join(DAY_NAMES[1:])]
    for s in range(1, limit + 1):
        if not any((d, s) in grid for d in range(1, 8)):
            continue
        cells = []
        for d in range(1, 8):
            names = grid.get((d, s), [])
            cells.append(names[0][:8] if names else "-")
        out.append(f"  {s:>3}  | " + " | ".join(cells))
    return "\n".join(out)


def render_conflicts(report: ValidationReport, records: list[CourseRecord]) -> str:
    if not report.conflicts:
        return "无时间冲突"
    lines = [f"检测到 {len(report.conflicts)} 组重叠（已全部保留，未自动去重）："]
    for c in report.conflicts[:20]:
        lines.append(
            f"  #{c['a']} {c['nameA']}  ×  #{c['b']} {c['nameB']} "
            f"| {DAY_NAMES[c['day']]} 第{c['section']}节 | 重叠周次 {c['weeks']}"
        )
    return "\n".join(lines)


def write_errors_txt(path: str | Path, result: ParseResult, report: ValidationReport,
                     page_count: int, pdf_path: str) -> None:
    p = Path(path)
    p.parent.mkdir(parents=True, exist_ok=True)
    lines = [
        "拾光课程表导入工具 —— 识别异常 / 待确认记录",
        f"源 PDF : {pdf_path}",
        f"页数   : {page_count}",
        f"生成时间: {datetime.datetime.now().strftime('%Y-%m-%d %H:%M:%S')}",
        "",
        "说明：以下记录均保留了 PDF 原始文本。工具不会编造缺失信息，也不会自动删除冲突课程。",
        "可通过 overrides.json（或 --edit 交互修改）单独修正，无需重新处理整个 PDF。",
        "",
        "=" * 70,
        f"识别问题共 {len(result.issues)} 条：",
        "=" * 70,
    ]
    if not result.issues:
        lines.append("（无）")
    for i, issue in enumerate(result.issues, start=1):
        lines.append(f"\n{i:>3}. {issue.line()}")

    lines += ["", "=" * 70, "校验结果", "=" * 70]
    lines.append(f"JSON 校验: {'PASS' if report.ok else 'FAIL'}")
    for e in report.errors:
        lines.append(f"  [ERROR] {e}")
    for w in report.warnings:
        lines.append(f"  [WARN ] {w}")
    if report.conflicts:
        lines.append("")
        lines.append(render_conflicts(report, result.records))

    lines += ["", "=" * 70, "统计", "=" * 70]
    lines.append(f"PDF 总页数              : {page_count}")
    lines.append(f"识别出的课程记录数量    : {report.stats.get('courses', 0)}")
    lines.append(f"识别出的课程名称数量    : {report.stats.get('unique_names', 0)}")
    lines.append(f"识别失败/待确认记录数量 : {len(result.issues)}")
    lines.append(f"存在冲突的课程数量      : {report.conflict_course_count}")
    lines.append(f"JSON 校验结果           : {'PASS' if report.ok else 'FAIL'}")
    lines.append(f"合并的重复记录数量      : {result.stats.get('merged_count', 0)}")
    lines.append(f"未定位课程数量          : {result.stats.get('unplaced_count', 0)}")

    p.write_text("\n".join(lines) + "\n", encoding="utf-8")
