"""PDF 课表「格式符合性」体检（导入前的可配置关卡）。

与 validator.py 的分工：
    * validator.py  —— 校验【生成的 JSON】是否符合拾光课程表导入模型；
    * format_check.py —— 校验【传入的 PDF】是否符合可解析的课表版式，
      特别是广东海洋大学的矩阵式教务课表（横向星期 / 纵向节次 /
      单元格内含 ``(a-b节)周次/场地:…/教师:…``）。

体检只做判断，不猜测、不补数据。任一 FAIL 且开启严格模式时，
server.py 会阻止生成，并给出可改为「强制继续」的入口。
"""
from __future__ import annotations

import json
import re
import unicodedata
from dataclasses import dataclass, field
from pathlib import Path

from course_parser import ParseResult, parse
from pdf_reader import PdfInfo, read_pdf
from timetable_parser import parse_section_marker

# ---------------------------------------------------------------------------
# 版式档位
# ---------------------------------------------------------------------------

PROFILES: dict[str, dict] = {
    "gdou_matrix": {
        "label": "广东海洋大学 · 矩阵式课表（默认）",
        "min_days": 5,
        "require_grid": True,
        "school_check": True,
        "basic_only": False,
    },
    "generic_matrix": {
        "label": "通用矩阵式课表（横向星期 / 纵向节次）",
        "min_days": 3,
        "require_grid": True,
        "school_check": False,
        "basic_only": False,
    },
    "basic": {
        "label": "仅基础可读性（不要求表格与星期列）",
        "min_days": 1,
        "require_grid": False,
        "school_check": False,
        "basic_only": True,
    },
}

DEFAULT_CHECK_SETTINGS: dict = {
    "enabled": True,
    "strict": True,
    "profile": "gdou_matrix",
    "minCourses": 1,
    "allowWarn": True,
    "extended": True,   # 额外检验模式：周次断行 / 尾注教师标记 / 类型图例
}

_LEVEL_WEIGHT = {"PASS": 0, "INFO": 0, "SKIP": 0, "WARN": 1, "FAIL": 2}

_WEEK_RE = re.compile(
    r"\d+\s*(?:[-－—–~～至]\s*\d+)?\s*周|单周|双周|全学期", re.UNICODE
)
_FIELD_RE = re.compile(r"(?:场地|教室|地点|教师|授课教师)\s*[:：]")
_GDOU_RE = re.compile(r"广东海洋大学|GDOU|gdou", re.IGNORECASE)
_TABLE_HINT_RE = re.compile(r"课表|课程表|时间表|教务|学号|姓名|学院|专业")
# 额外检验：周次被 PDF 硬换行切断（行尾悬空连接符 + 下一行以数字周开头）
_DANGLING_WEEK_RE = re.compile(r"\d+\s*[-－—–~～至]\s*$")
_CONT_WEEK_RE = re.compile(r"^\d+\s*周")
# 额外检验：课程类型标记图例（*: 理论 $: 实验 &: 实践）
_LEGEND_RE = re.compile(r"[*＊]\s*[:：]\s*理论.*[\$＄]\s*[:：]\s*实验.*[&＆]\s*[:：]\s*实践", re.S)


# ---------------------------------------------------------------------------
# 数据结构
# ---------------------------------------------------------------------------

@dataclass
class CheckItem:
    id: str
    title: str
    level: str                  # PASS / INFO / WARN / FAIL / SKIP
    detail: str
    hint: str = ""

    def as_dict(self) -> dict:
        return {
            "id": self.id,
            "title": self.title,
            "level": self.level,
            "detail": self.detail,
            "hint": self.hint,
        }


@dataclass
class CheckReport:
    profile: str
    profile_label: str
    items: list[CheckItem] = field(default_factory=list)
    summary: dict = field(default_factory=dict)

    @property
    def verdict(self) -> str:
        weights = [_LEVEL_WEIGHT.get(i.level, 0) for i in self.items]
        if 2 in weights:
            return "FAIL"
        if 1 in weights:
            return "WARN"
        return "PASS"

    @property
    def fail_count(self) -> int:
        return sum(1 for i in self.items if i.level == "FAIL")

    @property
    def warn_count(self) -> int:
        return sum(1 for i in self.items if i.level == "WARN")

    def can_proceed(self, strict: bool = True, allow_warn: bool = True) -> bool:
        """严格模式下 FAIL 一律阻止；WARN 由 allowWarn 决定。"""
        v = self.verdict
        if v == "PASS":
            return True
        if not strict:
            return True
        if v == "WARN":
            return bool(allow_warn)
        return False

    def as_dict(self) -> dict:
        return {
            "profile": self.profile,
            "profile_label": self.profile_label,
            "verdict": self.verdict,
            "failCount": self.fail_count,
            "warnCount": self.warn_count,
            "items": [i.as_dict() for i in self.items],
            "summary": self.summary,
        }

    def to_text(self, source: str = "") -> str:
        lines = [
            "PDF 课表格式符合性体检报告",
            "=" * 68,
            f"源 PDF   : {source or '(未指定)'}",
            f"版式档位 : {self.profile_label}",
            f"结论     : {self.verdict}"
            f"（FAIL {self.fail_count} 项 / WARN {self.warn_count} 项）",
            "",
            "说明：本检查只判断版式是否可可靠解析，不会猜测或补齐 PDF 中不存在的数据。",
            "      FAIL 表示关键结构缺失；WARN 表示可继续但需人工复核。",
            "",
            "-" * 68,
        ]
        for n, i in enumerate(self.items, start=1):
            lines.append(f"{n:>2}. [{i.level:<4}] {i.title}")
            lines.append(f"      {i.detail}")
            if i.hint:
                lines.append(f"      建议: {i.hint}")
        lines += ["-" * 68, "", "体检摘要:"]
        for k, v in self.summary.items():
            lines.append(f"  {k:<22}: {v}")
        return "\n".join(lines) + "\n"


# ---------------------------------------------------------------------------
# 体检主逻辑
# ---------------------------------------------------------------------------

def _coerce_settings(settings: dict | None) -> dict:
    s = dict(DEFAULT_CHECK_SETTINGS)
    s.update(settings or {})
    if s.get("profile") not in PROFILES:
        s["profile"] = "gdou_matrix"
    try:
        s["minCourses"] = max(0, int(s["minCourses"]))
    except (TypeError, ValueError):
        s["minCourses"] = 1
    s["enabled"] = bool(s.get("enabled", True))
    s["strict"] = bool(s.get("strict", True))
    s["allowWarn"] = bool(s.get("allowWarn", True))
    s["extended"] = bool(s.get("extended", True))
    return s


def build_report(info: PdfInfo, result: ParseResult, settings: dict | None = None,
                 total_weeks: int = 20) -> CheckReport:
    """基于已读取的 PdfInfo 与解析结果生成逐项体检报告。"""
    s = _coerce_settings(settings)
    prof = PROFILES[s["profile"]]
    rep = CheckReport(profile=s["profile"], profile_label=prof["label"])
    add = rep.items.append

    table_cells = [c for c in info.cells if c.source == "fitz-table"]
    coord_cells = [c for c in info.cells if c.source == "coordinates"]
    days_with_content = sorted({c.day for c in info.cells if 1 <= c.day <= 7})
    all_lines = [ln.strip() for c in info.cells for ln in c.text.splitlines() if ln.strip()]
    marker_count = sum(1 for ln in all_lines if parse_section_marker(ln))
    week_lines = sum(1 for ln in all_lines if _WEEK_RE.search(ln))
    label_cells = sum(1 for c in info.cells if _FIELD_RE.search(c.text))
    raw = unicodedata.normalize("NFKC", info.raw_text or "")
    records = result.records
    bad_day = [r for r in records if not (1 <= r.day <= 7)]
    bad_section = [r for r in records if r.startSection < 1 or r.endSection < r.startSection]
    empty_weeks = [r for r in records if not r.weeks]
    out_of_range = [r for r in records if any(w < 1 or w > total_weeks for w in r.weeks)]
    cropped = [r for r in records if "周次越界已裁剪" in r.flags]
    err_issues = [i for i in result.issues if i.level == "ERROR"]

    # 1. 文件与页数
    if info.page_count > 0:
        add(CheckItem("pdf_open", "PDF 可读 / 页数", "PASS",
                      f"共 {info.page_count} 页，已成功读取。"))
    else:
        add(CheckItem("pdf_open", "PDF 可读 / 页数", "FAIL",
                      "未能读取到任何页面。", "确认文件未损坏、未加密，且扩展名为 .pdf。"))

    # 2. 文字层（不默认 OCR）
    if info.kind == "scanned":
        add(CheckItem("text_layer", "可提取文字层", "FAIL",
                      "该 PDF 是扫描图片，没有可提取文字；本工具默认不启用 OCR。",
                      "请向学校索取文字版课表，或安装 Tesseract + chi_sim 语言包后重试。"))
    elif info.kind == "mixed":
        add(CheckItem("text_layer", "可提取文字层", "WARN",
                      "部分页面没有文字层（混合型 PDF），这些页的内容可能未被解析。",
                      "检查 errors.txt 中对应页的提示，必要时人工补录。"))
    else:
        add(CheckItem("text_layer", "可提取文字层", "PASS",
                      f"类型 = {info.kind}，提取文字 {len(raw)} 字符。"))

    # 3. 表格网格（矩阵课表的关键）
    if prof["require_grid"]:
        if table_cells:
            add(CheckItem("table_grid", "矩阵表格网格", "PASS",
                          f"识别到 {len(table_cells)} 个表格单元格（另有 {len(coord_cells)} 个坐标回退单元格）。"))
        elif coord_cells:
            add(CheckItem("table_grid", "矩阵表格网格", "WARN",
                          "未识别到表格线，已用文字坐标回退还原列关系，可靠性略低。",
                          "对照 preview.csv 抽查几门课是否有串列。"))
        else:
            add(CheckItem("table_grid", "矩阵表格网格", "FAIL",
                          "没有识别到任何表格网格，无法还原「星期 × 节次」的行列关系。",
                          "确认传入的是课表 PDF；若是文字型清单，可把版式档位改为『仅基础可读性』。"))
    else:
        add(CheckItem("table_grid", "矩阵表格网格", "SKIP",
                      f"当前档位不要求表格网格（表格单元格 {len(table_cells)} 个）。"))

    # 4. 星期列
    need = int(prof["min_days"])
    if len(days_with_content) >= need:
        add(CheckItem("day_columns", "星期列表头 / 列归属", "PASS",
                      f"内容分布在 {len(days_with_content)} 个星期列：{days_with_content}（要求 ≥{need}）。"))
    elif days_with_content:
        add(CheckItem("day_columns", "星期列表头 / 列归属", "FAIL",
                      f"只识别到 {len(days_with_content)} 个星期列：{days_with_content}，要求 ≥{need}；"
                      "很可能不是矩阵式课表，或表头识别失败。",
                      "确认 PDF 含『星期一…星期日』表头；或改选『通用矩阵』/『仅基础可读性』。"))
    else:
        add(CheckItem("day_columns", "星期列表头 / 列归属", "FAIL",
                      "没有任何单元格归属到星期列。",
                      "检查 PDF 是否为扫描件，或表头写法是否非标准。"))

    # 5. 节次锚点 (a-b节)
    if prof["basic_only"]:
        add(CheckItem("section_markers", "节次锚点 (a-b节)", "INFO",
                      f"检到 {marker_count} 个节次锚点（基础档位不作要求）。"))
    elif marker_count:
        add(CheckItem("section_markers", "节次锚点 (a-b节)", "PASS",
                      f"检到 {marker_count} 个形如 (1-2节) 的节次锚点。"))
    else:
        add(CheckItem("section_markers", "节次锚点 (a-b节)", "FAIL",
                      "没有找到任何 (a-b节) 节次锚点，无法定位开始/结束节次。",
                      "广东海洋大学课表单元格格式应为『课程名 (1-2节)1-16周/场地:…/教师:…』。"))

    # 6. 周次表达
    if prof["basic_only"]:
        add(CheckItem("week_expressions", "周次表达", "SKIP",
                      f"当前档位不要求周次表达（检到 {week_lines} 行）。"))
    elif week_lines:
        add(CheckItem("week_expressions", "周次表达", "PASS",
                      f"检到 {week_lines} 行含周次表达（区间 / 单周 / 双周 / 停课等）。"))
    else:
        add(CheckItem("week_expressions", "周次表达", "WARN",
                      "未检到明确周次表达；课程 weeks 可能为空，导入后需自行设置。",
                      "若课表按全学期排课，可在 overrides.json 里统一补 weeks。"))

    # 7. 字段标记
    if prof["basic_only"]:
        add(CheckItem("field_labels", "场地 / 教师 字段标记", "SKIP",
                      "当前档位不要求字段标记。"))
    elif label_cells:
        add(CheckItem("field_labels", "场地 / 教师 字段标记", "PASS",
                      f"{label_cells} 个单元格含『场地:』『教师:』等字段标记。"))
    else:
        add(CheckItem("field_labels", "场地 / 教师 字段标记", "WARN",
                      "未检到场地/教师字段标记，teacher 与 position 将为空字符串。",
                      "可用 overrides.json 补录，或在软件内编辑。"))

    # 8. 本校版式特征
    if prof["school_check"]:
        school = bool(_GDOU_RE.search(raw))
        table_hint = bool(_TABLE_HINT_RE.search(raw))
        if school:
            add(CheckItem("school_signature", "本校课表特征", "PASS",
                          "已检出『广东海洋大学』标识，与当前版式档位匹配。"))
        elif table_hint:
            # 本校 PDF 常在页眉不印校名，只有「课表/教务/学院」等字样。
            # 这不是版式问题，仅作提示，不制造误导性的 WARN。
            add(CheckItem("school_signature", "本校课表特征", "INFO",
                          "检出『课表/教务/学院』等特征字样；PDF 未印『广东海洋大学』校名（属常见情况）。"
                          "版式是否合规以表格网格、星期列、节次锚点等结构检查为准。"))
        else:
            add(CheckItem("school_signature", "本校课表特征", "WARN",
                          "未检出本校或课表特征文字，版式匹配度较低。",
                          "对照 preview.csv 抽查，或改用『通用矩阵式课表』。"))
    else:
        add(CheckItem("school_signature", "本校课表特征", "SKIP", "当前档位不校验学校标识。"))

    # 9. 课程记录数
    min_courses = int(s["minCourses"])
    if len(records) >= max(1, min_courses) and records:
        add(CheckItem("course_records", "课程记录数量", "PASS",
                      f"解析出 {len(records)} 条课程记录（阈值 ≥{min_courses}）。"))
    else:
        add(CheckItem("course_records", "课程记录数量", "FAIL",
                      f"只解析出 {len(records)} 条课程记录，低于阈值 {min_courses}。",
                      "「只体检」也会跑一遍解析；请确认 PDF 内容不是空白 / 非课表 / 加密扫描件。"))

    # 10. 每条记录的必填结构
    structural = len(bad_day) + len(bad_section) + len(out_of_range)
    if structural:
        add(CheckItem("record_fields", "课程字段结构", "FAIL",
                      f"存在 {structural} 处结构异常：星期越界 {len(bad_day)}、"
                      f"节次异常 {len(bad_section)}、周次超出学期范围 {len(out_of_range)}。",
                      "修正学期总周数设定，或用 overrides.json 逐条修正。"))
    elif records:
        add(CheckItem("record_fields", "课程字段结构", "PASS",
                      f"{len(records)} 条记录的 day / 节次 / 周次范围均合法（学期 {total_weeks} 周）。"))
    else:
        add(CheckItem("record_fields", "课程字段结构", "SKIP", "无课程记录可检查。"))

    # 11. 周次越界裁剪
    if cropped:
        add(CheckItem("week_bounds", "周次边界", "WARN",
                      f"{len(cropped)} 条课程含有超出学期总周数的周次，已裁剪而非编造。",
                      "若学期实际更长，请上调『学期总周数』后重新生成。"))
    else:
        add(CheckItem("week_bounds", "周次边界", "PASS",
                      f"未发现超出 1..{total_weeks} 周的周次。"))

    # 12. 空周次 / 待确认
    if empty_weeks:
        add(CheckItem("empty_weeks", "周次为空的课程", "WARN",
                      f"{len(empty_weeks)} 条课程 weeks 为空（周次歧义，未自行决定）。",
                      "在 overrides.json 中补 weeks，或在软件内手工设置。"))
    else:
        add(CheckItem("empty_weeks", "周次为空的课程", "PASS", "所有课程都有明确周次。"))

    # 13. 未定位「其他课程」
    unplaced = int(result.stats.get("unplaced_count", 0))
    if unplaced:
        add(CheckItem("unplaced", "『其他课程』尾注", "WARN",
                      f"{unplaced} 条课程在 PDF 中没有星期与节次，已保留原文、未编造位置。",
                      "如需导入，用 overrides.json 的 add 补 day / startSection / endSection。"))
    else:
        add(CheckItem("unplaced", "『其他课程』尾注", "PASS", "无未定位课程。"))

    # 14. 解析期错误
    if err_issues:
        add(CheckItem("parse_errors", "解析期异常", "WARN",
                      f"{len(err_issues)} 条 ERROR 级异常（多来自未定位课程 / 周次歧义）。",
                      "详见 errors.txt，工具不会因此丢弃整门课程。"))
    else:
        add(CheckItem("parse_errors", "解析期异常", "PASS", "无 ERROR 级解析异常。"))

    # 15. 星期分布（列识别是否明显偏斜）
    days_in_records = len({r.day for r in records})
    if prof["basic_only"]:
        pass
    elif records and days_in_records < 3:
        add(CheckItem("matrix_spread", "星期分布", "WARN",
                      f"课程只集中在 {days_in_records} 天，矩阵列识别可能偏斜。",
                      "抽查 preview.csv 中教师/地点是否被串到相邻星期。"))
    else:
        add(CheckItem("matrix_spread", "星期分布", "PASS",
                      f"课程覆盖 {days_in_records} 个不同的星期。"))

    # 16. 读取期备注
    if info.notes:
        add(CheckItem("reader_notes", "PDF 读取备注", "WARN",
                      f"{len(info.notes)} 条：{' | '.join(info.notes[:3])}"))
    else:
        add(CheckItem("reader_notes", "PDF 读取备注", "PASS", "无异常备注。"))

    # ---- 额外检验模式（可在设定中关闭） ----
    if s["extended"]:
        # 17. 周次跨行断开：行尾悬空「15-」+ 下一行「16周…」
        # 只统计周次上下文（该行含「周」或「节)」），避免把「教学班:(2026-2027-」
        # 这类编号换行误报成周次断行。
        dangling = 0
        unrepaired = 0
        for c in info.cells:
            ls = [ln.strip() for ln in c.text.splitlines() if ln.strip()]
            for k, ln in enumerate(ls):
                if _DANGLING_WEEK_RE.search(ln) and k + 1 < len(ls) \
                        and re.search(r"节\)|周", ln):
                    dangling += 1
                    if not _CONT_WEEK_RE.match(ls[k + 1]):
                        unrepaired += 1
        empty_week_dangling = [
            r for r in records
            if not r.weeks and _DANGLING_WEEK_RE.search(r.weekRaw or "")
        ]
        if dangling == 0:
            add(CheckItem("week_wrap", "周次跨行断开（额外）", "PASS",
                          "未发现周次表达式被 PDF 硬换行切断。"))
        elif unrepaired == 0 and not empty_week_dangling:
            add(CheckItem("week_wrap", "周次跨行断开（额外）", "PASS",
                          f"发现 {dangling} 处周次被换行切断，已全部自动接回"
                          "（如「…,15-」+「16周」→「15-16周」）。"))
        else:
            add(CheckItem("week_wrap", "周次跨行断开（额外）", "WARN",
                          f"{unrepaired} 处周次断行无法自动接回（下一行不是「数字周」开头），"
                          f"{len(empty_week_dangling)} 条课程因此周次为空。",
                          "对照 errors.txt 的周次歧义记录，用 overrides.json 手工补 weeks。"))

        # 18. 尾注教师标记：其他课程里 * / $ / & 后面应为教师姓名
        unplaced_details = list(result.stats.get("unplaced_details") or [])
        if unplaced_details:
            with_teacher = [d for d in unplaced_details if d.get("teacher")]
            with_name = [d for d in unplaced_details if d.get("name")]
            if len(with_teacher) == len(unplaced_details):
                names = "、".join(
                    f"{d.get('name') or '?'}({d['teacher']})"
                    for d in unplaced_details
                )
                add(CheckItem("footer_teacher", "尾注教师标记（额外）", "PASS",
                              f"{len(unplaced_details)} 条尾注课程均按「名称[*$&]教师」"
                              f"识别出教师：{names}。"))
            else:
                missing = [d.get("name") or d["raw"][:20] for d in unplaced_details
                           if not d.get("teacher")]
                add(CheckItem("footer_teacher", "尾注教师标记（额外）", "WARN",
                              f"{len(unplaced_details)} 条尾注课程中 "
                              f"{len(missing)} 条未识别到教师：{'、'.join(missing)}。",
                              "确认尾注格式是否为「名称[*$&]教师(共N周)/周次/无」；"
                              "教师可在 overrides.json 的 add 中补录。"))
            if len(with_name) < len(unplaced_details):
                add(CheckItem("footer_teacher", "尾注名称标记（额外）", "WARN",
                              f"{len(unplaced_details) - len(with_name)} 条尾注未识别出课程名称。"))
        else:
            add(CheckItem("footer_teacher", "尾注教师标记（额外）", "PASS",
                          "无『其他课程』尾注（或 PDF 未使用该标记体系），无需检查。"))

        # 19. 课程类型标记图例（*: 理论 $: 实验 &: 实践）
        if _LEGEND_RE.search(raw):
            add(CheckItem("type_legend", "课程类型图例（额外）", "PASS",
                          "检出图例『*: 理论  $: 实验  &: 实践』；课程名尾部标记已在"
                          "解析时剥离，不会混入课程名称。"))
        elif any(m in raw for m in ("其他课程", "理论", "实验", "实践")):
            add(CheckItem("type_legend", "课程类型图例（额外）", "INFO",
                          "未检出标准图例行；若课程名尾部带 * / $ / & 标记，"
                          "解析时会按名称后缀剥离。"))
        else:
            add(CheckItem("type_legend", "课程类型图例（额外）", "PASS",
                          "PDF 未使用 * / $ / & 类型标记。"))

    rep.summary = {
        "PDF 页数": info.page_count,
        "PDF 类型": info.kind,
        "表格单元格": len(table_cells),
        "覆盖星期列": len(days_with_content),
        "节次锚点": marker_count,
        "周次表达行": week_lines,
        "字段标记单元格": label_cells,
        "课程记录": len(records),
        "课程名称数": len({r.name.strip() for r in records if r.name.strip()}),
        "未定位课程": unplaced,
        "ERROR 级异常": len(err_issues),
        "学期总周数": total_weeks,
        "最少课程阈值": min_courses,
        "额外检验": "开" if s["extended"] else "关",
        "严格模式": bool(s["strict"]),
        "允许 WARN 继续": bool(s["allowWarn"]),
    }
    return rep


def inspect(pdf_path: str | Path, settings: dict | None = None, *,
            total_weeks: int = 20, ocr: bool = True,
            merge: bool = True) -> tuple[PdfInfo, ParseResult, CheckReport]:
    """一次读取 PDF，返回 (PdfInfo, ParseResult, CheckReport)，供「仅体检」与「生成」复用。"""
    info = read_pdf(pdf_path, ocr=ocr)
    result = parse(info, total_weeks=total_weeks, merge=merge)
    report = build_report(info, result, settings, total_weeks=total_weeks)
    return info, result, report


def write_report_txt(path: str | Path, report: CheckReport, source: str = "") -> None:
    p = Path(path)
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(report.to_text(source), encoding="utf-8")


def write_report_json(path: str | Path, report: CheckReport) -> None:
    p = Path(path)
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps(report.as_dict(), ensure_ascii=False, indent=2), encoding="utf-8")
