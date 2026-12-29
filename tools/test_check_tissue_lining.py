import unittest
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_tissue_lining as checker

SAMPLE = "\n".join([
    "FLEX_LINING_FLIGHT yaw=22.5 halfLined=repaired sealedSkipped=true chestSource=blocked ordinaryBlocked=true reload=ok breach=repaired redamage=repaired glassKept=true lampKept=true reservedKept=true",
    "FLEX_LINING_MIDFLIGHT glassFace=blocked midFlightGlass=held recoverRefused=true negativeNbt=2 refund=ok",
    "FLEX_ASSIM_SIDE assimSurface=storm_block playerSurface=chest veto=preserved normalDrop=storm_block:1 contentsDestroyed=true playerChest=intact",
    "FLEX_TISSUE_TEST fresh=100 excludedCore=true damage=detected glass=blocked playerStone=untouched removedCover=ready reserved=blocked reload=ok legacy=unclaimed",
    "FLEX_REPAIR_TEST source=calcite loose=blocked glass=blocked revoke=blocked absorbVeto=blocked placeVeto=rollback delivered=1 consumed=1 covered=1 replay=0 reload=ok",
    "WOUND_LINER sealed=0 layers=1,1,3,3,1 glassRemaining=55 resealed=0",
    "WOUND_BENT yaw=45.0 coveredFrames=144 coldReads=2 local=43->44->45 glass=blocked",
])


class CheckTissueLiningTest(unittest.TestCase):
    def test_accepts_valid_log(self):
        result = checker.parse(SAMPLE)
        self.assertGreater(result["yaw"], 10.0)
        self.assertEqual(result["negativeNbt"], 2)
        self.assertEqual(result["normalDrop"], "storm_block:1")

    def test_rejects_all_negative_controls(self):
        self.assertEqual(checker.negative_controls(SAMPLE), 16)

    def test_rejects_low_yaw(self):
        with self.assertRaises(ValueError):
            checker.parse(SAMPLE.replace("yaw=22.5", "yaw=5.0"))


if __name__ == "__main__":
    unittest.main()
