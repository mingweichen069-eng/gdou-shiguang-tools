"""PDF 格式符合性体检的单元测试（不依赖真实 PDF）。"""
from __future__ import annotations

import os
import unittest

from course_parser import CourseRecord, Issue, ParseResult
from format_check import (DEFAULT_CHECK_SETTINGS, PROFILES, build_report,
                          inspect)
from pdf_reader import Cell, PdfInfo

GDOU_TEXT = "广东海洋大学 2026-2027 学年 课表 教务 学院 专业 学号"
CELL_TPL = "课程{d}{r}\n(1-2节)1-16周/场地:钟海楼0{d}/教师:张{d}"


def make_cells(days=(1, 2, 3, 4, 5, 6, 7), rows=2, source="fitz-table",
               text=CELL_TPL) -> list[Cell]:
    return [
        Cell(0, r, d, d, text.format(d=d, r=r), source)
        for d in days for r in range(rows)
    ]


def make_info(cells=None, kind="table", raw=GDOU_TEXT, notes=None,
              page_count=3) -> PdfInfo:
    return PdfInfo(
        path="fake.pdf",
        page_count=page_count,
        kind=kind,
        cells=make_cells() if cells is None else cells,
        raw_text=raw,
        footer_text="",
        day_by_col={2: 1, 3: 2, 4: 3, 5: 4, 6: 5, 7: 6, 8: 7},
        notes=list(notes or []),
    )


def make_result(records=None, unplaced=0, issues=None) -> ParseResult:
    if records is None:
        records = [
            CourseRecord(name=f"课程{d}", teacher="张三", position="钟海楼",
                         day=d, startSection=1, endSection=2,
                         weeks=list(range(1, 17)))
            for d in range(1, 8)
        ]
    r = ParseResult(records=records, issues=list(issues or []))
    r.stats = {
        "marker_count": len(records),
        "records_before_merge": len(records),
        "records_after_merge": len(records),
        "merged_count": 0,
        "unplaced_count": unplaced,
        "ambiguous_count": 0,
    }
    return r


def check(info=None, result=None, **settings):
    s = dict(DEFAULT_CHECK_SETTINGS)
    s.update(settings)
    return build_report(make_info() if info is None else info,
                        make_result() if result is None else result,
                        s, total_weeks=20)


class FormatCheckTest(unittest.TestCase):

    def test_fully_compliant_pdf_is_pass(self):
        rep = check()
        self.assertEqual(rep.verdict, "PASS", rep.to_text())
        self.assertEqual(rep.fail_count, 0)
        self.assertTrue(rep.can_proceed(strict=True, allow_warn=True))
        self.assertEqual(rep.profile, "gdou_matrix")

    def test_scanned_pdf_is_fail_and_blocked(self):
        rep = check(info=make_info(kind="scanned"))
        self.assertEqual(rep.verdict, "FAIL")
        self.assertFalse(rep.can_proceed(strict=True))
        self.assertTrue(rep.can_proceed(strict=False))  # 强制继续
        ids = [i.id for i in rep.items if i.level == "FAIL"]
        self.assertIn("text_layer", ids)

    def test_empty_cells_fail_on_grid_days_and_markers(self):
        rep = check(info=make_info(cells=[]), result=make_result(records=[]))
        self.assertEqual(rep.verdict, "FAIL")
        fails = {i.id for i in rep.items if i.level == "FAIL"}
        self.assertTrue({"table_grid", "day_columns", "section_markers", "course_records"} <= fails)

    def test_too_few_day_columns_fail(self):
        rep = check(info=make_info(cells=make_cells(days=(1, 2))))
        self.assertEqual(rep.verdict, "FAIL")
        self.assertIn("day_columns", [i.id for i in rep.items if i.level == "FAIL"])

    def test_generic_matrix_accepts_three_day_columns(self):
        rep = check(info=make_info(cells=make_cells(days=(1, 2, 3))),
                    profile="generic_matrix")
        self.assertEqual(rep.verdict, "PASS", rep.to_text())

    def test_no_section_marker_fail(self):
        cells = make_cells(text="课程{d}{r}\n1-16周/场地:楼{d}/教师:张{d}")
        rep = check(info=make_info(cells=cells))
        self.assertIn("section_markers", [i.id for i in rep.items if i.level == "FAIL"])

    def test_no_records_fail(self):
        rep = check(result=make_result(records=[]))
        self.assertEqual(rep.verdict, "FAIL")

    def test_min_courses_threshold(self):
        rep = check(minCourses=10)
        self.assertIn("course_records", [i.id for i in rep.items if i.level == "FAIL"])

    def test_weeks_out_of_range_fail(self):
        recs = [CourseRecord(name="越界课", day=1, startSection=1, endSection=2, weeks=[21])]
        rep = check(result=make_result(records=recs))
        self.assertIn("record_fields", [i.id for i in rep.items if i.level == "FAIL"])

    def test_warn_can_be_allowed_or_blocked(self):
        rep = check(info=make_info(raw="no school keyword here"))
        self.assertEqual(rep.verdict, "WARN")
        self.assertIn("school_signature", [i.id for i in rep.items if i.level == "WARN"])
        self.assertTrue(rep.can_proceed(strict=True, allow_warn=True))
        self.assertFalse(rep.can_proceed(strict=True, allow_warn=False))
        self.assertTrue(rep.can_proceed(strict=False, allow_warn=False))

    def test_unplaced_footer_is_warn_not_fail(self):
        rep = check(result=make_result(unplaced=5))
        self.assertEqual(rep.verdict, "WARN")
        self.assertIn("unplaced", [i.id for i in rep.items if i.level == "WARN"])

    def test_parse_error_issues_are_warn(self):
        issues = [Issue("ERROR", "课程未定位", "其他课程缺少星期与节次", "xxx")]
        rep = check(result=make_result(issues=issues))
        self.assertEqual(rep.verdict, "WARN")

    def test_basic_profile_skips_grid_and_marker_requirements(self):
        rep = check(info=make_info(cells=make_cells(days=(1,), text="课程{d}{r}")),
                    profile="basic")
        levels = {i.id: i.level for i in rep.items}
        self.assertEqual(levels["table_grid"], "SKIP")
        self.assertEqual(levels["section_markers"], "INFO")
        self.assertEqual(rep.verdict, "PASS", rep.to_text())

    def test_report_text_and_dict(self):
        rep = check()
        txt = rep.to_text("KEBIAO.pdf")
        self.assertIn("PDF 课表格式符合性体检报告", txt)
        self.assertIn("KEBIAO.pdf", txt)
        d = rep.as_dict()
        self.assertEqual(d["verdict"], "PASS")
        self.assertIn("items", d)
        self.assertIn("summary", d)
        self.assertGreater(len(d["items"]), 10)

    def test_unknown_profile_falls_back_to_default(self):
        rep = check(profile="does_not_exist")
        self.assertEqual(rep.profile, "gdou_matrix")

    def test_profiles_have_required_keys(self):
        for k, v in PROFILES.items():
            self.assertIn("label", v)
            self.assertIn("min_days", v)
            self.assertIn("require_grid", v)


@unittest.skipUnless(os.path.exists(r"D:\DestTop\KEBIAO.pdf"), "真实课表 PDF 不在本机")
class RealPdfCheckTest(unittest.TestCase):

    def test_real_pdf_passes_or_only_warns(self):
        info, result, rep = inspect(r"D:\DestTop\KEBIAO.pdf", total_weeks=20)
        self.assertGreater(info.page_count, 0)
        self.assertGreater(len(result.records), 0)
        self.assertIn(rep.verdict, ("PASS", "WARN"), rep.to_text())
        self.assertTrue(rep.can_proceed(strict=True, allow_warn=True))


# ---- 额外检验模式（extended）----

    def test_extended_week_wrap_repaired_is_pass(self):
        cells = [Cell(0, 0, 2, 1, "某实验课$\n(5-8节)4周,8-14周(双),15-\n16周/场地:A/教师:张"),
                 Cell(0, 0, 3, 2, "课2\n(1-2节)1-16周/场地:B/教师:李"),
                 Cell(0, 0, 4, 3, "课3\n(1-2节)1-16周/场地:C/教师:王"),
                 Cell(0, 0, 5, 4, "课4\n(1-2节)1-16周/场地:D/教师:赵"),
                 Cell(0, 0, 6, 5, "课5\n(1-2节)1-16周/场地:E/教师:钱")]
        info = make_info(cells=cells)
        from course_parser import parse
        result = parse(info, 20)
        rep = build_report(info, result, {"extended": True}, total_weeks=20)
        item = next(i for i in rep.items if i.id == "week_wrap")
        self.assertEqual(item.level, "PASS")
        self.assertIn("自动接回", item.detail)

    def test_extended_week_wrap_unrepaired_is_warn(self):
        cells = [Cell(0, 0, 2, 1, "某课$\n(5-8节)4周,15-\n场地:A/教师:张"),
                 Cell(0, 0, 3, 2, "课2\n(1-2节)1-16周/场地:B/教师:李"),
                 Cell(0, 0, 4, 3, "课3\n(1-2节)1-16周/场地:C/教师:王"),
                 Cell(0, 0, 5, 4, "课4\n(1-2节)1-16周/场地:D/教师:赵"),
                 Cell(0, 0, 6, 5, "课5\n(1-2节)1-16周/场地:E/教师:钱")]
        info = make_info(cells=cells)
        from course_parser import parse
        result = parse(info, 20)
        rep = build_report(info, result, {"extended": True}, total_weeks=20)
        item = next(i for i in rep.items if i.id == "week_wrap")
        self.assertEqual(item.level, "WARN")

    def test_extended_footer_teacher_pass_and_warn(self):
        from course_parser import parse
        # 全部识别出教师 -> PASS
        info = make_info()
        info.footer_text = "劳动教育3$谭明堂(共3周)/7-9周/无; 电工电子技术$林芳(共2周)/6-7周/无"
        result = parse(info, 20)
        rep = build_report(info, result, {"extended": True}, total_weeks=20)
        item = next(i for i in rep.items if i.id == "footer_teacher")
        self.assertEqual(item.level, "PASS")
        self.assertIn("谭明堂", item.detail)
        self.assertIn("林芳", item.detail)
        # 缺教师标记 -> WARN
        info2 = make_info()
        info2.footer_text = "某实践课(共2周)/6-7周/无"
        result2 = parse(info2, 20)
        rep2 = build_report(info2, result2, {"extended": True}, total_weeks=20)
        item2 = next(i for i in rep2.items if i.id == "footer_teacher")
        self.assertEqual(item2.level, "WARN")

    def test_extended_legend_detected(self):
        info = make_info(raw=GDOU_TEXT + "\n*: 理论 $: 实验 &: 实践")
        rep = check(info=info, extended=True)
        item = next(i for i in rep.items if i.id == "type_legend")
        self.assertEqual(item.level, "PASS")

    def test_extended_can_be_disabled(self):
        rep = check(extended=False)
        self.assertFalse(any(i.id in ("week_wrap", "footer_teacher", "type_legend")
                             for i in rep.items))
        rep2 = check(extended=True)
        self.assertTrue(any(i.id == "week_wrap" for i in rep2.items))

    def test_real_pdf_extended_items(self):
        pdf = os.environ.get("SGS_REAL_PDF", r"D://DestTop//KEBIAO.pdf")
        if not os.path.exists(pdf):
            self.skipTest("真实课表 PDF 不存在")
        info, result, rep = inspect(pdf, {"extended": True}, total_weeks=20)
        for iid in ("week_wrap", "footer_teacher", "type_legend"):
            item = next(i for i in rep.items if i.id == iid)
            self.assertIn(item.level, ("PASS", "INFO", "WARN"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
