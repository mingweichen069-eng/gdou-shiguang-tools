"""JSON 格式与业务规则校验。

严格复刻源码 CourseConversionRepository.kt 的 validateTimeSlotsOrThrow()：
  * 编号必须从 1 连续递增
  * 时间格式 ^(0[0-9]|1[0-9]|2[0-3]):[0-5][0-9]$
  * 开始 < 结束
  * 相邻时间段不得重叠（start < 上一段 end 即报错）

冲突只提示、绝不自动去重（真实选课可能确实存在时间重叠）。
"""
from __future__ import annotations

import datetime
import json
import re
from dataclasses import dataclass, field

from course_parser import Issue
from timetable_parser import is_hhmm, to_minutes

TOP_KEYS = ("courses", "timeSlots", "config", "comboSchedule")
REQUIRED_COURSE_KEYS = ("name", "teacher", "position", "day")
_DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")


@dataclass
class ValidationReport:
    errors: list[str] = field(default_factory=list)
    warnings: list[str] = field(default_factory=list)
    conflicts: list[dict] = field(default_factory=list)
    stats: dict = field(default_factory=dict)

    @property
    def ok(self) -> bool:
        return not self.errors

    @property
    def conflict_course_count(self) -> int:
        idx: set[int] = set()
        for c in self.conflicts:
            idx.add(c["a"])
            idx.add(c["b"])
        return len(idx)


def _validate_time_slots(slots: list, report: ValidationReport) -> None:
    if not isinstance(slots, list):
        report.errors.append("timeSlots 必须是数组")
        return
    if not slots:
        return  # 源码：空数组直接放行，沿用软件已有作息
    try:
        ordered = sorted(slots, key=lambda s: int(s["number"]))
    except (KeyError, TypeError, ValueError):
        report.errors.append("timeSlots 存在非法 number")
        return

    last_end = -1
    for i, slot in enumerate(ordered):
        expected = i + 1
        num = slot.get("number")
        if num != expected:
            report.errors.append(
                f"时间段编号不连续或未从 1 开始：第 {i + 1} 项 number={num!r}，应为 {expected}"
            )
        start, end = slot.get("startTime"), slot.get("endTime")
        if not is_hhmm(start) or not is_hhmm(end):
            report.errors.append(f"时间段 {num} 时间格式错误（必须 HH:mm）：{start!r}-{end!r}")
            continue
        sm, em = to_minutes(start), to_minutes(end)
        if sm >= em:
            report.errors.append(f"时间段 {num} 的开始时间必须早于结束时间：{start}-{end}")
        if last_end != -1 and sm < last_end:
            report.errors.append(f"时间段 {num} 与上一段重叠：{start} < 上一段结束")
        last_end = em
    for key in ("number", "startTime", "endTime", "alias"):
        for i, slot in enumerate(slots):
            if key not in slot:
                report.warnings.append(f"timeSlots[{i}] 缺少 {key} 字段")


def _validate_course(c: dict, i: int, total_weeks: int, max_section: int,
                     report: ValidationReport) -> None:
    tag = f"courses[{i}]"
    if not isinstance(c, dict):
        report.errors.append(f"{tag} 不是对象")
        return
    for k in REQUIRED_COURSE_KEYS:
        if k not in c:
            report.errors.append(f"{tag} 缺少必填字段 {k}")
        elif k != "day" and not isinstance(c[k], str):
            report.errors.append(f"{tag}.{k} 必须是字符串")

    day = c.get("day")
    if not isinstance(day, int) or isinstance(day, bool) or not 1 <= day <= 7:
        report.errors.append(f"{tag}.day 必须在 1-7 之间，当前为 {day!r}")

    weeks = c.get("weeks")
    if not isinstance(weeks, list) or any(not isinstance(w, int) or isinstance(w, bool) for w in weeks):
        report.errors.append(f"{tag}.weeks 必须是整数数组，当前为 {weeks!r}")
    else:
        if not weeks:
            report.warnings.append(f"{tag} ({c.get('name')}) weeks 为空 —— 周次歧义，待人工确认")
        bad = [w for w in weeks if w < 1 or w > total_weeks]
        if bad:
            report.errors.append(f"{tag}.weeks 超出学期范围 1..{total_weeks}：{bad}")
        if weeks != sorted(set(weeks)):
            report.warnings.append(f"{tag}.weeks 未排序或存在重复：{weeks}")

    ss, es = c.get("startSection"), c.get("endSection")
    if not isinstance(ss, int) or not isinstance(es, int):
        report.errors.append(f"{tag} startSection/endSection 必须是整数")
    elif ss < 1 or es < ss or es > max_section:
        report.errors.append(
            f"{tag} 节次不合理：{ss}-{es}（允许 1..{max_section}）"
        )

    if c.get("isCustomTime"):
        a, b = c.get("customStartTime"), c.get("customEndTime")
        if not is_hhmm(a) or not is_hhmm(b):
            report.errors.append(f"{tag} 自定义时间格式错误（必须 HH:mm）：{a!r}-{b!r}")
        elif to_minutes(a) >= to_minutes(b):
            report.errors.append(f"{tag} 自定义开始时间必须早于结束时间")
    else:
        if c.get("customStartTime") not in (None,) or c.get("customEndTime") not in (None,):
            report.warnings.append(f"{tag} 非自定义时间却携带 customStartTime/EndTime")

    if not str(c.get("name") or "").strip():
        report.errors.append(f"{tag}.name 不能为空")
    color = c.get("color")
    if color is not None and (not isinstance(color, int) or color < 0):
        report.errors.append(f"{tag}.color 必须是非负整数或 null")


def _find_conflicts(courses: list[dict], report: ValidationReport) -> None:
    for i in range(len(courses)):
        a = courses[i]
        for j in range(i + 1, len(courses)):
            b = courses[j]
            if a.get("day") != b.get("day"):
                continue
            try:
                if max(a["startSection"], b["startSection"]) > min(a["endSection"], b["endSection"]):
                    continue
            except (KeyError, TypeError):
                continue
            common = sorted(set(a.get("weeks") or []) & set(b.get("weeks") or []))
            if not common:
                continue
            report.conflicts.append({
                "a": i + 1, "b": j + 1,
                "day": a.get("day"),
                "section": f"{a.get('startSection')}-{a.get('endSection')}",
                "weeks": common,
                "nameA": a.get("name"), "nameB": b.get("name"),
            })


def validate(doc: dict, issues: list[Issue] | None = None,
            parse_stats: dict | None = None) -> ValidationReport:
    report = ValidationReport()

    # 1. 标准 json 模块可解析
    try:
        reparsed = json.loads(json.dumps(doc, ensure_ascii=False))
    except (TypeError, ValueError) as exc:
        report.errors.append(f"JSON 不能被标准 json 模块解析：{exc}")
        return report

    # 2. 顶层结构
    for k in TOP_KEYS:
        if k not in reparsed:
            report.errors.append(f"顶层缺少 {k}")
    if not isinstance(reparsed.get("courses"), list):
        report.errors.append("courses 必须是数组")

    cfg = reparsed.get("config") or {}
    if not isinstance(cfg, dict):
        report.errors.append("config 必须是对象")
        cfg = {}
    total_weeks = cfg.get("semesterTotalWeeks", 20)
    if not isinstance(total_weeks, int) or total_weeks <= 0:
        report.errors.append(f"config.semesterTotalWeeks 必须是正整数，当前 {total_weeks!r}")
        total_weeks = 20
    start_date = cfg.get("semesterStartDate")
    if start_date is not None:
        if not _DATE_RE.match(str(start_date)):
            report.errors.append(f"config.semesterStartDate 必须为 YYYY-MM-DD，当前 {start_date!r}")
        else:
            try:
                datetime.date.fromisoformat(str(start_date))
            except ValueError:
                report.errors.append(f"config.semesterStartDate 不是合法日期：{start_date!r}")
    for k in ("defaultClassDuration", "defaultBreakDuration"):
        if not isinstance(cfg.get(k), int) or cfg[k] < 0:
            report.errors.append(f"config.{k} 必须是非负整数（分钟）")
    if cfg.get("firstDayOfWeek") not in (1, 7):
        report.warnings.append(f"config.firstDayOfWeek 建议为 1 或 7，当前 {cfg.get('firstDayOfWeek')!r}")

    # 3. 时间段（对齐 Kotlin 校验）
    _validate_time_slots(reparsed.get("timeSlots") or [], report)
    slots = [s for s in (reparsed.get("timeSlots") or []) if isinstance(s, dict)]
    max_section = len(slots) if slots else 20

    # 4. 课程
    courses = reparsed.get("courses") if isinstance(reparsed.get("courses"), list) else []
    for i, c in enumerate(courses):
        _validate_course(c, i + 1, total_weeks, max_section, report)

    # 5. 冲突（只提示，不删除）
    _find_conflicts(courses, report)
    if report.conflicts:
        report.warnings.append(
            f"检测到 {len(report.conflicts)} 组时间/周次重叠，涉及 {report.conflict_course_count} 条课程；"
            f"已保留全部课程，请人工确认是否为真实选课安排"
        )

    # 6. 无法解释的数据丢失检查
    if parse_stats:
        markers = parse_stats.get("marker_count", 0)
        parsed = parse_stats.get("records_before_merge", 0)
        if markers != parsed:
            report.errors.append(
                f"存在无法解释的课程数据丢失：识别到 {markers} 个节次锚点，只生成 {parsed} 条记录"
            )
        final = parse_stats.get("records_after_merge", 0)
        report.stats["merged_records"] = parse_stats.get("merged_count", 0)
        report.stats["unplaced_courses"] = parse_stats.get("unplaced_count", 0)

    if issues:
        report.stats["issue_count"] = len(issues)
        report.stats["error_issue_count"] = sum(1 for x in issues if x.level == "ERROR")

    report.stats.update({
        "courses": len(courses),
        "unique_names": len({str(c.get("name", "")).strip() for c in courses if isinstance(c, dict)}),
        "time_slots": len(slots),
        "total_weeks": total_weeks,
    })
    return report
