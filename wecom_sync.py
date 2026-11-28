"""企业微信手机端教务系统课表 JSON → 本地脱敏解析。

设计原则：
1. 不联网、不保存原始粘贴文本、不接触学号与密码。
2. 宽进：兼容正方 kbList、裸数组、中文键、嵌套包装、附加说明文字。
3. 学生身份字段（xsxx / 学号 / 姓名 /  phone 等）在解析阶段直接丢弃。
4. 周次复用 week_parser，遇到歧义只报告、不猜测。
5. 课程输出字段与 json_exporter.COURSE_FIELDS 一致，可直接交给现有流程。
"""
from __future__ import annotations

import json
import re
from dataclasses import dataclass, field
from typing import Any

from week_parser import parse_weeks

# ---------------------------------------------------------------------------
# 字段别名（手机端阉割版可能只保留其中一部分）
# ---------------------------------------------------------------------------

ALIASES: dict[str, tuple[str, ...]] = {
    "name": ("kcmc", "xskcmc", "courseName", "course_name", "课程名称", "课程名", "课程", "name", "kcm"),
    "teacher": ("xm", "jsxm", "jskxm", "teacherName", "teacher", "任课教师", "教师", "老师"),
    "day": ("xqj", "xqjmc", "weekday", "dayOfWeek", "day", "星期", "星期几", "周几", "xq"),
    "periods": ("jc", "jcs", "skjc", "periods", "section", "节次", "节", "上课节次"),
    "weeks": ("zcd", "zcmc", "zcdmc", "weeks", "week", "周次", "周数", "周"),
    "position": ("cdmc", "jxdd", "classroom", "location", "room", "place", "地点", "教室", "上课地点"),
    "credit": ("xf", "credit", "credits", "学分"),
    "nature": ("kcxzmc", "kcxz", "kclxmc", "courseNature", "nature", "课程性质", "课程类型", "类别"),
    "grade": ("cj", "zcj", "bfzcj", "grade", "score", "成绩", "分数"),
    "gradePoint": ("jd", "gradePoint", "grade_point", "绩点"),
    "term": ("xnxqmc", "xnmmc", "xqmmc", "term", "semester", "学年学期", "学期", "学年"),
    "code": ("kch", "kch_id", "courseCode", "course_code", "课程代码", "课程编号"),
}

# 整块丢掉的学生身份对象；以及逐字段丢弃的个人信息键
IDENTITY_BLOCKS = ("xsxx", "studentInfo", "student_info", "student", "userInfo", "user_info", "xsjbxx")
IDENTITY_KEYS = (
    "xh", "sxh", "学号", "studentId", "student_id", "id", "身份证", "sfzh", "idcard",
    "姓名", "name", "xm", "手机", "手机号", "phone", "tel", "email", "邮箱",
    "bir", "csny", "出生日期", "xz", "学院", "专业", "bj", "班级", "zy", "yxmc",
)
# 注意：xm 在课程对象里是「教师姓名」，只有在身份块里才是学生姓名。
# 因此逐字段脱敏只作用于非课程对象（见 _strip_identity）。

PUBLIC_ELECTIVE_PATTERNS = (
    "公选", "公共选修", "公共任选", "全校选修", "通识", "公共课", "任选课",
)

DAY_MAP = {
    "一": 1, "二": 2, "三": 3, "四": 4, "五": 5, "六": 6, "日": 7, "天": 7,
    "1": 1, "2": 2, "3": 3, "4": 4, "5": 5, "6": 6, "7": 7,
    "mon": 1, "tue": 2, "wed": 3, "thu": 4, "fri": 5, "sat": 6, "sun": 7,
}


@dataclass
class WeComCourse:
    """一门课，字段已归一化；weeks 为解析后的整数数组。"""

    name: str = ""
    teacher: str = ""
    position: str = ""
    day: int | None = None
    start_section: int | None = None
    end_section: int | None = None
    weeks: list[int] = field(default_factory=list)
    weeks_text: str = ""
    credit: str = ""
    nature: str = ""
    grade: str = ""
    grade_point: str = ""
    term: str = ""
    code: str = ""
    issues: list[str] = field(default_factory=list)

    @property
    def is_public_elective(self) -> bool:
        s = self.nature
        return bool(s) and any(p in s for p in PUBLIC_ELECTIVE_PATTERNS)

    def to_row(self) -> dict:
        return {
            "name": self.name,
            "teacher": self.teacher,
            "position": self.position,
            "day": self.day,
            "startSection": self.start_section,
            "endSection": self.end_section,
            "weeks": list(self.weeks),
            "weeksText": self.weeks_text,
            "credit": self.credit,
            "nature": self.nature,
            "grade": self.grade,
            "gradePoint": self.grade_point,
            "term": self.term,
            "code": self.code,
            "issues": list(self.issues),
            "publicElective": self.is_public_elective,
        }


@dataclass
class ParseResult:
    ok: bool = False
    format_name: str = ""
    courses: list[WeComCourse] = field(default_factory=list)
    issues: list[str] = field(default_factory=list)
    dropped_fields: list[str] = field(default_factory=list)
    stats: dict = field(default_factory=dict)
    public_electives: dict = field(default_factory=dict)

    def to_dict(self) -> dict:
        return {
            "ok": self.ok,
            "format": self.format_name,
            "courses": [c.to_row() for c in self.courses],
            "issues": self.issues,
            "droppedFields": self.dropped_fields,
            "stats": self.stats,
            "publicElectives": self.public_electives,
        }


# ---------------------------------------------------------------------------
# 脱敏
# ---------------------------------------------------------------------------

def _strip_identity(obj: Any, dropped: set[str]) -> Any:
    """递归丢弃学生身份信息；课程对象里的教师字段保留。"""
    if isinstance(obj, list):
        return [_strip_identity(x, dropped) for x in obj]
    if not isinstance(obj, dict):
        return obj
    for key in IDENTITY_BLOCKS:
        if key in obj:
            obj.pop(key, None)
            dropped.add(key)
    out: dict[str, Any] = {}
    is_course = any(a in obj for a in ALIASES["name"])
    for k, v in obj.items():
        lk = str(k).lower()
        if not is_course and any(lk == s.lower() or s in str(k) for s in IDENTITY_KEYS):
            dropped.add(str(k))
            continue
        out[k] = _strip_identity(v, dropped)
    return out


# ---------------------------------------------------------------------------
# 取值与归一化
# ---------------------------------------------------------------------------

def _get(item: dict, key: str) -> Any:
    for alias in ALIASES.get(key, ()):  # 精确匹配优先
        if alias in item and item[alias] not in (None, ""):
            return item[alias]
    lower = {str(k).lower(): v for k, v in item.items()}
    for alias in ALIASES.get(key, ()):
        v = lower.get(alias.lower())
        if v not in (None, ""):
            return v
    return None


def _text(v: Any) -> str:
    if v is None:
        return ""
    if isinstance(v, (list, tuple)):
        return " ".join(_text(x) for x in v).strip()
    if isinstance(v, dict):
        return ""
    return str(v).strip()


def _parse_day(v: Any) -> int | None:
    if isinstance(v, int) and 1 <= v <= 7:
        return v
    s = _text(v).lower()
    m = re.search(r"(?:星期|周|礼拜)?([一二三四五六日天1-7]|mon|tue|wed|thu|fri|sat|sun)", s)
    return DAY_MAP.get(m.group(1)) if m else None


def _parse_periods(v: Any) -> tuple[int | None, int | None, str]:
    """返回 (开始节, 结束节, 问题说明)。"""
    if isinstance(v, dict):
        a = v.get("startSection") or v.get("start") or v.get("ksjc")
        b = v.get("endSection") or v.get("end") or v.get("jsjc")
        if a is not None and b is not None:
            try:
                return int(a), int(b), ""
            except (TypeError, ValueError):
                return None, None, f"节次无法识别：{v}"
    s = _text(v)
    if not s:
        return None, None, ""
    nums = [int(x) for x in re.findall(r"\d+", s)]
    if not nums:
        return None, None, f"节次无法识别：{s!r}"
    if re.search(r"\d+\s*[-—–至~～]\s*\d+", s) or len(nums) == 1:
        lo, hi = min(nums), max(nums)
    elif len(nums) == 2:
        lo, hi = sorted(nums)
        return lo, hi, f"节次 {s!r} 不连续，拾光只能表示连续区间，已按 {lo}-{hi} 写入"
    else:
        lo, hi = min(nums), max(nums)
        return lo, hi, f"节次 {s!r} 含多个片段，已按 {lo}-{hi} 写入"
    return lo, hi, ""


def _parse_weeks(v: Any, total_weeks: int | None) -> tuple[list[int], str, str]:
    """返回 (周次数组, 原文, 问题说明)。"""
    if isinstance(v, (list, tuple)):
        out: set[int] = set()
        for x in v:
            try:
                out.add(int(x))
            except (TypeError, ValueError):
                return [], "", f"周次列表含非法值：{x!r}"
        return sorted(out), ",".join(str(x) for x in sorted(out)), ""
    s = _text(v)
    if not s:
        return [], "", ""
    r = parse_weeks(s, total_weeks)
    if not r.ok:
        return [], s, f"周次「{s}」无法识别：{r.reason}"
    extra = ""
    if r.out_of_range:
        extra = f"周次 {r.out_of_range} 超出学期总周数，已忽略"
    return r.weeks, s, extra


def _find_course_list(obj: Any, depth: int = 0) -> tuple[list[dict], str]:
    """递归找出最像课程列表的数组，返回 (列表, 发现路径)。"""
    if depth > 6:
        return [], ""
    if isinstance(obj, list):
        dicts = [x for x in obj if isinstance(x, dict)]
        if dicts and sum(1 for d in dicts if any(a in d for a in ALIASES["name"])) >= max(1, len(dicts) // 2):
            return dicts, "list"
        for x in dicts:
            found, path = _find_course_list(x, depth + 1)
            if found:
                return found, path
        return [], ""
    if isinstance(obj, dict):
        for key in ("kbList", "courses", "courseList", "kbListMobile", "items", "rows", "list", "data", "result"):
            if key in obj:
                found, path = _find_course_list(obj[key], depth + 1)
                if found:
                    return found, f"{key}.{path}" if path else key
        for v in obj.values():
            if isinstance(v, (dict, list)):
                found, path = _find_course_list(v, depth + 1)
                if found:
                    return found, path
    return [], ""


def _extract_json(text: str) -> Any:
    """从可能带前后说明文字的粘贴内容里剥出 JSON。"""
    s = (text or "").strip()
    if not s:
        raise ValueError("粘贴内容为空")
    try:
        return json.loads(s)
    except json.JSONDecodeError:
        pass
    for opener, closer in (("{", "}"), ("[", "]")):
        start = s.find(opener)
        end = s.rfind(closer)
        if start >= 0 and end > start:
            try:
                return json.loads(s[start:end + 1])
            except json.JSONDecodeError:
                continue
    raise ValueError("没有找到合法的 JSON；请确认复制的是接口返回的 JSON 原文")


# ---------------------------------------------------------------------------
# 公选课计分
# ---------------------------------------------------------------------------

def _credit_number(s: str) -> float:
    m = re.search(r"\d+(?:\.\d+)?", s or "")
    return float(m.group(0)) if m else 0.0


def build_public_report(courses: list) -> dict:
    """接受 WeComCourse 对象或 to_row() 生成的字典。"""
    rows = []
    for c in courses:
        if isinstance(c, dict):
            nature = _text(c.get("nature"))
            name = _text(c.get("name"))
            credit = _text(c.get("credit"))
            grade = _text(c.get("grade"))
            point = _text(c.get("gradePoint"))
            term = _text(c.get("term"))
            weeks_text = _text(c.get("weeksText"))
        else:
            nature, name, credit = c.nature, c.name, c.credit
            grade, point, term, weeks_text = c.grade, c.grade_point, c.term, c.weeks_text
        if not nature or not any(p in nature for p in PUBLIC_ELECTIVE_PATTERNS):
            continue
        rows.append({
            "name": name,
            "nature": nature,
            "credit": credit,
            "grade": grade,
            "gradePoint": point,
            "term": term,
            "weeksText": weeks_text,
        })
    by_category: dict[str, dict] = {}
    total_credit = 0.0
    for r in rows:
        credit = _credit_number(r["credit"])
        total_credit += credit
        cat = r["nature"] or "未标注"
        item = by_category.setdefault(cat, {"count": 0, "credit": 0.0})
        item["count"] += 1
        item["credit"] = round(item["credit"] + credit, 2)
    graded = [r for r in rows if r["grade"]]
    points = [_credit_number(r["gradePoint"]) for r in graded if r["gradePoint"]]
    note = ""
    if not rows:
        note = "这份 JSON 里没有标注为公选/通识的课程；若成绩来自另一个页面，可继续粘贴那份 JSON 合并。"
    elif not graded:
        note = "这份 JSON 未包含成绩字段，计分明细里的成绩为空；可再粘贴成绩页 JSON 合并。"
    return {
        "total": len(rows),
        "credit": round(total_credit, 2),
        "graded": len(graded),
        "avgGradePoint": round(sum(points) / len(points), 2) if points else None,
        "byCategory": by_category,
        "detail": rows,
        "note": note,
    }


# ---------------------------------------------------------------------------
# 主入口
# ---------------------------------------------------------------------------

def parse_wecom_json(text: str, total_weeks: int | None = None) -> ParseResult:
    """解析粘贴的 JSON；纯本地，不联网、不写文件。"""
    result = ParseResult()
    dropped: set[str] = set()
    obj = _strip_identity(_extract_json(text), dropped)
    result.dropped_fields = sorted(dropped)
    raw_list, path = _find_course_list(obj)
    if not raw_list:
        result.issues.append(
            "没有在 JSON 里找到课程列表（尝试过 kbList / courses / items / list / data 等字段）。"
            "请把接口返回的 JSON 原文完整复制过来。"
        )
        result.format_name = "未识别"
        return result
    result.format_name = path
    global_issues: list[str] = []
    seen: set[tuple] = set()
    for i, item in enumerate(raw_list, 1):
        name = _text(_get(item, "name"))
        if not name:
            global_issues.append(f"第 {i} 条没有课程名称，已跳过")
            continue
        course = WeComCourse(
            name=name,
            teacher=_text(_get(item, "teacher")),
            position=_text(_get(item, "position")),
            credit=_text(_get(item, "credit")),
            nature=_text(_get(item, "nature")),
            grade=_text(_get(item, "grade")),
            grade_point=_text(_get(item, "gradePoint")),
            term=_text(_get(item, "term")),
            code=_text(_get(item, "code")),
        )
        course.day = _parse_day(_get(item, "day"))
        if course.day is None:
            course.issues.append("星期无法识别（可使用周一~周日编辑）")
        ss, se, per_issue = _parse_periods(_get(item, "periods"))
        course.start_section, course.end_section = ss, se
        if per_issue:
            course.issues.append(per_issue)
        course.weeks, course.weeks_text, week_issue = _parse_weeks(_get(item, "weeks"), total_weeks)
        if week_issue:
            course.issues.append(week_issue)
        key = (course.name, course.day, course.start_section, course.end_section, tuple(course.weeks))
        if key in seen:
            global_issues.append(f"「{name}」重复出现，已合并")
            continue
        seen.add(key)
        result.courses.append(course)
    result.issues = global_issues
    named = sum(1 for c in result.courses if c.name)
    result.stats = {
        "courses": len(result.courses),
        "withDay": sum(1 for c in result.courses if c.day),
        "withPeriods": sum(1 for c in result.courses if c.start_section),
        "withWeeks": sum(1 for c in result.courses if c.weeks),
        "withTeacher": sum(1 for c in result.courses if c.teacher),
        "withPosition": sum(1 for c in result.courses if c.position),
        "flagged": sum(1 for c in result.courses if c.issues),
        "named": named,
    }
    result.public_electives = build_public_report(result.courses)
    result.ok = bool(result.courses)
    return result


def merge_courses(existing: list[dict], incoming: list[dict]) -> list[dict]:
    """按 课程名+星期+节次 合并多次粘贴的结果（后粘贴的补全空字段）。"""
    out = [dict(x) for x in existing]
    index = {(c.get("name"), c.get("day"), c.get("startSection"), c.get("endSection")): i
             for i, c in enumerate(out)}
    for c in incoming:
        key = (c.get("name"), c.get("day"), c.get("startSection"), c.get("endSection"))
        if key in index:
            old = out[index[key]]
            for k, v in c.items():
                if v not in (None, "", [], 0) and old.get(k) in (None, "", [], 0):
                    old[k] = v
        else:
            index[key] = len(out)
            out.append(dict(c))
    return out


def report_lines(report: dict) -> list[str]:
    """生成公选课计分报告文本行。"""
    lines = [
        "广东海洋大学 · 公选课计分报告（本地脱敏生成）",
        "=" * 46,
        f"公选课门数：{report.get('total', 0)}",
        f"已认定学分：{report.get('credit', 0)}",
        f"有成绩记录：{report.get('graded', 0)}",
        f"平均绩点：{report.get('avgGradePoint') if report.get('avgGradePoint') is not None else '无成绩'}",
        "",
        "按类别汇总：",
    ]
    for cat, v in (report.get("byCategory") or {}).items():
        lines.append(f"  {cat}：{v['count']} 门 / {v['credit']} 学分")
    lines += ["", "明细：", f"{'课程名称':<24}{'性质':<14}{'学分':<6}{'成绩':<8}{'绩点':<6}{'学期'}"]
    for r in report.get("detail") or []:
        lines.append(
            f"{r['name'][:22]:<24}{r['nature'][:12]:<14}{r['credit']:<6}"
            f"{r['grade']:<8}{r['gradePoint']:<6}{r['term']}"
        )
    if report.get("note"):
        lines += ["", report["note"]]
    return lines
