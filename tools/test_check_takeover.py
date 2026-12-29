import unittest
from pathlib import Path

if __package__:
    from . import check_gametest_baseline as baseline
    from . import check_takeover as takeover
else:
    import check_gametest_baseline as baseline
    import check_takeover as takeover


class TakeoverGuardTest(unittest.TestCase):
    def test_inventory_matches_written_baseline_shape(self):
        names = baseline.inventory()
        self.assertGreaterEqual(len(names), 355)
        self.assertEqual(len(names), len(set(names)))

    def test_decision_and_wound_guards(self):
        takeover.check_decisions()
        takeover.check_wound_and_repair()

    def test_tree_guard(self):
        takeover.check_tree()
        self.assertFalse((Path(__file__).resolve().parents[1] / "tools/record_showcase.sh").exists())


if __name__ == "__main__":
    unittest.main()
