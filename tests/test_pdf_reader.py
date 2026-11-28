import tempfile
import unittest
from pathlib import Path

import fitz

from pdf_reader import detect_pdf_type, read_pdf

REAL_PDF = Path(r"D:\DestTop\KEBIAO.pdf")


class PdfReaderTest(unittest.TestCase):
    @unittest.skipUnless(REAL_PDF.exists(), "真实课表 PDF 不在本机，跳过")
    def test_real_timetable_pdf(self):
        from course_parser import parse
        self.assertEqual(detect_pdf_type(REAL_PDF), "table")
        info = read_pdf(REAL_PDF)
        self.assertEqual(info.page_count, 3)
        self.assertGreater(len(info.cells), 20)
        self.assertEqual(info.day_by_col, {2: 1, 3: 2, 4: 3, 5: 4, 6: 5, 7: 6, 8: 7})
        self.assertIn("其他课程", info.raw_text)
        self.assertIn("劳动教育2", info.footer_text)
        r = parse(info, 20)
        self.assertEqual(r.stats["marker_count"], 38)
        self.assertEqual(r.stats["records_after_merge"], 38)
        self.assertEqual(r.stats["unplaced_count"], 5)
        self.assertEqual(r.stats["ambiguous_count"], 5)  # 仅 5 条未定位课程

    def test_pdf_without_extractable_text(self):
        """空白/扫描型 PDF：明确报告「无法提取文字」，不崩、不编造课程。"""
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "blank.pdf"
            doc = fitz.open()
            doc.new_page(width=595, height=842)
            doc.save(p)
            doc.close()

            self.assertEqual(detect_pdf_type(p), "scanned")
            info = read_pdf(p, ocr=False)
            self.assertEqual(info.page_count, 1)
            self.assertEqual(info.cells, [])
            self.assertTrue(any("无可提取文字" in n for n in info.notes), info.notes)

            from course_parser import parse
            r = parse(info, 20)
            self.assertEqual(r.records, [])
            self.assertEqual(r.stats["marker_count"], 0)

    def test_coordinate_fallback_without_table_lines(self):
        """无表格线的文字版 PDF：按星期表头坐标切列，不串列。"""
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "textonly.pdf"
            doc = fitz.open()
            page = doc.new_page(width=800, height=200)
            headers = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
            names = ["Math", "Phys", "Chem", "Bio", "Hist", "Art", "Music"]
            xs = [40, 140, 240, 340, 440, 540, 640]
            for h, x in zip(headers, xs):
                page.insert_text((x, 40), h, fontsize=10)
            for name, x in zip(names, xs):
                page.insert_text((x, 90), name, fontsize=10)
                page.insert_text((x, 110), "(1-2)1-8w", fontsize=8)
            doc.save(p)
            doc.close()

            info = read_pdf(p, ocr=False)
            self.assertTrue(any(c.source == "coordinates" for c in info.cells), info.notes)
            by_day = {c.day: c.text for c in info.cells}
            self.assertIn("Math", by_day.get(1, ""))
            self.assertIn("Phys", by_day.get(2, ""))
            self.assertIn("Music", by_day.get(7, ""))
            self.assertNotIn("Phys", by_day.get(1, ""))


if __name__ == "__main__":
    unittest.main()
