import json
import unittest

from wecom_sync import (build_public_report, merge_courses, parse_wecom_json,
                        report_lines)


class WeComSyncTest(unittest.TestCase):
    def test_kblist_and_identity_stripped(self):
        data = {
            "xsxx": {"xh": "2023123456", "xm": "张三", "sfzh": "440..."},
            "kbList": [{
                "kch": "001", "kcmc": "大学英语", "xm": "李老师", "xqj": "1",
                "jc": "1-2", "zcd": "1-16周", "cdmc": "教学楼A101",
                "xf": "3", "kcxzmc": "必修",
            }],
        }
        r = parse_wecom_json(json.dumps(data, ensure_ascii=False))
        self.assertTrue(r.ok)
        self.assertEqual(r.courses[0].name, "大学英语")
        self.assertEqual(r.courses[0].teacher, "李老师")
        self.assertEqual(r.courses[0].day, 1)
        self.assertEqual((r.courses[0].start_section, r.courses[0].end_section), (1, 2))
        self.assertEqual(r.courses[0].weeks, list(range(1, 17)))
        self.assertIn("xsxx", r.dropped_fields)
        text = json.dumps(r.to_dict(), ensure_ascii=False)
        self.assertNotIn("2023123456", text)
        self.assertNotIn("张三", text)

    def test_bare_list_chinese_keys(self):
        data = [{"课程名称": "海洋经济学", "星期": "星期五", "节次": "第3-4节",
                 "周次": "2-8周", "地点": "钟海楼0301", "教师": "王老师"}]
        r = parse_wecom_json(json.dumps(data, ensure_ascii=False))
        self.assertTrue(r.ok)
        c = r.courses[0]
        self.assertEqual(c.day, 5)
        self.assertEqual((c.start_section, c.end_section), (3, 4))
        self.assertEqual(c.weeks, list(range(2, 9)))
        self.assertEqual(c.position, "钟海楼0301")

    def test_text_wrapper_and_nested_data(self):
        text = "以下是课表数据：\n" + json.dumps(
            {"data": {"result": {"items": [
                {"kcmc": "物理实验", "xqj": 2, "jc": "5", "zcd": [1, 3, 5]}
            ]}}}, ensure_ascii=False) + "\n以上。"
        r = parse_wecom_json(text)
        self.assertTrue(r.ok)
        self.assertEqual(r.courses[0].weeks, [1, 3, 5])
        self.assertEqual(r.courses[0].name, "物理实验")

    def test_day_text_variants(self):
        data = [
            {"kcmc": "A", "xqjmc": "星期一", "jc": "1", "zcd": "1周"},
            {"kcmc": "B", "xqj": "周日", "jc": "1", "zcd": "1周"},
            {"kcmc": "C", "xqj": "Mon", "jc": "1", "zcd": "1周"},
        ]
        r = parse_wecom_json(json.dumps(data, ensure_ascii=False))
        self.assertEqual([c.day for c in r.courses], [1, 7, 1])

    def test_ambiguous_week_reported_not_guessed(self):
        data = [{"kcmc": "A", "xqj": "1", "jc": "1", "zcd": "每周"}]
        r = parse_wecom_json(json.dumps(data, ensure_ascii=False))
        self.assertTrue(r.ok)
        self.assertEqual(r.courses[0].weeks, [])
        self.assertTrue(any("周次" in x for x in r.courses[0].issues))

    def test_non_contiguous_periods_flagged(self):
        data = [{"kcmc": "A", "xqj": "1", "jc": "1,3", "zcd": "1周"}]
        r = parse_wecom_json(json.dumps(data, ensure_ascii=False))
        self.assertEqual((r.courses[0].start_section, r.courses[0].end_section), (1, 3))
        self.assertTrue(any("不连续" in x for x in r.courses[0].issues))

    def test_duplicate_rows_collapsed(self):
        item = {"kcmc": "A", "xqj": "1", "jc": "1", "zcd": "1周"}
        r = parse_wecom_json(json.dumps([item, item], ensure_ascii=False))
        self.assertEqual(len(r.courses), 1)
        self.assertTrue(any("重复" in x for x in r.issues))

    def test_invalid_json_and_missing_list(self):
        with self.assertRaises(ValueError):
            parse_wecom_json("这不是 JSON")
        r = parse_wecom_json(json.dumps({"foo": "bar"}, ensure_ascii=False))
        self.assertFalse(r.ok)
        self.assertTrue(r.issues)

    def test_public_elective_report(self):
        data = [
            {"kcmc": "必修课", "xqj": "1", "jc": "1", "zcd": "1周", "xf": "3", "kcxzmc": "必修"},
            {"kcmc": "影视鉴赏", "xqj": "2", "jc": "1", "zcd": "1周",
             "xf": "2", "kcxzmc": "公共选修课", "cj": "87", "jd": "3.5", "xnxqmc": "2026-2027-1"},
            {"kcmc": "海洋文化", "xqj": "3", "jc": "1", "zcd": "1周",
             "xf": "2", "kcxzmc": "通识教育", "cj": "90", "jd": "3.8"},
        ]
        r = parse_wecom_json(json.dumps(data, ensure_ascii=False))
        p = r.public_electives
        self.assertEqual(p["total"], 2)
        self.assertEqual(p["credit"], 4.0)
        self.assertEqual(p["graded"], 2)
        self.assertAlmostEqual(p["avgGradePoint"], 3.65, places=2)
        self.assertEqual(len(p["detail"]), 2)
        lines = report_lines(p)
        self.assertTrue(any("公选课门数" in x for x in lines))

    def test_public_report_accepts_dict_rows(self):
        p = build_public_report([{"name": "A", "nature": "通识", "credit": "1", "grade": "",
                                  "gradePoint": "", "term": "", "weeksText": ""}])
        self.assertEqual(p["total"], 1)
        self.assertTrue(p["note"])

    def test_merge_courses_fills_blanks(self):
        a = [{"name": "A", "day": 1, "startSection": 1, "endSection": 2,
              "weeksText": "1-16", "grade": ""}]
        b = [{"name": "A", "day": 1, "startSection": 1, "endSection": 2,
              "weeksText": "", "grade": "88"}]
        merged = merge_courses(a, b)
        self.assertEqual(len(merged), 1)
        self.assertEqual(merged[0]["weeksText"], "1-16")
        self.assertEqual(merged[0]["grade"], "88")


if __name__ == "__main__":
    unittest.main()
