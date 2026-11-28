import json
import tempfile
import unittest
from pathlib import Path

import config as config_mod
from course_parser import CourseRecord
from json_exporter import COURSE_FIELDS, apply_overrides, build_document, write_json


def rec(name="课程", day=1, ss=1, es=2, weeks=None):
    return CourseRecord(name, "教师", "教室", day, ss, es, weeks or [1, 2, 3])


class JsonExporterTest(unittest.TestCase):
    def test_exact_schema(self):
        cfg = config_mod.load_config(None)
        doc = build_document([rec()], cfg, combo_schedule=None)
        self.assertEqual(list(doc.keys()), ["courses", "timeSlots", "config", "comboSchedule"])
        self.assertIsNone(doc["comboSchedule"])
        self.assertEqual(list(doc["courses"][0].keys()), list(COURSE_FIELDS))
        c = doc["courses"][0]
        self.assertEqual(c["weeks"], [1, 2, 3])
        self.assertIsNone(c["remark"])
        self.assertIsNone(c["credit"])
        self.assertFalse(c["isCustomTime"])
        self.assertIsNone(c["customStartTime"])
        self.assertIsNone(c["customEndTime"])
        self.assertIsInstance(c["color"], int)
        # 源码导入模型没有 id 字段，不应生成
        self.assertNotIn("id", c)
        self.assertEqual(set(doc["config"]), set(config_mod.CONFIG_KEYS))

    def test_no_time_slots_is_allowed(self):
        """PDF/用户没给作息时间时输出空数组，不得编造。"""
        cfg = config_mod.load_config(None)
        self.assertEqual(cfg["timeSlots"], [])
        self.assertIsNone(cfg["semesterStartDate"])
        doc = build_document([rec()], cfg)
        self.assertEqual(doc["timeSlots"], [])
        self.assertIsNone(doc["config"]["semesterStartDate"])

    def test_time_slots_normalized_and_sorted(self):
        cfg = config_mod.load_config(None)
        cfg["timeSlots"] = [
            {"number": 2, "startTime": "09:00", "endTime": "09:45", "alias": None},
            {"number": 1, "startTime": "08:10", "endTime": "08:55", "alias": "早"},
        ]
        doc = build_document([rec()], cfg)
        self.assertEqual([s["number"] for s in doc["timeSlots"]], [1, 2])

    def test_same_name_same_color(self):
        cfg = config_mod.load_config(None)
        doc = build_document([rec("甲"), rec("乙"), rec("甲", day=3)], cfg)
        colors = [c["color"] for c in doc["courses"]]
        self.assertEqual(colors[0], colors[2])
        self.assertNotEqual(colors[0], colors[1])

    def test_config_from_template(self):
        with tempfile.TemporaryDirectory() as d:
            tpl = Path(d) / "tpl.json"
            tpl.write_text(json.dumps({
                "courses": [{"name": "不该被带入"}],
                "timeSlots": [{"number": 1, "startTime": "08:10", "endTime": "08:55", "alias": None}],
                "config": {"semesterStartDate": "2026-08-31", "semesterTotalWeeks": 20,
                           "defaultClassDuration": 45, "defaultBreakDuration": 10, "firstDayOfWeek": 1},
            }, ensure_ascii=False), encoding="utf-8")
            cfg = config_mod.config_from_template(tpl)
            self.assertEqual(cfg["semesterStartDate"], "2026-08-31")
            self.assertEqual(len(cfg["timeSlots"]), 1)
            doc = build_document([rec()], cfg)
            self.assertEqual(len(doc["courses"]), 1)
            self.assertNotEqual(doc["courses"][0]["name"], "不该被带入")

    def test_overrides_set_add_drop(self):
        cfg = config_mod.load_config(None)
        doc = build_document([rec("甲"), rec("乙"), rec("丙")], cfg)
        out = apply_overrides(doc, {
            "set": {"2": {"teacher": "张三", "weeks": [5, 6]}},
            "drop": [3],
            "add": [{"name": "丁", "teacher": "", "position": "", "day": 7,
                     "startSection": 9, "endSection": 10, "weeks": [1]}],
            "config": {"semesterStartDate": "2026-09-07"},
        })
        self.assertEqual(len(out["courses"]), 3)
        self.assertEqual(out["courses"][1]["teacher"], "张三")
        self.assertEqual(out["courses"][1]["weeks"], [5, 6])
        self.assertEqual(out["courses"][2]["name"], "丁")
        self.assertEqual(out["config"]["semesterStartDate"], "2026-09-07")
        self.assertEqual(len(doc["courses"]), 3)  # 原文档未被修改

    def test_write_json_roundtrip(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "schedule.json"
            doc = build_document([rec()], config_mod.load_config(None))
            write_json(p, doc)
            loaded = json.loads(p.read_text(encoding="utf-8"))
            self.assertEqual(loaded, doc)


if __name__ == "__main__":
    unittest.main()
