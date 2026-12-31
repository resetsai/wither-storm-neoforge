from pathlib import Path
import unittest

from check_flex_column import verify
from check_flex_column_watch import verify as watch


class ColumnTranscriptTest(unittest.TestCase):
    source = (Path(__file__).resolve().parents[1] / "docs/archive/logs/flex-column-results.txt").read_text(encoding="utf-8")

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

    def test_window_stream(self):
        text = (Path(__file__).resolve().parents[1] / "docs/archive/logs/flex-column-stream-results.txt").read_text(
            encoding="utf-8")
        self.assertIn("96036/96032", verify(text.splitlines(), stream=True))
        for old, new in (("seq=2 base=1", "seq=2 base=0"),
                         ("y=-28 reads=0", "y=-28 reads=1440"),
                         ("slices=1 bytes=438", "slices=14 bytes=438"),
                         ("rebuilt=1 reused=2", "rebuilt=3 reused=0"),
                         ("resident=14", "resident=15"),
                         ("COLUMN_RX_LEAVE seq=60 resident=0", "COLUMN_RX_LEAVE seq=60 resident=10"),
                         ("seq=1 base=0 rev=1", "seq=3 base=0 rev=1")):
            with self.subTest(field=old):
                self.assertIn(old, text)
                with self.assertRaises(ValueError):
                    verify(text.replace(old, new, 1).splitlines(), stream=True)

    def test_source_watch(self):
        docs = Path(__file__).resolve().parents[1] / "docs" / "archive" / "logs"
        first = (docs/"flex-column-watch-results.txt").read_text(encoding="utf-8")
        second = (docs/"flex-column-stream-watch-results.txt").read_text(encoding="utf-8")
        self.assertIn("14 edits", watch(first.splitlines()))
        self.assertIn("96036/96032", verify(second.splitlines(), stream=True))
        for text, check, pairs in (
                (first, watch, (("marked=false","marked=true"), ("loaded=0","loaded=1"),
                                ("auditReads=56448","auditReads=58000"), ("quiet=1169","quiet=1168"),
                                ("repaired=1","repaired=0"), ("stone=4","stone=3"),
                                ("hitDz=-1","hitDz=1"), ("rebuilt=0 reused=2","rebuilt=2 reused=0"),
                                ("reads=72 slices=1","reads=144 slices=1"))),
                (second, lambda lines: verify(lines,stream=True),
                 (("reads=144 slices=1","reads=2016 slices=1"), ("reads=144 changed=1","reads=27000 changed=1"),
                  ("fullReads=27000","fullReads=54000"), ("dirty=0","dirty=1")))):
            for old, new in pairs:
                with self.subTest(field=old):
                    self.assertIn(old, text)
                    with self.assertRaises((ValueError, KeyError)):
                        check(text.replace(old,new,1).splitlines())

    def test_reject_duplicate_and_missing(self):
        lines = self.source.splitlines()
        for bad in (lines[:-1], lines[1:], lines + lines):
            with self.assertRaises(ValueError):
                verify(bad)


if __name__ == "__main__":
    unittest.main()
