"""server.export_edited（简单界面「保存修改」后端）的单元测试。"""
from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import server  # noqa: E402
from validator import validate  # noqa: E402


def _tmp_out():
    return Path(tempfile.mkdtemp(prefix="sgs_edit_test_"))


class ExportEditedTest(unittest.TestCase):
    def setUp(self):
        self._orig_out = server.OUT_DIR
        server.OUT_DIR = _tmp_out()

    def tearDown(self):
        server.OUT_DIR = self._orig_out

    def test_basic_save_with_weeks_text(self):
        r = server.export_edited({"courses": [
            {"name": "高等数学", "teacher": "张三", "position": "A101",
             "day": 1, "startSection": 1, "endSection": 2, "weeksText": "1-16"},
            {"name": "体育", "teacher": "", "position": "",
             "day": 5, "startSection": 3, "endSection": 4, "weeksText": "1-8,10-16"},
        ]})
        self.assertTrue(r["ok"], r.get("error"))
        self.assertTrue(r["jsonValid"])
        doc = json.loads((server.OUT_DIR / "schedule.json").read_text(encoding="utf-8"))
        self.assertEqual(len(doc["courses"]), 2)
        self.assertEqual(doc["courses"][0]["weeks"], list(range(1, 17)))
        self.assertEqual(doc["courses"][1]["weeks"],
                         [1, 2, 3, 4, 5, 6, 7, 8, 10, 11, 12, 13, 14, 15, 16])
        self.assertEqual(doc["comboSchedule"], None)

    def test_parity_and_dropped_weeks(self):
        r = server.export_edited({"courses": [
            {"name": "实验课", "day": 3, "startSection": 5, "endSection": 6,
             "weeksText": "1-16(双)"},
        ]})
        self.assertTrue(r["ok"])
        doc = json.loads((server.OUT_DIR / "schedule.json").read_text(encoding="utf-8"))
        self.assertEqual(doc["courses"][0]["weeks"], [2, 4, 6, 8, 10, 12, 14, 16])

    def test_remark_is_kept(self):
        r = server.export_edited({"courses": [
            {"name": "劳动教育3(实验)", "day": 7, "startSection": 9, "endSection": 10,
             "weeksText": "7-9", "remark": "时间以教师通知为准"},
        ]})
        self.assertTrue(r["ok"])
        doc = json.loads((server.OUT_DIR / "schedule.json").read_text(encoding="utf-8"))
        self.assertEqual(doc["courses"][0]["remark"], "时间以教师通知为准")

    def test_missing_name_rejected(self):
        r = server.export_edited({"courses": [
            {"name": "  ", "day": 1, "startSection": 1, "endSection": 2, "weeksText": "1-16"},
        ]})
        self.assertFalse(r["ok"])
        self.assertIn("课程名称", r["error"])

    def test_bad_day_rejected(self):
        r = server.export_edited({"courses": [
            {"name": "课", "day": 9, "startSection": 1, "endSection": 2, "weeksText": "1-16"},
        ]})
        self.assertFalse(r["ok"])
        self.assertIn("星期", r["error"])

    def test_empty_weeks_rejected(self):
        r = server.export_edited({"courses": [
            {"name": "课", "day": 1, "startSection": 1, "endSection": 2, "weeksText": ""},
        ]})
        self.assertFalse(r["ok"])
        self.assertIn("周次", r["error"])

    def test_unrecognizable_weeks_rejected(self):
        r = server.export_edited({"courses": [
            {"name": "课", "day": 1, "startSection": 1, "endSection": 2, "weeksText": "abc周"},
        ]})
        self.assertFalse(r["ok"])
        self.assertIn("无法识别", r["error"])

    def test_section_order_rejected(self):
        r = server.export_edited({"courses": [
            {"name": "课", "day": 1, "startSection": 4, "endSection": 2, "weeksText": "1-16"},
        ]})
        self.assertFalse(r["ok"])
        self.assertIn("节次", r["error"])

    def test_weeks_out_of_semester_are_clamped_by_parser(self):
        # 周次超出学期范围会被裁剪（与 PDF 解析行为一致），仍可保存
        r = server.export_edited({"courses": [
            {"name": "课", "day": 2, "startSection": 1, "endSection": 2,
             "weeksText": "19-25"},
        ]})
        self.assertTrue(r["ok"])
        doc = json.loads((server.OUT_DIR / "schedule.json").read_text(encoding="utf-8"))
        self.assertTrue(all(w <= 20 for w in doc["courses"][0]["weeks"]))

    def test_conflicts_reported_not_deleted(self):
        r = server.export_edited({"courses": [
            {"name": "生物化学", "day": 1, "startSection": 5, "endSection": 6,
             "weeksText": "1-16"},
            {"name": "劳动教育3", "day": 1, "startSection": 5, "endSection": 6,
             "weeksText": "3"},
        ]})
        self.assertTrue(r["ok"])
        self.assertEqual(r["stats"]["conflicts"], 1)
        self.assertEqual(r["stats"]["courses"], 2)  # 两条都保留
        doc = json.loads((server.OUT_DIR / "schedule.json").read_text(encoding="utf-8"))
        self.assertEqual(len(doc["courses"]), 2)

    def test_empty_list_rejected(self):
        r = server.export_edited({"courses": []})
        self.assertFalse(r["ok"])


if __name__ == "__main__":
    unittest.main()
