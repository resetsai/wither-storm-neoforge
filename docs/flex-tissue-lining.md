# M6.3 / M6.3a · 有来源的伤口修复飞行、玻璃衬里与同化箱对照

本项补齐 [Issue #3](https://github.com/resetsai/wither-storm-neoforge/issues/3) 的服务端修复飞行通道、GameTest 回归与 1280×720 实机画面，严格遵守[玻璃衬里决策](decisions/0003-wound-lining.md)与[同化和取回决策](decisions/0004-assimilation.md)。

## 改动摘要

- **`/flex repair <from> <to>`**（`FlexEvents` + `StormIntake.Mode.REPAIR` + `GrowthLedger.beginRepairFlight`）：
  - 与普通增生（`absorb` / `coat` / `intake` / `swallow`）完全分离。普通增生继续跳过 `reserved`；修复飞行只认已登记组织、确有缺损、未被 `permanent` 显式预留、当前为空气、未被玻璃遮挡、且有完好连根承重六邻面的 `WoundFront.Reason.READY` 地址。
  - 修复仅接受 `BeamExcavation.natural` 天然实心材料（容器在启动前直接拒绝）。
  - 复用 `TissueRepair.safeStroke` 校验活塞行程与跨格部件，复用 `GrowthLedger` 的 `PREPARED -> HELD -> INSTALLING -> DONE` 持久台账与磁盘回读。
  - 可选 NBT 标记 `ToRepair` 仅在待决修复转移中写入，旧档字节不变。读档拒绝 `ToStock + ToRepair`、非法阶段或非天然材料载荷。
  - 飞行途中目标被衬上玻璃时，`SweepGuard` 或 `repairCandidate` 立即暂停，材料安全留在 `HELD`，拒绝强行落格与跨玻璃 `recover()`，支持拆玻璃后 `recover()` 或 `refund()` 原位退还。
  - `Stage.INSTALLING` 恢复时对修复转移检查 `!permanent.contains(target)`（允许玩家曾采掘的缺损恢复），对普通增生维持 `!reserved.contains(target)`。
  - 已修复格在再次受损后（回到 `wounds`）可被真实来料再次修补，`unclaimed()` 在 `toRepair` 模式下依据 `!tissue.damaged(target)` 判重。

## 1280×720 实机截图

环境：Linux 无头 + Xvfb `1280x720x24`、Mesa `llvmpipe`（`LP_NUM_THREADS=2`、`renderDistance:4`、`graphicsMode:1`、`renderClouds:"false"`、`enableVsync:false`），JDK 21，NeoForge `21.1.269`，Sable `2.0.7`。完整运行见 [tissue-lining-showcase.txt](../tools/recipes/tissue-lining-showcase.txt)，全程 `29–30 FPS`。

| 同化箱（右）与普通玩家箱（左）正面 | 斜角对照 |
| --- | --- |
| ![同化箱正面对照](media/tissue/tissue-assim-contrast.jpg) | ![同化箱斜角对照](media/tissue/tissue-assim-angle.jpg) |

- 含 3 颗钻石的真实 `minecraft:chest` 从 `(99, 122, 152)` 经 39 刻飞入 `(19, 1, 0)`，落地后完整显示为 `witherstorm:storm_block`（不露木纹、锁扣和箱盖）。紧邻的普通玩家箱 `(20, 1, 0)` 保持原样。

| 玻璃衬里修复前（左为半包覆洞、右为玻璃密封洞） | 花岗岩翻滚起飞，带紫色粒子跳过密封洞 |
| --- | --- |
| ![玻璃衬里修复前](media/tissue/tissue-lining-before.jpg) | ![花岗岩翻滚起飞跳过密封洞](media/tissue/tissue-lining-flight.jpg) |

| 抵近洞口同化爆发（逆传送门粒子闪光） | 弯曲 18° 后（半包覆洞已成风暴方块、密封洞仍为玻璃） |
| --- | --- |
| ![抵近洞口同化闪光](media/tissue/tissue-lining-assim.jpg) | ![弯曲后修复效果](media/tissue/tissue-lining-bent.jpg) |

| 回直后拆一格玻璃并由方解石完成破口修复 |
| --- |
| ![拆玻璃后破口修复](media/tissue/tissue-lining-breach.jpg) |

- 飞行预览 `IntakeDisplay` 保持纯表现、零物理与存档副作用。天然材料在安全 `BODY=0.38`、`±18°` 翻滚范围内（严格内接于 `SweepGuard` 的 `HALF=0.24` 碰撞盒）保留原貌起飞并拖出紫色 `PORTAL` 尾迹，抵近 `4.5` 格内转为 `witherstorm:storm_block` 并触发 `REVERSE_PORTAL` 闪光与落地碎屑；容器全程不泄露木纹或箱盖。
- 花岗岩源 `(108, 119, 150)` 位于密封洞 `(28, 1, 1)` 正前方，距离更近仍跳过玻璃，经 48 刻修补半包覆洞 `(26, 1, 1)`。随后弯曲至 18° 并回直，拆去 `(28, 1, 1)` 的一格玻璃后方解石经 47 刻完成破口修补。红石灯 `(26, 2, 0)`、玻璃衬里 `(25, 1, 1)`、显式预留 `(29, 1, 1)` 及两口箱子均未受波及。

## GameTest 与自动校验

新增 `TissueLiningFlightTests`（夹具 `480`、`481`、`482`）：

- `halfLinedAndSealedWhileBending`：半包覆/全密封双洞、拒绝容器源、普通增生拒绝玩家洞、跳过更近密封洞修复半包覆洞、弯曲至 `15.02°` 后冷重载、拆一格玻璃完成破口修复、再战损再修复、玻璃/红石灯/显式预留未受损。
- `repairRespectsMidFlightGlassAndRefund`：四面玻璃返回 `GLASS_FACE` 并拒收、飞行途中衬玻璃立即暂停保持 `HELD`、2 项负控 NBT 校验、`recover()` 拒绝跨玻璃、`refund()` 原位退还花岗岩。
- `assimilatedAndPlayerChestsSideBySide`：同化箱显示 `storm_block`、普通箱保持 `chest`、真实 `Aim.pick` 命中、`BreakEvent` 取消零损失、普通拆取只掉 1 个 `witherstorm:storm_block` 且销毁内容物、普通箱及其中绿宝石完好。

全量 358 项 GameTest 通过，[精简实测日志](flex-tissue-lining-results.txt)已接入 CI。复核命令：

```sh
python3 -B tools/check_tissue_lining.py --negatives docs/flex-tissue-lining-results.txt
python3 -B -m unittest tools/test_check_tissue_lining.py
```

## 边界说明

- 本轮实测在 `FlexRig` 长臂夹具上完成（软件光栅 `llvmpipe`），不代表 RTX 4070 Laptop 帧率，也尚未替代 3,000 格全尺寸本体上的全身修复与联机断电验证。
- `StormIntake` 的直线飞行路径仍遵循严格的 `SweepGuard` 防穿模规则：向 1×1 凹槽投放材料时，源点须位于凹槽口部垂直净空内（实测斜率超限或飞行中大幅旋转导致擦碰时会安全暂停并保留 `HELD`）。
- 跨区块与实体文件的掉电原子提交、多主体共享物料与真人专用服并发仍待后续里程碑验收。
