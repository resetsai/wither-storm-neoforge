# 在主世界移动整座结构

管理员在主世界创建机房或长臂，等 `/flex status` 显示运行后，逐条输入。使用独立测试世界，选择已经加载、没有地形遮挡的空域。

```mcfunction
/flex arm ~-8 ~12 ~
/flex sway 8
/flex travel 16 3 4
/flex status
/flex halt
```

* `/flex travel dx dy dz` 使用主世界 X、Y、Z 三个方向的相对整数格数。单次直线距离须大于零且不超过 32 格，新命令覆盖尚未完成的路程。完成后可继续发下一条。原有 `/flex shift` 仍在基座附近独立作最多 3 格的 Z 向偏置。
* `/flex halt` 只取消未走完的平移，已施加的物理运动仍需稳定。用 `/flex wave 0` 可另外停下行波并收直。整个控制器的休眠仍用 `/flex sleep`。主动休眠会让投影消失，周围有玩家时要先准备安全落点。
* `/flex status` 的基座与剩余距离计量电机设定值。原点沿路线每服务端刻最多推进 0.085 格，负载、姿态插值和防夹可降低速度。命令不为主世界申请强加载，不自动拆除地形，不操作背包。
* 旧存档的整数锚点直接作为静止起点。新档保留兼容锚点、带小数的当前基座和目的地。仅在活动范围内推进，重新进入或重开后沿剩余路线继续。新构建加入了退料阶段等存档字段。跨版本操作先做[完整备份](flex-backup.md)，不要拿旧构建直接写新档。
## 为什么机器不变址

[TravelPlan](../../../src/flex/java/io/github/resetsai/witherstorm/flex/TravelPlan.java) 给出下一个基座设定值。[SableMotor](../../../src/flex/java/io/github/resetsai/witherstorm/flex/SableMotor.java) 移动根部世界约束，读取全部控制段的实际旋转和根端位置。[FlexRig](../../../src/flex/java/io/github/resetsai/witherstorm/flex/FlexRig.java) 为整条臂构造连续候选姿态，沿途检查世界边界、区块、地形、几何预算和玩家身体。每步都需通过检查才更新表面及路线进度。世界观察范围跟随移动的基座，工坊票据、物品和方块实体保持原地址。单次行程只检查本刻要经过的区域，可在途中等待障碍移走。

在五段弯曲的测试里，控制目标比实际基座略靠前。表面被挡住时，这个旧目标可能已经在墙内，直接从旧目标反向走一步仍会卡住。现在受阻改向时先按最后通过检查的根部位置消除这小段超前，下一次实际位移仍要做完整扫掠。此过程不会强行挪开障碍或玩家。

## 复验

[测试代码](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/TravelTests.java) · [主树 GameTest](../logs/flex-travel-tests.txt)

1. `travelBounds` 对照旧锚点、非整数进度、越界与非有限目标、未跟上设定值的物理基座和反向移动。
2. `movingWorkshop` 同时下达 55° 弯曲和 `(16,3,4)` 位移。第 96 刻保存、释放、重读。第 327 刻达到目的地，之后反向接近一块黑曜石。实际受阻 91 次，再向外移开并中止。实测最大臂尖单刻位移约 0.158 格。整条路径检查格网安全、同一个箱子对象和原来的五颗钻石。
## 生存客户端

[首轮脚本](../logs/flex-travel.txt) · [控制记录](../logs/flex-travel-results.txt) · [附着位置](../../media/travel/coatproof.jpg) · [臂尖抬升](../../media/travel/travellift.jpg) · [接触障碍](../../media/travel/travelblock.jpg) · [反向离开](../../media/travel/travelreverse.jpg) · [移动中的箱子](../../media/travel/trbox2.jpg) · [取回圆石](../../media/travel/trbox4.jpg)

首轮在三段直臂上进行，后半段转为五段。该轮在五段受阻改向修正前运行，修正后的五段对照记录见上方 GameTest。脚本只在可丢弃的 Showcase 测试世界使用，会给测试角色发放、清空物品并设置地形。脚本中途 `halt` 的停点受负载影响。复验请按实际基座调整随后的 `feet` 和 `origin` 参数，不能假设一定是 97.19。

- 吸附一格花岗岩，真实材料 989 → 990，工坊内坐标 `(31,111,0)`，主世界来源变为空气。首次为写入检查点全量保存主世界时观察到约 11 秒停顿。[后续定向保存](flex-growth-save.md)单独验收。
- 站到臂尖，在 `sway 8` 中平移 `(16,3,4)`。稳定后脚底高 121.998，上浮六格到 127.998，回落到 121.998。上升阶段数次短暂停等乘员同步，整个进程未记录服务端位置纠正。该场景没有在上升途中跳起。
- 从主世界 `(96,121,164)` 朝黑曜石推进。受阻期间两次观察到同一位置，反向移开后中止。走道上的玩家打开局部 `(8,1,4)`，存入七块圆石，保持菜单开启并移动 `(-9,2,3)`。两次测到的姿态为 −3.48° 和 6.32°。取回后背包有七块，工坊箱内为空。
- [停服前](../../media/travel/travelmidclose.jpg)长臂弯到 70°，执行 `/flex travel 11 2 -4`，版本 3016 仍余 8.90 格，3033 关闭。[重开脚本](../logs/flex-travel-open.txt) · [新进程](../logs/flex-travel-open-results.txt) · [恢复中](../../media/travel/travelreopened.jpg) · [到达](../../media/travel/travelend.jpg)。从相同 UUID 和版本 3033 恢复，最终基座为 `(99.19,125,163)`，偏航 70°，四张票，原侧面附着、材料总量 990 和玩家背包七块圆石保留。超出 32 格的指令被拒绝。
