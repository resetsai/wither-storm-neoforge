# M5.1 · 整座结构上的原版多方块识别

[NativePatternTests](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/NativePatternTests.java) 验证一个具体问题。灵魂沙和三个凋灵骷髅头颅跨过运动分段时，原版完整结构规则能否在同一逻辑格网上找到它们？

## 范围

使用专用 GameTestServer 的[夹具](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/RigFixture.java) 59。逻辑方块存放在测试末地，运动控制和投影位于主世界。正式版工作区维度未参与本次试验。

测试直接写入真实方块，通过反射读取 Minecraft 1.21.1 的 `WitherSkullBlock.getOrCreateWitherFull()`，调用返回的 `BlockPattern.find`。这条规则会核对完整结构。测试不使用发射器的底座预判，也没有自写识别模板或调用旧的双 Plot 接缝兼容层。若未来版本改动这个私有入口，测试会明确失败。

本次只做识别。没有调用头颅物品放置、`setPlacedBy` 或 `checkSpawn`，也没有生成生物。不能据此判断玩家能否亲手放置头颅、难度等条件能否允许触发、实际消耗或实体投影。逻辑区的方块和主世界的投影是不同的查询对象。

## 对照

- 两组中央头颅位于局部 (4, 3, 3) 和 (8, 3, 3)。左侧分别跨过 X=3→4、7→8，其中第一处还跨过原版区块边缘。每次匹配都检查中轴、头颅所属维度和原位方块实体，验证三个头颅的投影射线命中原格。
- 两组先同时完整，然后依次去掉左侧头颅、将中央头颅换成普通骷髅头颅、去掉左侧灵魂沙、用石块占据左下方空位。每次只破坏一组，另一组应继续匹配。修复两组后再开始下一项。
- 第 6–18 个有效采样刻保持静止，随后把结构登记表写入内存 NBT，释放控制与区块票，再按原 UUID 和逻辑原点恢复。第 20 刻请求弯曲 24°，第 26–38 刻在持续弯曲中重复同一流程。未重启服务器。
- 静止轮偏航变化应小于 0.1°。运动轮要求逐刻偏航增加，累计增加超过 4°。每轮结束时用投影后三个格心连线的转角测量两处局部形变，静止轮均应小于 0.1°，运动轮均应大于 0.1°，排除仅整体旋转的情况。

## 实测

| 控制状态 | 偏航变化 | X=4、8 的局部转角 | 完整匹配 | 缺陷拒绝 | 主世界同位置匹配 |
| --- | --- | --- | --- | --- | --- |
| 静止 | 0° | 0°、0° | 18/18 | 8/8 | 0/26 |
| 弯曲中 | 9.506° | 1.133°、1.133° | 18/18 | 8/8 | 0/26 |

原版在两轮中都能直接识别跨段组合。每次还在主世界检查中央头颅投影位置，原生方块查询均为空，完整规则也未在那里找到结构。投影能够被本项目的选取算法命中，不会自动变成主世界原生多方块结构。未测试真实客户端的头颅渲染。

在[机制测试](flex-compatibility.md)的独立副本中加入 [BuildMechanismTests](flex-build.md) 和本页用例，使用 JDK 21、NeoForge 21.1.269、Sable 2.0.7 和两核配置，执行 `./gradlew --offline -Pflex -PsableLab runGameTestServer -x downloadAssets --max-workers=2`。

```text
NATIVE_PATTERN moving=false grid=minecraft:the_end yawDelta=0.0 turn4=0.0 turn8=0.0 matched=18 rejected=8 overworldMatches=0
NATIVE_PATTERN moving=true grid=minecraft:the_end yawDelta=9.50557550856743 turn4=1.1333333168463116 turn8=1.1333333790064428 matched=18 rejected=8 overworldMatches=0
All 10 required tests passed :)
```
