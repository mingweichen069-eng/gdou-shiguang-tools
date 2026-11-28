import copy
import unittest

import config as config_mod
from course_parser import CourseRecord
from json_exporter import build_document
from validator import validate


def base_doc(courses=None, slots=None):
    cfg = config_mod.load_config(None)
    cfg["timeSlots"] = slots or []
    cfg["semesterStartDate"] = "2026-09-07"
    recs = courses if courses is not None else [
        CourseRecord("课程A", "张老师", "A101", 1, 1, 2, [1, 2, 3])
    ]
    return build_document(recs, cfg)


def course(**kw):
    c = {"name": "课程A", "teacher": "张老师", "position": "A101", "day": 1,
         "startSection": 1, "endSection": 2, "weeks": [1, 2, 3],
         "isCustomTime": False, "customStartTime": None, "customEndTime": None,
         "color": 0, "remark": None, "credit": None}
    c.update(kw)
    return c


class ValidatorTest(unittest.TestCase):
    def test_valid_document(self):
        r = validate(base_doc())
        self.assertTrue(r.ok, r.errors)
        self.assertEqual(r.stats["courses"], 1)

    def test_top_level_keys(self):
        doc = base_doc()
        for k in ("courses", "timeSlots", "config", "comboSchedule"):
            bad = copy.deepcopy(doc)
            del bad[k]
            self.assertFalse(validate(bad).ok)

    def test_time_slot_numbering(self):
        doc = base_doc(slots=[{"number": 2, "startTime": "08:00", "endTime": "08:45", "alias": None}])
        self.assertFalse(validate(doc).ok)

    def test_time_slot_bad_format(self):
        doc = base_doc()
        doc["timeSlots"] = [{"number": 1, "startTime": "8:00", "endTime": "08:45", "alias": None}]
        self.assertFalse(validate(doc).ok)

    def test_time_slot_start_after_end(self):
        doc = base_doc(slots=[{"number": 1, "startTime": "09:00", "endTime": "08:45", "alias": None}])
        self.assertFalse(validate(doc).ok)

    def test_time_slot_overlap(self):
        doc = base_doc(slots=[
            {"number": 1, "startTime": "08:00", "endTime": "08:50", "alias": None},
            {"number": 2, "startTime": "08:45", "endTime": "09:35", "alias": None},
        ])
        r = validate(doc)
        self.assertFalse(r.ok)
        self.assertTrue(any("重叠" in e for e in r.errors))

    def test_time_slot_non_overlap_ok(self):
        doc = base_doc(slots=[
            {"number": 1, "startTime": "08:00", "endTime": "08:45", "alias": None},
            {"number": 2, "startTime": "08:55", "endTime": "09:40", "alias": None},
        ])
        self.assertTrue(validate(doc).ok)

    def test_day_range(self):
        for day in (0, 8, "1", None):
            doc = base_doc()
            doc["courses"][0]["day"] = day
            self.assertFalse(validate(doc).ok, day)

    def test_weeks_must_be_int_array(self):
        for weeks in ("1-3", [1, "2"], [1, 1.5], None):
            doc = base_doc()
            doc["courses"][0]["weeks"] = weeks
            self.assertFalse(validate(doc).ok, weeks)

    def test_weeks_within_semester(self):
        doc = base_doc()
        doc["courses"][0]["weeks"] = [1, 21]
        doc["config"]["semesterTotalWeeks"] = 20
        self.assertFalse(validate(doc).ok)

    def test_sections_reasonable(self):
        for ss, es in [(0, 2), (3, 2), (1, 99)]:
            doc = base_doc()
            doc["courses"][0]["startSection"], doc["courses"][0]["endSection"] = ss, es
            self.assertFalse(validate(doc).ok, (ss, es))

    def test_custom_time_hhmm(self):
        doc = base_doc()
        doc["courses"][0]["isCustomTime"] = True
        doc["courses"][0]["customStartTime"] = "08:00"
        doc["courses"][0]["customEndTime"] = "07:00"
        r = validate(doc)
        self.assertFalse(r.ok)
        doc["courses"][0]["customStartTime"] = "8:00"
        self.assertFalse(validate(doc).ok)
        doc["courses"][0]["customStartTime"] = "08:00"
        doc["courses"][0]["customEndTime"] = "09:30"
        self.assertTrue(validate(doc).ok)

    def test_missing_required_fields(self):
        for k in ("name", "teacher", "position", "day"):
            doc = base_doc()
            del doc["courses"][0][k]
            self.assertFalse(validate(doc).ok, k)

    def test_conflict_detected_but_courses_kept(self):
        doc = base_doc(courses=[
            CourseRecord("课程A", "张", "A101", 1, 1, 2, [1, 2, 3]),
            CourseRecord("课程B", "李", "B202", 1, 2, 3, [3, 4]),
        ])
        r = validate(doc)
        self.assertTrue(r.ok)                       # 冲突不是格式错误
        self.assertEqual(len(r.conflicts), 1)
        self.assertEqual(r.conflict_course_count, 2)
        self.assertEqual(len(doc["courses"]), 2)   # 绝不自动去重
        self.assertEqual(r.conflicts[0]["weeks"], [3])

    def test_disjoint_weeks_no_conflict(self):
        doc = base_doc(courses=[
            CourseRecord("课程A", "张", "A101", 1, 1, 2, [1, 2]),
            CourseRecord("课程B", "李", "B202", 1, 1, 2, [5, 6]),
        ])
        self.assertEqual(len(validate(doc).conflicts), 0)

    def test_unexplained_data_loss(self):
        r = validate(base_doc(), parse_stats={
            "marker_count": 5, "records_before_merge": 3, "records_after_merge": 3,
            "merged_count": 0, "unplaced_count": 0,
        })
        self.assertFalse(r.ok)
        self.assertTrue(any("数据丢失" in e for e in r.errors))

    def test_json_standard_module_parseable(self):
        doc = base_doc()
        doc["courses"][0]["weeks"] = [1, object()]  # 不可序列化类型
        # json.dumps 会抛 TypeError，validator 应先捕获
        r = validate(doc)
        self.assertFalse(r.ok)
        self.assertTrue(any("标准 json" in e for e in r.errors))


if __name__ == "__main__":
    unittest.main()
