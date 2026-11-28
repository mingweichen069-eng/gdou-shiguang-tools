import csv
import json
import tempfile
import unittest
from pathlib import Path

import fitz

import main
from validator import validate

REAL_PDF = Path(r"D:\DestTop\KEBIAO.pdf")
TEMPLATE = Path(r"D:\DestTop\shiguangschedule_1788876157762.json")


def make_blank_pdf(path: Path) -> None:
    doc = fitz.open()
    doc.new_page(width=595, height=842)
    doc.save(path)
    doc.close()


class EndToEndTest(unittest.TestCase):
    @unittest.skipUnless(REAL_PDF.exists() and TEMPLATE.exists(), "用户提供的示例文件不在本机，跳过")
    def test_real_pdf_produces_importable_json(self):
        with tempfile.TemporaryDirectory() as d:
            out = Path(d) / "output"
            rc = main.main([
                "--pdf", str(REAL_PDF),
                "--template", str(TEMPLATE),
                "--yes", "--out", str(out),
            ])
            self.assertEqual(rc, 0)

            json_path = out / "schedule.json"
            csv_path = out / "preview.csv"
            err_path = out / "errors.txt"
            for p in (json_path, csv_path, err_path):
                self.assertTrue(p.exists(), p)

            doc = json.loads(json_path.read_text(encoding="utf-8"))
            self.assertEqual(list(doc.keys()),
                             ["courses", "timeSlots", "config", "comboSchedule"])
            self.assertIsNone(doc["comboSchedule"])
            self.assertEqual(len(doc["courses"]), 38)
            self.assertEqual(len(doc["timeSlots"]), 10)
            self.assertEqual(doc["config"]["semesterStartDate"], "2026-08-31")
            self.assertEqual(doc["config"]["semesterTotalWeeks"], 20)
            self.assertEqual(doc["config"]["firstDayOfWeek"], 1)

            report = validate(doc)
            self.assertTrue(report.ok, report.errors)
            self.assertEqual(report.stats["courses"], 38)
            self.assertEqual(report.conflict_course_count, 0)

            errs = err_path.read_text(encoding="utf-8")
            self.assertIn("其他课程", errs)
            self.assertIn("JSON 校验结果           : PASS", errs)
            with csv_path.open("r", encoding="utf-8-sig", newline="") as f:
                rows = list(csv.reader(f))
            self.assertEqual(len(rows), 1 + 38 + 5)  # 表头 + 课程 + 未定位记录

    def test_scanned_pdf_still_emits_valid_empty_json(self):
        """PDF 无法提取文字：产出可解析的空课表 + 明确异常，不编造数据。"""
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            pdf = root / "blank.pdf"
            make_blank_pdf(pdf)
            out = root / "out"
            rc = main.main([
                "--pdf", str(pdf), "--yes", "--no-ocr", "--out", str(out),
            ])
            self.assertEqual(rc, 0)
            doc = json.loads((out / "schedule.json").read_text(encoding="utf-8"))
            self.assertEqual(doc["courses"], [])
            self.assertEqual(doc["timeSlots"], [])
            self.assertIsNone(doc["config"]["semesterStartDate"])
            self.assertTrue(validate(doc).ok)
            self.assertIn("无可提取文字", (out / "errors.txt").read_text(encoding="utf-8"))

    def test_batch_directory(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            pdfs = root / "pdfs"
            pdfs.mkdir()
            for i in range(2):
                make_blank_pdf(pdfs / f"p{i}.pdf")
            out = root / "out"
            rc = main.main(["--pdf", str(pdfs), "--yes", "--no-ocr", "--out", str(out)])
            self.assertEqual(rc, 0)
            self.assertTrue((out / "summary.json").exists())
            summary = json.loads((out / "summary.json").read_text(encoding="utf-8"))
            self.assertEqual(len(summary), 2)
            for i in range(2):
                self.assertTrue((out / f"p{i}" / "schedule.json").exists())
            self.assertTrue((out / "summary.json").exists())


if __name__ == "__main__":
    unittest.main()
