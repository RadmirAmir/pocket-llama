"""Properties of the local metrics. No downloads or user files."""
import random
import unittest

import ocr
import ocr_hard
import ocr_receipts


class Metrics(unittest.TestCase):
    def test_long_distance_agrees_with_matrix(self):
        rng = random.Random(139)
        for _ in range(120):
            a, b = ("".join(rng.choices("a-b Москва1Ёё2℉", k=rng.randrange(140)))
                    for _ in range(2))
            self.assertEqual(ocr_hard.distance(a, b), ocr.edits(a, b))

    def test_totals_are_exact_per_receipt(self):
        page = dict(sample=True, words=["TEA TEA", "12.00"], total="12.00")
        base = dict(rejected=False, ms=1, detectionMs=.5)

        def measure(printed):
            return ocr_receipts.measure(page, dict(base, lines=[printed]), ocr.normalized)

        self.assertEqual(measure("tea 12.00")["correct"], 2)
        self.assertEqual(measure("12.00 tea tea TEA")["correct"], 3)
        self.assertEqual(measure("tea RM12.00")["amountPresent"], 1)
        for s in ("112.00", "12.001", "12,00", "-12.00", "12.0", "1,012.00", "12 00"):
            self.assertEqual(measure(s)["amountPresent"], 0)
        reporting = ocr_receipts.score
        pages = {"1": page, "2": dict(page, total="98.50", sample=False, words=["98.50"])}
        runs = [dict(base, cold=True, case="1", lines=["TEA TEA 12.00"]),
                dict(base, cold=False, case="1", lines=["98.50"]),
                dict(base, cold=False, case="2", lines=[], rejected=True)]
        scores = reporting(runs, pages, ocr.normalized)
        self.assertEqual(scores['print']['reference'], 4)
        self.assertEqual(scores['print']['correct'], 0)
        self.assertEqual(scores['print']['amountPresent'], 0)
        self.assertEqual(scores['held']['rejected'], 1)
        for broken in (runs[:-1], [runs[0], runs[2], runs[1]], [runs[0], runs[1], runs[1]]):
            with self.assertRaises(ValueError):
                reporting(broken, pages, ocr.normalized)


if __name__ == "__main__":
    unittest.main()
