import unittest

from course_parser import CourseRecord, merge_records, parse
from pdf_reader import Cell, PdfInfo


def cell(day: int, text: str, page: int = 0, row: int = 0, col: int = 0) -> Cell:
    return Cell(page, row, col, day, text, "test")


def info(*cells: Cell, footer: str = "") -> PdfInfo:
    return PdfInfo(path="fake.pdf", page_count=1, kind="table", cells=list(cells),
                   footer_text=footer)


def course_block(name_lines, marker, position="教三301", teacher="张三", extra="教学班:A/考核方式:考试/学分:3.0"):
    lines = list(name_lines) + [f"{marker}/校区:本部/场地:{position}/教师:{teacher}/{extra}"]
    return "\n".join(lines)


class CourseParserTest(unittest.TestCase):
    def test_normal_course(self):
        r = parse(info(cell(1, course_block(["高等数学*"], "(1-2节)1-16周"))), 20)
        self.assertEqual(len(r.records), 1)
        c = r.records[0]
        self.assertEqual((c.name, c.teacher, c.position, c.day, c.startSection, c.endSection),
                         ("高等数学", "张三", "教三301", 1, 1, 2))
        self.assertEqual(c.weeks, list(range(1, 17)))

    def test_consecutive_sections(self):
        r = parse(info(cell(3, course_block(["有机化学实验$"], "(5-8节)3-4周,6-11周"))), 20)
        self.assertEqual((r.records[0].startSection, r.records[0].endSection), (5, 8))
        self.assertEqual(r.records[0].weeks, [3, 4, 6, 7, 8, 9, 10, 11])

    def test_odd_weeks(self):
        r = parse(info(cell(2, course_block(["体育课*"], "(3-4节)1-16周（单周）"))), 20)
        self.assertEqual(r.records[0].weeks, [1, 3, 5, 7, 9, 11, 13, 15])

    def test_even_weeks(self):
        r = parse(info(cell(2, course_block(["实验课$"], "(3-4节)2-4周(双)"))), 20)
        self.assertEqual(r.records[0].weeks, [2, 4])

    def test_non_contiguous_weeks(self):
        r = parse(info(cell(1, course_block(["大学英语*"], "(1-2节)1-4周,6-15周,17周"))), 20)
        self.assertEqual(r.records[0].weeks,
                         [1, 2, 3, 4] + list(range(6, 16)) + [17])

    def test_same_course_different_days(self):
        r = parse(info(
            cell(1, course_block(["高等数学*"], "(1-2节)1-8周")),
            cell(4, course_block(["高等数学*"], "(5-6节)1-8周")),
        ), 20)
        self.assertEqual(len(r.records), 2)
        self.assertEqual([c.day for c in r.records], [1, 4])
        self.assertEqual([c.startSection for c in r.records], [1, 5])

    def test_no_cross_cell_contamination(self):
        """相邻单元格的教师/教室/周次不能串到别的列。"""
        r = parse(info(
            cell(1, course_block(["甲课*"], "(1-2节)1-4周", "A101", "李老师")),
            cell(2, course_block(["乙课*"], "(1-2节)9-12周", "B202", "王老师")),
        ), 20)
        self.assertEqual((r.records[0].teacher, r.records[0].position, r.records[0].weeks),
                         ("李老师", "A101", [1, 2, 3, 4]))
        self.assertEqual((r.records[1].teacher, r.records[1].position, r.records[1].weeks),
                         ("王老师", "B202", [9, 10, 11, 12]))

    def test_missing_teacher_or_position(self):
        text = "\n".join([
            "名著导读*",
            "(7-8节)1-6周/校区:本部/教学班:A/考核方式:考查/学分:1.0",
        ])
        r = parse(info(cell(5, text)), 20)
        self.assertEqual(len(r.records), 1)
        self.assertEqual(r.records[0].teacher, "")
        self.assertEqual(r.records[0].position, "")
        self.assertTrue(any(i.category == "字段缺失" for i in r.issues))

    def test_course_info_spanning_lines(self):
        """课程名跨行 + 地点跨行 + 教师跨行。"""
        text = "\n".join([
            "习近平新时代中国特色",
            "社会主义思想概论*",
            "(3-4节)1-5周,7-14周/校区:湖光校区/场地:钟海楼",
            "04031(多)/教师:巩建华/教学班:(2026-2027-1)-",
            "27111304x0-11/教学班组成:食安卓越1251/考核方式:考试/学分:3.0",
        ])
        r = parse(info(cell(2, text)), 20)
        c = r.records[0]
        self.assertEqual(c.name, "习近平新时代中国特色社会主义思想概论")
        self.assertEqual(c.position, "钟海楼04031(多)")
        self.assertEqual(c.teacher, "巩建华")
        self.assertEqual(c.weeks, list(range(1, 6)) + list(range(7, 15)))

    def test_multiple_courses_in_one_cell(self):
        text = "\n".join([
            course_block(["食品微生物学*"], "(1-2节)1-5周", "广学楼516(多)", "刘阳"),
            course_block(["食品微生物学*"], "(1-2节)7-14周", "广学楼516(多)", "周龙建"),
        ])
        r = parse(info(cell(2, text)), 20)
        self.assertEqual(len(r.records), 2)
        self.assertEqual(r.records[0].teacher, "刘阳")
        self.assertEqual(r.records[1].teacher, "周龙建")  # 不同教师不得合并
        self.assertEqual(r.records[1].weeks, list(range(7, 15)))

    def test_merge_only_identical_records(self):
        a = CourseRecord("和声学", "杨博", "艺海楼A302", 1, 1, 2, [1, 2, 3])
        b = CourseRecord("和声学", "杨博", "艺海楼A302", 1, 1, 2, [4, 5])
        c = CourseRecord("和声学", "李四", "艺海楼A302", 1, 1, 2, [6])   # 教师不同
        d = CourseRecord("和声学", "杨博", "艺海楼B101", 1, 1, 2, [7])   # 地点不同
        e = CourseRecord("和声学", "杨博", "艺海楼A302", 1, 3, 4, [8])   # 节次不同
        merged = merge_records([a, b, c, d, e])
        self.assertEqual(len(merged), 4)
        self.assertEqual(merged[0].weeks, [1, 2, 3, 4, 5])

    def test_ambiguous_weeks_kept_as_course(self):
        text = "\n".join(["未知课程*", "(1-2节)说不清/校区:本部/场地:A1/教师:甲"])
        r = parse(info(cell(1, text)), 20)
        self.assertEqual(len(r.records), 1)       # 不丢弃整门课
        self.assertEqual(r.records[0].weeks, [])  # 不自行决定
        self.assertTrue(any(i.category == "周次歧义" for i in r.issues))

    def test_weeks_clipped_to_semester(self):
        r = parse(info(cell(1, course_block(["实践课&"], "(9-10节)16-19周"))), 16)
        self.assertEqual(r.records[0].weeks, [16])
        self.assertTrue(any(i.category == "周次越界" for i in r.issues))

    def test_cross_page_continuation(self):
        """同一单元格被分页切断：前页有名称+锚点，后页是续接元数据 + 另一门课。"""
        p0 = "\n".join([
            "食品微生物学*", "(3-4节)2-4周(双)/校区:湖光校区/场地:博文楼C107/教师",
            ":刘阳/教学班:(2026-2027-1)-12210321x0-02/教学班组成",
        ])
        p1 = "\n".join([
            ":食安卓越1251/考核方式:考试/学分:2.5",
            "食品微生物学*", "(3-4节)8-12周(双)/校区:湖光校区/场地:博文楼C107/教师:周龙建/学分:2.5",
        ])
        r = parse(info(cell(3, p0, page=0, row=0), cell(3, p1, page=1, row=0)), 20)
        self.assertEqual(len(r.records), 2)
        self.assertEqual(r.records[0].teacher, "刘阳")
        self.assertEqual(r.records[0].weeks, [2, 4])
        self.assertEqual(r.records[1].teacher, "周龙建")
        self.assertEqual(r.records[1].weeks, [8, 10, 12])

    def test_footer_unplaced_courses(self):
        footer = "劳动教育2$赵巧丽(共3周)/7-9周/无; 创新创业基础教育*蔡静俏(共16周)/1-16周/无;"
        r = parse(info(cell(1, course_block(["普通课*"], "(1-2节)1-8周")), footer=footer), 20)
        self.assertEqual(r.stats["unplaced_count"], 2)
        self.assertEqual(len(r.records), 1)
        self.assertTrue(all("劳动教育2" in i.raw or "创新创业" in i.raw
                            for i in r.issues if i.category == "课程未定位"))

    def test_footer_extracts_name_teacher_weeks(self):
        """尾注「名称[*$&]教师(共N周)/周次/无」应识别出教师（&/$/* 后面是教师）。"""
        footer = ("劳动教育3$谭明堂(共3周)/7-9周/无; "
                  "电工电子技术$林芳(共2周)/6-7周/无; "
                  "社会调查与思想政治课社会实践&刘鲸(共2周)/16-17周/无; "
                  "创新创业基础教育*蔡静俏(共16周)/1-16周/无")
        r = parse(info(cell(1, course_block(["普通课*"], "(1-2节)1-8周")), footer=footer), 20)
        d = {x["name"]: x for x in r.stats["unplaced_details"]}
        self.assertEqual(d["劳动教育3"]["teacher"], "谭明堂")
        self.assertEqual(d["电工电子技术"]["teacher"], "林芳")
        self.assertEqual(d["社会调查与思想政治课社会实践"]["teacher"], "刘鲸")
        self.assertEqual(d["创新创业基础教育"]["teacher"], "蔡静俏")
        self.assertEqual(d["劳动教育3"]["weeks"], [7, 8, 9])
        self.assertEqual(d["社会调查与思想政治课社会实践"]["weeks"], [16, 17])
        # 提示里应给出可直接粘贴进 overrides.json 的对象
        msg = [i.message for i in r.issues if i.category == "课程未定位"][0]
        self.assertIn('"teacher"', msg)

    def test_footer_wrapped_entry_across_lines(self):
        """尾注条目被 PDF 硬换行切断（教师名后换行接 (共N周)）也要能识别。"""
        footer = "习近平新时代中国特色社会主义思想概论&巩建华\n(共4周)/16-19周/无"
        r = parse(info(footer=footer), 20)
        self.assertEqual(r.stats["unplaced_count"], 1)
        d = r.stats["unplaced_details"][0]
        self.assertEqual(d["teacher"], "巩建华")
        self.assertEqual(d["weeks"], [16, 17, 18, 19])

    def test_week_expr_wrapped_across_lines(self):
        """周次被硬换行切断：「…,15-」+ 下一行「16周/场地:…」应接回为 15-16周。

        复刻真实 PDF 中『食品工程原理实验$』单元格的原文。
        """
        text = ("食品工程原理实验$\n"
                "(5-8节)4周,8-14周(双),15-\n"
                "16周/校区:湖光校区/场地:望\n"
                "海楼C103/教师:谭明堂/教学\n"
                "班:(2026-2027-1)-s1211701x0-04/考核方式:考查")
        r = parse(info(cell(1, text)), 20)
        self.assertEqual(len(r.records), 1)
        c = r.records[0]
        self.assertEqual(c.name, "食品工程原理实验")
        self.assertEqual(c.teacher, "谭明堂")
        self.assertEqual(c.position, "望海楼C103")
        self.assertEqual(c.startSection, 5)
        self.assertEqual(c.endSection, 8)
        self.assertEqual(c.weeks, [4, 8, 10, 12, 14, 15, 16])
        self.assertEqual(c.flags, [])
        self.assertFalse(any(i.category == "周次歧义" for i in r.issues))

    def test_dangling_week_without_continuation_stays_ambiguous(self):
        """「15-」后面接的不是「数字周」时，不得乱拼，仍标记歧义。"""
        text = ("某课$\n"
                "(5-8节)4周,15-\n"
                "场地:教室A/教师:王五")
        r = parse(info(cell(1, text)), 20)
        self.assertEqual(len(r.records), 1)
        self.assertEqual(r.records[0].weeks, [])
        self.assertIn("周次歧义", r.records[0].flags)

    def test_no_marker_preserves_raw_text(self):
        r = parse(info(cell(1, "一些无法解释的残留文本")), 20)
        self.assertEqual(r.records, [])
        self.assertTrue(any(i.category == "无节次锚点" for i in r.issues))
        self.assertIn("一些无法解释的残留文本", r.issues[0].raw)


if __name__ == "__main__":
    unittest.main()
