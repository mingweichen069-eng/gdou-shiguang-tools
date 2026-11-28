import unittest

from week_parser import expand, parse_weeks


class WeekParserTest(unittest.TestCase):
    def test_plain_range(self):
        self.assertEqual(expand("1-16周"), list(range(1, 17)))

    def test_prefix_di(self):
        self.assertEqual(expand("第1-16周"), list(range(1, 17)))

    def test_zhi(self):
        self.assertEqual(expand("1至16周"), list(range(1, 17)))

    def test_dunhao_separator(self):
        self.assertEqual(expand("1-8、10-16周"), list(range(1, 9)) + list(range(10, 17)))

    def test_fullwidth(self):
        self.assertEqual(expand("１－１６周（单周）"), [1, 3, 5, 7, 9, 11, 13, 15])

    def test_comma_ranges_and_single(self):
        self.assertEqual(
            expand("1-4周,6-15周,17周"),
            [1, 2, 3, 4] + list(range(6, 16)) + [17],
        )
        self.assertEqual(expand("1-6周,8周"), [1, 2, 3, 4, 5, 6, 8])
        self.assertEqual(expand("5周,9-11周"), [5, 9, 10, 11])

    def test_di_single_week(self):
        self.assertEqual(expand("第14周"), [14])
        self.assertEqual(expand("第6周"), [6])

    def test_odd_even_whole_semester(self):
        self.assertEqual(expand("单周", 16), [1, 3, 5, 7, 9, 11, 13, 15])
        self.assertEqual(expand("双周", 16), [2, 4, 6, 8, 10, 12, 14, 16])
        r = parse_weeks("单周", None)
        self.assertTrue(r.ambiguous)  # 没有总周数 -> 标记为待确认

    def test_odd_even_suffix(self):
        self.assertEqual(expand("1-16周单周"), [1, 3, 5, 7, 9, 11, 13, 15])
        self.assertEqual(expand("1-16周(单周)"), [1, 3, 5, 7, 9, 11, 13, 15])
        self.assertEqual(expand("1-16周（双周）"), [2, 4, 6, 8, 10, 12, 14, 16])
        self.assertEqual(expand("1-16周(单)"), [1, 3, 5, 7, 9, 11, 13, 15])

    def test_parity_applies_only_to_own_token(self):
        # 2周 不该被 (单) 影响；7-13 才是单周
        self.assertEqual(expand("2周,7-13周(单)"), [2, 7, 9, 11, 13])
        self.assertEqual(expand("1-3周(单),7-13周(单)"), [1, 3, 7, 9, 11, 13])
        self.assertEqual(expand("2-4周(双)"), [2, 4])
        self.assertEqual(expand("8-12周(双)"), [8, 10, 12])
        self.assertEqual(expand("8-10周(双)"), [8, 10])

    def test_line_broken_parity(self):
        # PDF 换行把右括号切到下一行
        self.assertEqual(expand("7-13周(单"), [7, 9, 11, 13])

    def test_stop_week(self):
        expected = [1, 2, 3, 4, 5, 6, 7, 9, 10, 11, 12, 13, 14, 15, 16]
        self.assertEqual(expand("1-16周（第8周停课）"), expected)
        self.assertEqual(expand("1-16周(第8周停课)"), expected)
        self.assertEqual(parse_weeks("1-16周（第8周停课）").excluded, [8])

    def test_total_weeks_clip(self):
        r = parse_weeks("16-19周", total_weeks=16)
        self.assertEqual(r.weeks, [16])
        self.assertEqual(r.out_of_range, [17, 18, 19])
        self.assertFalse(r.ambiguous)

    def test_ambiguous(self):
        for bad in ["", "未知", "1-周", "0周", "5-3周", "第周"]:
            with self.subTest(bad=bad):
                r = parse_weeks(bad, 20)
                self.assertTrue(r.ambiguous, bad)
                self.assertEqual(r.weeks, [])

    def test_all_real_pdf_expressions(self):
        cases = {
            "1-5周,7-10周": [1, 2, 3, 4, 5, 7, 8, 9, 10],
            "1-11周,13-14周": list(range(1, 12)) + [13, 14],
            "3-4周,6-11周": [3, 4, 6, 7, 8, 9, 10, 11],
            "2周,7-13周(单),14周": [2, 7, 9, 11, 13, 14],
            "1-17周": list(range(1, 18)),
            "13-16周": [13, 14, 15, 16],
            "1-5周,7-14周": list(range(1, 6)) + list(range(7, 15)),
            "1-6周": list(range(1, 7)),
            "7-12周": list(range(7, 13)),
            "1-10周": list(range(1, 11)),
            "6-9周": [6, 7, 8, 9],
        }
        for expr, expected in cases.items():
            with self.subTest(expr=expr):
                self.assertEqual(expand(expr, 20), expected)


if __name__ == "__main__":
    unittest.main()
