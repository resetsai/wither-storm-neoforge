# M5.1 · 玩家放置与拆除机构

柔性开发版使用一套逻辑方块和一套弯曲投影。以下交互在[服务端编辑适配](../../../src/flex/java/io/github/resetsai/witherstorm/flex/BlockEdits.java)中实现。[机制矩阵](flex-compatibility.md)单独记录开箱、原版更新、碰撞和已知限制。

## 玩家可执行的操作

| 材料 | 方法 | 限制 |
| --- | --- | --- |
| 普通活塞、黏性活塞 | 像原版一样对着承托面放置。根据局部视向决定朝向，再用红石供电 | 头部和黏性活塞的拉取位置必须位于准许范围。移动载荷从普通原版实心方块开始 |
| 橡木门 | 对着地面放一扇门，空手操作上半或下半。从任一半拆除只掉一件门 | 两格必须空闲，不能覆盖箱子、设备或施工者。先拆门再拆它的支撑，不允许用拆除支撑绕过门的权限 |
| 普通箱子 | 在同一排放两个朝向一致的箱子。任一半均可打开六排菜单 | 合并目标必须为原位、同朝向、允许修改的普通单箱。原箱的方块实体和库存保持原样。拆掉一半时仅该半及其内部物品掉落 |

## 放置、权限与同步

[局部放置上下文](../../../src/flex/java/io/github/resetsai/witherstorm/flex/LocalPlacement.java)将玩家视线转入命中格的局部坐标系。服务端先检查姿态、材料版本、射程、遮挡和操作序号，再调用原版放置状态推导。含自定义数据组件的物品，包括携带方块实体数据的箱子，均不接受。

[放置处理](../../../src/flex/java/io/github/resetsai/witherstorm/flex/MechanismPlacement.java)在写入前核对两格权限。门在同一批快照中写入两个半门，双箱在新格放箱并原位修改已有单箱的连接状态。两种操作均投递 NeoForge 多格放置事件。拒绝时撤回临时修改，接受后才通知邻居、扣减一件物品并标记禁生长。拆除时检查另一半的权限与位置。掉落来自原版破坏流程，已存在的周边掉落不参与这次转移。

[行程限制](../../../src/flex/java/io/github/resetsai/witherstorm/flex/PistonLimits.java)通过 `PistonEvent.Pre` 在 `witherstorm:workshop` 维度内生效。因装置建好后仍可继续加材料，每次伸出前都用原版解析器核对待推动和待破坏的格子。超出结构边界、涉及破坏或未经支持的移动载荷时取消。黏性回拉在原版移除活塞头前检查前方第二格。遇到无法移动的箱子等障碍时沿用原版不可推动行为。此处未开放黏液块及蜂蜜块分支、任意模组方块或容器迁移。

## 可重复验证

[BuildMechanismTests](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/BuildMechanismTests.java)在测试末地里使用两座独立机房。玩家是服务端生存模式模拟玩家。测试定位视线、提供材料和工具，随后经 `Aim.pick` 和 `Interactions.handle` 发送放置或持续挖掘意图。没有直接调用放置成功函数。供电用的红石块、反例障碍物和待核对的库存由夹具预设。

- `boundedPistons` 在 X=2、6 放两个朝东的活塞，再亲手放两块石头。通电后分别从 X=3 推至 4、从 X=7 推至 8，前者也跨逻辑区块。断电后普通活塞留下石头，黏性活塞拉回石头。另在末端测试把三块石头向 X=15 推出允许体积、直接顶掉红石线及在 X=14 朝外放置。测试末地的事件监听器把原版 `Pre` 转交给同一行程判定方法。实际工作区的事件入口由 NeoForge 自动注册。
- `buildAndHarvest` 从两个箱子物品开始。原箱单箱内存有三颗钻石。放置第二只前依次拒绝邻格权限、多格放置事件和携带方块实体数据的物品，并核对物品与原箱实例。成功后打开 54 槽菜单，右箱内另放两个金锭。分别尝试在门上半已有石头、另一半无权或多格事件被取消时放门。从上、下半各挖掉一扇门，再拆双箱右半。拒绝拆除时检查工具未多扣耐久。最终左半恢复为原位单箱，三颗钻石仍在，右半只掉一只箱子和两个金锭。

初始对照保留老版编辑器，两项分别报告 `Placement failed BlockPos{x=2, y=1, z=3}` 和 `Failed double chest placement`。改动后使用 Minecraft 1.21.1、NeoForge 21.1.269、Sable 2.0.7、JDK 21，在[机制矩阵](flex-compatibility.md)的独立副本中加入本页测试，运行 `./gradlew --offline -Pflex -PsableLab runGameTestServer -x downloadAssets --max-workers=2`。

本次没有连接真实游戏客户端，未覆盖玩家被活塞推挤、红石快速脉冲、与第三方保护模组联动或存档重启时处于半行程等场景。机器兼容性与移动瞬间的碰撞以相应的独立用例为准。

```text
BUILD_PISTON yaw=22.001267287296734 lanes=3->4,7->8 orientation=east sticky=pulled normal=left boundary=denied fragile=denied
FLEX_BREAK v=63 local=7, 2, 3 material=Block{minecraft:oak_door}[facing=south,half=upper,hinge=left,open=false,powered=false] drops=1 damage=1
FLEX_BREAK v=97 local=7, 1, 3 material=Block{minecraft:oak_door}[facing=south,half=lower,hinge=left,open=false,powered=false] drops=1 damage=1
FLEX_BREAK v=147 local=4, 1, 3 material=Block{minecraft:chest}[facing=north,type=right,waterlogged=false] drops=3 damage=2
BUILD_PAIR yaw=22.001259876693826 doors=2 drops=2 chest=54->27 diamonds=3 goldDrops=2 nbt=denied veto=4 multi=2
All 9 required tests passed :)
```
