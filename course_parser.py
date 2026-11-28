"""课程信息识别与结构化。

核心思路（针对矩阵式大学课表）：
    * 表格的行列关系由 pdf_reader 还原成「每个星期几一列」的单元格序列；
    * 同一星期几的单元格按页/行顺序拼接成一条文本流 —— 这样跨页被切断的
      单元格内容能自然接回去，合并单元格也不会把相邻列的教师/教室串在一起；
    * 课程以 ``(a-b节)`` 为锚点切分：锚点之前连续的「名称行」是课程名，
      锚点之后的 ``/场地:…/教师:…`` 是元数据，节次直接来自锚点本身；
    * 一个单元格里出现多门课程、课程名跨行、同一课程在不同星期重复，
      都能由这个流式解析自然覆盖。
"""
from __future__ import annotations

import re
from dataclasses import dataclass, field

from pdf_reader import PdfInfo
from timetable_parser import parse_section_marker
from week_parser import parse_weeks

# 匹配锚点行本身，用于取出「)」之后的周次表达式
_MARKER_RE = re.compile(r"[(（]\s*\d+\s*[-－—–~～]\s*\d+\s*节\s*[)）]")
_MARKER_ONE_RE = re.compile(r"[(（]\s*\d+\s*节\s*[)）]")
_NAME_SUFFIX = "*$&＊＄＆"

# 周次表达式可能被 PDF 硬换行切断，例如「…,15-」下一行是「16周/场地:…」
_DANGLING_RE = re.compile(r"[-－—–~～至]\s*$")
_CONT_RE = re.compile(r"^(\d+\s*周.*)$")

# 只保留「几乎只会出现在元数据里」的词；不要放「课程」「方式」这类可能出现在课程名里的词
_META_KEYWORDS = re.compile(r"校区|场地|教师|教学班|考核方式|学分|周学时|总学时|选课备注|授课方式|课程学时组成")
_CJK_OR_ALPHA = re.compile(r"[\u4e00-\u9fffA-Za-z]")


@dataclass
class CourseRecord:
    """一条课程安排（字段与 ImportCourseJsonModel 对齐）。"""

    name: str
    teacher: str = ""
    position: str = ""
    day: int = 1
    startSection: int = 1
    endSection: int = 1
    weeks: list[int] = field(default_factory=list)
    color: int | None = None
    remark: str | None = None
    credit: float | None = None
    isCustomTime: bool = False
    customStartTime: str | None = None
    customEndTime: str | None = None
    # 诊断信息（不写入导出 JSON）
    raw: str = ""
    weekRaw: str = ""
    page: int = 0
    flags: list[str] = field(default_factory=list)

    def as_dict(self) -> dict:
        return {
            "name": self.name,
            "teacher": self.teacher,
            "position": self.position,
            "day": self.day,
            "startSection": self.startSection,
            "endSection": self.endSection,
            "weeks": list(self.weeks),
            "isCustomTime": self.isCustomTime,
            "customStartTime": self.customStartTime,
            "customEndTime": self.customEndTime,
            "color": self.color,
            "remark": self.remark,
            "credit": self.credit,
        }

    def merge_key(self) -> tuple:
        return (
            self.name.strip(),
            self.teacher.strip(),
            self.position.strip(),
            self.day,
            self.startSection,
            self.endSection,
        )

    @classmethod
    def from_dict(cls, d: dict) -> "CourseRecord":
        return cls(
            name=str(d.get("name", "")),
            teacher=str(d.get("teacher") or ""),
            position=str(d.get("position") or ""),
            day=int(d.get("day", 1)),
            startSection=int(d.get("startSection") or 1),
            endSection=int(d.get("endSection") or d.get("startSection") or 1),
            weeks=[int(w) for w in (d.get("weeks") or [])],
            color=d.get("color"),
            remark=d.get("remark"),
            credit=d.get("credit"),
            isCustomTime=bool(d.get("isCustomTime", False)),
            customStartTime=d.get("customStartTime"),
            customEndTime=d.get("customEndTime"),
            raw=str(d.get("raw") or ""),
            flags=list(d.get("flags") or []),
        )


@dataclass
class Issue:
    level: str          # ERROR / WARN / INFO
    category: str
    message: str
    raw: str = ""

    def line(self) -> str:
        base = f"[{self.level}] {self.category}: {self.message}"
        if self.raw:
            base += f"\n    原始文本: {self.raw!r}"
        return base


@dataclass
class ParseResult:
    records: list[CourseRecord] = field(default_factory=list)
    issues: list[Issue] = field(default_factory=list)
    stats: dict = field(default_factory=dict)


# ---------------------------------------------------------------------------
# 行分类
# ---------------------------------------------------------------------------

def _is_name_line(line: str) -> bool:
    """判断一行是否属于「课程名称」而非元数据。

    教务课表的元数据行几乎都含 ``/`` 或 ``:``（字段分隔符），课程名不含。
    """
    if not line:
        return False
    if "/" in line or ":" in line or "：" in line or "," in line or "，" in line:
        return False
    if parse_section_marker(line):
        return False
    if _META_KEYWORDS.search(line):
        return False
    if re.fullmatch(r"[\d\-\s().（）]+", line):
        return False
    return bool(_CJK_OR_ALPHA.search(line))


def _strip_name_suffix(name: str) -> str:
    return name.strip().rstrip(_NAME_SUFFIX).strip()


def _marker_end(line: str) -> int | None:
    m = _MARKER_RE.search(line) or _MARKER_ONE_RE.search(line)
    return m.end() if m else None


def _extract_field(meta: str, key: str) -> str:
    m = re.search(rf"{key}\s*[:：]\s*([^/]+)", meta)
    if not m:
        return ""
    return m.group(1).strip().strip("/").strip()


def _complete_week_expr(lines: list[str], anchor_idx: int, week_expr: str) -> str:
    """接回被 PDF 硬换行切断的周次表达式。

    例：锚点行「(5-8节)4周,8-14周(双),15-」的下一行是「16周/校区:…」，
    原样解析会把「15-」当成非法片段；此处把下一行第一个「/」之前、
    以数字开头的周次文本接回去，得到「…,15-16周」。只在悬空连接符
    （- / ～ / 至）结尾时才尝试，绝不把别的行内容误拼进周次。
    """
    j = anchor_idx + 1
    while _DANGLING_RE.search(week_expr) and j < len(lines):
        cont = lines[j].split("/", 1)[0].strip()
        m = _CONT_RE.match(cont)
        if not m:
            break
        week_expr = week_expr.rstrip() + m.group(1)
        j += 1
    return week_expr


# ---------------------------------------------------------------------------
# 单个星期几的文本流解析
# ---------------------------------------------------------------------------

def _parse_day_stream(lines: list[str], day: int, total_weeks: int | None,
                      page_hint: int, issues: list[Issue]) -> list[CourseRecord]:
    markers = [i for i, line in enumerate(lines) if parse_section_marker(line)]
    if not markers:
        if any(l.strip() for l in lines):
            issues.append(Issue(
                "WARN", "无节次锚点",
                f"第 {day} 列的文本没有找到 (a-b节) 标记，无法定位节次；原文保留待人工确认",
                "\n".join(lines)[:400],
            ))
        return []

    names: list[list[str]] = []
    for idx, m in enumerate(markers):
        lower = markers[idx - 1] if idx > 0 else -1
        collected: list[str] = []
        j = m - 1
        while j > lower and len(collected) < 5 and _is_name_line(lines[j]):
            collected.insert(0, lines[j])
            j -= 1
        names.append(collected)

    records: list[CourseRecord] = []
    for idx, m in enumerate(markers):
        sec = parse_section_marker(lines[m])
        assert sec is not None
        start, end = sec

        name_lines = names[idx]
        if not name_lines:
            issues.append(Issue(
                "ERROR", "课程名缺失",
                f"第 {day} 列找到一个节次锚点，但其前面没有可识别的课程名称行；"
                f"未生成课程记录（不编造名称），请按原文人工补录",
                "\n".join(lines[max(0, m - 2): m + 4]),
            ))
            continue
        name = _strip_name_suffix("".join(name_lines))
        if not name:
            issues.append(Issue(
                "ERROR", "课程名缺失", f"第 {day} 列课程名清洗后为空；未生成课程记录",
                "\n".join(name_lines),
            ))
            continue

        # 周次表达式 = 锚点行 ")"/"节)" 之后、第一个 "/" 之前的内容
        mend = _marker_end(lines[m])
        rest = lines[m][mend:] if mend is not None else ""
        week_expr = rest.split("/", 1)[0].strip()
        if not week_expr and m + 1 < len(lines):
            nxt = lines[m + 1].split("/", 1)[0].strip()
            if re.search(r"\d+\s*周|\d+\s*[-－]\s*\d+|单周|双周", nxt):
                week_expr = nxt
        week_expr = _complete_week_expr(lines, m, week_expr)

        # 元数据：锚点行起，到下一门课名称行之前；最多 12 行防止串到别的单元格
        next_start = markers[idx + 1] - len(names[idx + 1]) if idx + 1 < len(markers) else len(lines)
        meta_end = min(next_start, m + 12)
        meta = "".join(lines[m:meta_end])
        raw = "\n".join(lines[max(0, m - len(name_lines)):meta_end])

        position = _extract_field(meta, "场地") or _extract_field(meta, "教室") or _extract_field(meta, "地点")
        teacher = _extract_field(meta, "教师")

        wk = parse_weeks(week_expr, total_weeks)
        flags: list[str] = []
        if wk.ambiguous:
            flags.append("周次歧义")
            issues.append(Issue(
                "ERROR", "周次歧义",
                f"第 {day} 列 [{name}] 的周次 {week_expr!r} 无法可靠展开：{wk.reason}；"
                f"weeks 置空并标记待确认，未自行决定",
                raw,
            ))
        if wk.out_of_range:
            flags.append("周次越界已裁剪")
            issues.append(Issue(
                "WARN", "周次越界",
                f"第 {day} 列 [{name}] 的周次 {sorted(wk.out_of_range)} 超出学期总周数 "
                f"{total_weeks}，已裁剪（不生成超范围课程）",
                week_expr,
            ))
        if not position:
            flags.append("地点未知")
            issues.append(Issue("WARN", "字段缺失", f"第 {day} 列 [{name}] 未识别到场地，position 置空字符串", raw))
        if not teacher:
            flags.append("教师未知")
            issues.append(Issue("WARN", "字段缺失", f"第 {day} 列 [{name}] 未识别到教师，teacher 置空字符串", raw))
        if start < 1 or end < start:
            flags.append("节次异常")
            issues.append(Issue("ERROR", "节次异常", f"第 {day} 列 [{name}] 节次 ({start}-{end}) 不合理", raw))

        records.append(CourseRecord(
            name=name, teacher=teacher, position=position, day=day,
            startSection=start, endSection=end, weeks=wk.weeks,
            raw=raw, weekRaw=week_expr, page=page_hint, flags=flags,
        ))
    return records


# ---------------------------------------------------------------------------
# 「其他课程」尾注（无星期、无节次，无法定位）
# ---------------------------------------------------------------------------

# 尾注格式：名称[类型标记]教师(共N周)/周次/无
# 类型标记（PDF 图例）：* 理论   $ 实验   & 实践 —— 标记后面紧跟教师姓名
_FOOTER_TEACHER_RE = re.compile(r"[*$&＊＄＆]\s*([^(/（\n]+?)\s*[（(]")
_FOOTER_NAME_RE = re.compile(r"^\s*([^*$&＊＄＆]+?)\s*[*$&＊＄＆]")
_FOOTER_WEEK_RE = re.compile(r"[/／](\d+(?:\s*[-－]\s*\d+)?\s*周[^/／]*)[/／]")


def _parse_footer(footer: str, total_weeks: int | None,
                  issues: list[Issue]) -> tuple[int, list[dict]]:
    if not footer:
        return 0, []
    entries = [e.strip() for e in re.split(r"[;；]", footer) if e.strip()]
    details: list[dict] = []
    for e in entries:
        # PDF 硬换行会把一条尾注切成多行（如「…&巩建华\n(共4周)/…」），先拼回一行
        e = e.replace("\n", "").strip()
        name = ""
        nm = _FOOTER_NAME_RE.match(e)
        if nm:
            name = nm.group(1).strip()
        teacher = ""
        tm = _FOOTER_TEACHER_RE.search(e)
        if tm:
            teacher = tm.group(1).strip()
        wm = _FOOTER_WEEK_RE.search(e)
        week_expr = wm.group(1) if wm else ""
        wk = parse_weeks(week_expr, total_weeks) if week_expr else None

        known = []
        if name:
            known.append(f"名称「{name}」")
        if teacher:
            known.append(f"教师「{teacher}」")
        if wk and wk.weeks:
            known.append(f"周次 {wk.weeks}")

        msg = ("PDF『其他课程』段落中的课程缺少星期与节次，无法放入课表网格；"
               "已保留原文、未编造位置，如需导入请通过 overrides.json 的 add 手工补充 "
               "day/startSection/endSection")
        if known:
            msg += "（已识别：" + "、".join(known) + "）"
        if name:
            msg += (f'\n    可把下面对象加入 overrides.json 的 "add" 数组（day / startSection / '
                    f'endSection 需人工补充）：\n    {{"name": "{name}", "teacher": "{teacher}", '
                    f'"position": "", "day": 1, "startSection": 1, "endSection": 2, '
                    f'"weeks": {wk.weeks if wk and wk.weeks else []}}}')
        issues.append(Issue("ERROR", "课程未定位", msg, e))
        details.append({
            "name": name,
            "teacher": teacher,
            "weeks": list(wk.weeks) if wk else [],
            "raw": e,
        })
    return len(entries), details


# ---------------------------------------------------------------------------
# 合并
# ---------------------------------------------------------------------------

def merge_records(records: list[CourseRecord], enabled: bool = True) -> list[CourseRecord]:
    """仅合并「名称/教师/地点/星期/节次」完全相同的记录，周次取并集。

    不同教师、不同地点、不同时间的同名课程绝不合并。
    """
    if not enabled:
        return list(records)
    order: list[tuple] = []
    buckets: dict[tuple, CourseRecord] = {}
    for r in records:
        key = r.merge_key()
        if key not in buckets:
            buckets[key] = r
            order.append(key)
        else:
            merged = buckets[key]
            merged.weeks = sorted(set(merged.weeks) | set(r.weeks))
            merged.flags = sorted(set(merged.flags) | set(r.flags))
            if r.raw and len(r.raw) > len(merged.raw):
                merged.raw = r.raw
    return [buckets[k] for k in order]


# ---------------------------------------------------------------------------
# 主入口
# ---------------------------------------------------------------------------

def parse(info: PdfInfo, total_weeks: int | None = 20,
          merge: bool = True) -> ParseResult:
    result = ParseResult()

    # 按星期几拼接文本流（cells 已是页序/行序）
    streams: dict[int, list[str]] = {d: [] for d in range(1, 8)}
    page_hint: dict[int, int] = {d: 0 for d in range(1, 8)}
    for c in info.cells:
        if c.day not in streams:
            continue
        streams[c.day].append(c.text)
        page_hint[c.day] = c.page

    before = 0
    marker_count = 0
    for day in range(1, 8):
        lines = [l.strip() for l in "\n".join(streams[day]).splitlines() if l.strip()]
        marker_count += sum(1 for l in lines if parse_section_marker(l))
        got = _parse_day_stream(lines, day, total_weeks, page_hint[day], result.issues)
        result.records.extend(got)
        before += len(got)

    unplaced, unplaced_details = _parse_footer(info.footer_text, total_weeks, result.issues)

    result.records = merge_records(result.records, merge)
    result.stats = {
        "marker_count": marker_count,
        "records_before_merge": before,
        "records_after_merge": len(result.records),
        "merged_count": before - len(result.records),
        "unplaced_count": unplaced,
        "unplaced_details": unplaced_details,
        "ambiguous_count": sum(1 for i in result.issues if i.level == "ERROR"),
    }

    for n in info.notes:
        result.issues.append(Issue("WARN", "PDF 读取", n, ""))
    return result
