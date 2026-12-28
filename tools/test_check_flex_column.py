from pathlib import Path
import unittest

from check_flex_column import verify


class ColumnTranscriptTest(unittest.TestCase):
    source = (Path(__file__).resolve().parents[1] / "docs/flex-column-results.txt").read_text(encoding="utf-8")

    def test_evidence(self):
        self.assertIn("96036/96032", verify(self.source.splitlines()))

    def test_reject_incomplete_or_stale(self):
        for old, new in (("reopening Showcase-", "reopening Showcase-0"),
                         ("triangles=4098", "triangles=4096"),
                         ("move=true blocks=23999", "move=true blocks=24000"),
                         ("sweepDz=-2.35", "sweepDz=-1.2"),
                         ("hole=true hitDz=-1", "hole=true hitDz=1"),
                         ("action=verify blocks=23999", "action=verify blocks=24000"),
                         ("hash=7117fff8", "hash=e14b2179"),
                         ("tickets=0", "tickets=1"),
                         ("samples=81000", "samples=0"),
                         ("FLEX_COLUMN_VIEW y=1468", "MISSING y=1468")):
            with self.subTest(field=old):
                self.assertIn(old, self.source)
                with self.assertRaises(ValueError):
                    verify(self.source.replace(old, new, 1).splitlines())

    def test_reject_duplicate_and_missing(self):
        lines = self.source.splitlines()
        for bad in (lines[:-1], lines[1:], lines + lines):
            with self.assertRaises(ValueError):
                verify(bad)


if __name__ == "__main__":
    unittest.main()
