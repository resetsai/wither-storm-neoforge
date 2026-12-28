"""Synthetic log fixtures only; timings here are not observations."""

import unittest

if __package__:
    from .check_flex_perf import verify
else:
    from check_flex_perf import verify


def fixture(label, n):
    ticks = 240
    active = ticks if n else 0
    bounds = "0.0000..1.0000" if n else "NA"
    histogram = " ".join(f"controls{i}={ticks if i == n else 0}" for i in (0, 3, 5, 9))
    return "\n".join([
        f"[host] FLEX_PERF_START phase={label}",
        f"FLEX_PERF phase={label} reason=stop ticks={ticks} activeTicks={active} txErrors=0 capped=false "
        f"players=2..2 intervals=330 tickMs=1/2/3 frameMs=5/10/20 yaw={bounds} "
        f"blocks={'989..989' if n else '0..0'}",
        f"FLEX_PERF_GEOMETRY phase={label} controls={n}..{n} {histogram} unknownControls=0 "
        f"poseSamples={str(n)+'..'+str(n) if n else 'NA'} chunks={'4..4' if n else '0..0'} "
        f"unreadyTicks=0 blockedTicks=0 waveDeg={('18..18' if n == 9 else '0..0') if n else 'NA'} "
        f"tipX={bounds} tipY={bounds} tipZ={bounds} tipSpanZ={'1.0000' if n else 'NA'}",
        *(f"FLEX_PERF_TX phase={label} role={role} packets={active} hidden=0 baselines={2 if n else 0} "
          f"bytes={10000 if n else 0}" for role in ("host", "guest1"))
    ])


class PerfTests(unittest.TestCase):
    def test_table_validates_budget_inputs(self):
        log = (fixture("sample", 9).replace("240", "600")
               .replace("ticks=600 ", "ticks=600 seconds=30.000 tps=20.00 peakHeapMiB=810.23 ")
               .replace("bytes=10000", "bytes=10000 bytesPerSec=333.33")
               .replace("role=host packets=600 hidden=0 baselines=2 bytes=10000 bytesPerSec=333.33",
                        "role=host packets=600 hidden=0 baselines=2 bytes=15000 bytesPerSec=500.00")
               + '\nFLEX_PERF_ENV phase=sample cpu="test model" renderer="test" size=1280x720 render=6 '
                 'view=6 simulation=5 fpsCap=120 processors=3 java=21 heapLimitMiB=4096')
        self.assertIn("500/333 | 通过", verify(log, table=True)[0])
        slow = (log.replace("1/2/3", "1/40/51").replace("5/10/20", "25/51/52")
                .replace("810.23", "3500").replace("15000 bytesPerSec=500.00", "1500000 bytesPerSec=50000"))
        self.assertIn("刻 P95, 刻 P99, 帧 P95, 堆, 下行", verify(slow, table=True)[0])
        for before, after in (("tps=20.00", "tps=nan"), ("seconds=30", "seconds=20"),
                              ("bytesPerSec=333.33", "bytesPerSec=0"), ("810.23", "4200"),
                              ("FLEX_PERF_ENV", "OTHER"), ("989..989", "989..990")):
            with self.subTest(field=before), self.assertRaises(ValueError):
                verify(log.replace(before, after), table=True)

    def test_cohorts(self):
        log = "\n".join(fixture(f"phase{n}", n) for n in (0, 3, 5, 9))
        self.assertEqual(len(verify(log, 2, (0, 3, 5, 9), wave=True)), 4)
        verify(fixture("room", 3).replace("chunks=4..4", "chunks=2..2"))

    def test_changing_controls_and_pose_resolution(self):
        log = (fixture("ramp", 5).replace("controls=5..5", "controls=3..5")
               .replace("controls3=0 controls5=240", "controls3=60 controls5=180"))
        verify(log, controls=(3, 5))
        with self.assertRaises(ValueError):
            verify(log, controls=(9,))

    def test_invalid_samples(self):
        log = fixture("wave", 9)
        for before, after in (
            ("controls9=240", "controls9=239"), ("controls=9..9", "controls=3..9"),
            ("unknownControls=0", "unknownControls=1"), ("poseSamples=9..9", "poseSamples=7..7"),
            ("tipSpanZ=1.0000", "tipSpanZ=1.1"), ("tipX=0.0000", "tipX=nan"),
            ("waveDeg=18..18", "waveDeg=0..18"), ("waveDeg=18..18", "waveDeg=18..23"),
            ("chunks=4..4", "chunks=2..2"), ("unreadyTicks=0", "unreadyTicks=1"),
            ("blockedTicks=0", "blockedTicks=1"), ("activeTicks=240", "activeTicks=239"),
            ("players=2..2", "players=1..2"), ("role=guest1", "role=host"),
            ("packets=240", "packets=239"), ("txErrors=0", "txErrors=1"),
            ("capped=false", "capped=true"), ("tickMs=1/2/3", "tickMs=2/1/3"),
            ("reason=stop", "reason=shutdown"), ("FLEX_PERF_GEOMETRY", "OTHER"),
        ):
            with self.subTest(field=before), self.assertRaises(ValueError):
                verify(log.replace(before, after), wave=True)

    def test_wave_requires_motion(self):
        still = fixture("still", 9).replace("tipZ=0.0000..1.0000 tipSpanZ=1.0000",
                                            "tipZ=0.0000..0.0000 tipSpanZ=0.0000")
        verify(still)
        with self.assertRaises(ValueError):
            verify(still, wave=True)

    def test_incomplete_or_wrong_cohort(self):
        for log in ("", "BUILD SUCCESSFUL", fixture("empty", 0).replace("tipSpanZ=NA", "tipSpanZ=0"),
                    fixture("wave", 9).rsplit("\n", 1)[0], fixture("wave", 9) + "\nBUILD FAILED"):
            with self.assertRaises(ValueError):
                verify(log)
        with self.assertRaises(ValueError):
            verify(fixture("empty", 0), players=1)


if __name__ == "__main__":
    unittest.main()
