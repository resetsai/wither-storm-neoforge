"""Validate the development client log and matching raw PNGs without external libraries."""
import math
import re
import sys
from pathlib import Path


def check(ok, message):
    if not ok:
        raise SystemExit(message)


log = Path(sys.argv[1]).read_text(encoding="utf-8")
shots = Path(sys.argv[2])
check("All dimensions are saved" in log and "BUILD SUCCESSFUL" in log and "BUILD FAILED" not in log,
      "缺少存档完成及正常退出记录")
check("FLEX_TWIN_VIEW_FAIL" not in log and "FLEX_TWIN_VIEW_INSTALL" in log, "试件安装或运行失败")
check(re.search(r"FLEX_TWIN_VIEW_DRAW .*brake=true", log), "客户端未显示停车状态")
closed = re.search(r"FLEX_TWIN_VIEW_CLOSE tick=(\d+) live=false released=(\d+)", log)
tickets = re.search(r"FLEX_TWIN_VIEW_INSTALL .*tickets=(\d+)", log)
check(closed and tickets and tickets[1] == closed[2], "物理句柄或区块票未清理")

states = []
for m in re.finditer(r"FLEX_TWIN_VIEW_STATE tick=(\d+) mode=(\w+) blocked=(.*?) held=(\d+) "
                     r"maxPivotError=(\S+) left=\(([^)]+)\) right=\(([^)]+)\) raw=(\S+)/(\S+) lamps=(\S+)", log):
    tick, mode, obstacle, held, error, left, right, ly, ry, lamps = m.groups()
    check(float(error) < .1, "枢点误差超限")
    states.append((int(tick), mode, obstacle, int(held), tuple(map(float, left.split(","))),
                   tuple(map(float, right.split(","))), float(ly), float(ry), lamps))

stops = [s for s in states if s[2].startswith("地形")]
check(len(stops) >= 2 and len({s[4:6] for s in stops}) == 1, "挡柱阻挡时两端仍在移动或记录不足")
resume = next((s for s in states if s[0] > stops[-1][0] and s[2]=="null" and s[3]>=30), None)
check(resume and resume[0]-stops[0][0] == resume[3], "撤障后未正常复机")
curl = next((s for s in states if s[0]>resume[0] and s[1]=="curl" and s[4][2]>169 and s[5][2]>169
             and abs(s[6]-31)<.5 and abs(s[7]+31)<.5), None)
check(curl, "没有两端同向的合格姿态")
split = next((s for s in states if s[0]>curl[0] and s[1]=="split" and s[5][2]<151
              and abs(s[6]-31)<.5 and abs(s[7]-30)<.5), None)
check(split and math.dist(curl[4],split[4]) < .1, "单独反转右臂未通过")
dark = next((s for s in states if s[-1]=="false/true/true/true"), None)
check(dark and any(s[0]>dark[0] and s[-1]=="true/true/true/true" for s in states), "左侧红石灯状态不符")

names = re.findall(r"^shot (twin-view-\S+)$", (Path(__file__).resolve().parent / "recipes" / "twin-view.txt").read_text(), re.M)
check(names, "没有预期截图")
for name in names:
    check((shots/(name+".png")).read_bytes().startswith(b"\x89PNG\r\n\x1a\n"), "缺少 PNG "+name)
print(f"FLEX_TWIN_VIEW_OK ticks={closed[1]} held={resume[3]} rightZ={curl[5][2]:.4f}->{split[5][2]:.4f} "
      f"leftShift={math.dist(curl[4],split[4]):.6f} tickets={tickets[1]} png={len(names)}")
