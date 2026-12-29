# M3.3 · 承重断开与修复

[承重分析](../src/flex/java/io/github/resetsai/witherstorm/flex/Connectivity.java) · [服务端测试](../src/flexTests/java/io/github/resetsai/witherstorm/flex/ConnectivityTests.java) · [柔性构建](flex.md)

## 挖掉哪一格会停

沿局部坐标看，机房和[长臂](flex-armature.md)各有一对根锚和一对末锚。锚点都在 Y=0、Z=2 或 3。根锚位于 X=0，机房末锚位于 X=11，长臂末锚位于 X=43。每端保留任意一格，且两端之间仍有一条以面相连的承重路径，整套驱动就可工作。对角接触无效。拆掉一条路径后，屋顶、侧壁或玩家亲自补上的承重梁都能绕过缺口。

机房屋顶只到 X=8。在初始机房的 X=9 截面，依次挖掉 Y=0 的六格地板，只剩一格时仍可驱动，挖掉最后一格后停在已接受的姿态。补回一格石头即可恢复。这项复现仅适用于机房，长臂在地板下方还有承重材料。

## 质量、受力与机器

- 每个非空气、非纯流体格计一个质量单位。箱内物品不另计质量。分段质量只计算归属根分量的格。机房在 X=4、8 开始下一段，长臂在 X=15、30 开始下一段。越过端点的格归最接近的一段。
- 承重材料取自允许的原版普通建筑方块和初始装配所用的实心材料。必须有完整碰撞、无流体、无方块实体，且不发出红石信号。红石灯也排除。箱子、漏斗、红石器件和梯子可以保留各自的交互与碰撞，但不能代替承重梁。
- 先按六面邻接给承重格分组，再由全部承重格同时向附着物扩展。等距离时按固定格序和方向序分配。两个断面间的机器只归属一侧，不会把两组承重格接在一起。孤立设备单独分组，质量仍计入总量。
- `controlled(local)` 只对可驱动时根分量内的承重格返回真。当前三段联动，根到末端断开时撤掉运动约束。恢复连接后从保留的姿态重新驱动。[夹持器](../src/flex/java/io/github/resetsai/witherstorm/flex/Grip.java)检查接触点，断开就释放。分量仍共享同一投影，尚未实现分离部分独自坠落或迁移。
- 分量标签仅在当前快照内标识归属。服务端读档或格子变化时重新计算，同一批格的结果确定。库存仍在原逻辑维度的真实方块实体中，以结构 UUID 和局部格定位。断开与重接都不生成箱子、不转移物品、不修补缺口。

## 验证

使用 JDK 21，在测试世界执行 `./gradlew -Pflex -PsableLab runGameTestServer`。

| 用例 | 断言 |
| --- | --- |
| `structuralPaths` | 44 格长梁的断面分别替换为空气和六种设备。对角接触不传力，实心绕行可恢复。检查两种锚位、缺失根锚、孤立设备和分段质量。 |
| `severAndRepair` | 机房运动中挖断地板。检查缺口的选取和支撑同步消失，末端位移小于十万分之一格。断开期间保存登记表、释放运行时资源、从 NBT 恢复，再补回一格。重接首帧位移小于 0.22 格，随后验证反向运动。两侧箱子中分别有 3、5 颗钻石，每次采样核对箱子和各容器总数。 |

余料修补的连通边界已在工坊长臂夹具上验证，见 [flex-tissue-repair.md](flex-tissue-repair.md#断开与接回)。`severAndRepair` 仍只覆盖驾驶与库存，不代替那条修补证据。原体维断开仍待验证。

GameTest 使用独立测试末地作为逻辑维度，直接改动真实方块，登记表在内存中往返。没有在本用例中重启服务器、重开客户端存档，或验证玩家手持工具的挖掘流程。

## 专用测试记录

Minecraft 1.21.1、NeoForge 21.1.269、Sable 2.0.7、JDK 21。在独立副本中使用已有资源清单运行 `./gradlew --offline -Pflex -PsableLab runGameTestServer -x downloadAssets`。以 `c9a4a4b` 暂接只读分析、保留原驱动作为反例，缺口已失去支撑和命中，随后 `severAndRepair` 报告 `Detached part kept moving`。

接入驱动后，独立副本中 28 项 GameTest 全部通过。新箱子让末段质量从 46 增至 47。只剩一格桥时降至 42。挖断后总质量为 229，根部质量为 214。释放两张票和物理句柄后读回相同结构，重接时质量为 112、76、42。下列日志摘自同一次运行。

```text
FLEX_DISCONNECT id=540beed8-14f7-49c0-8f04-1ddaec519af3 v=17 质量 229，承重格 204，根部质量 214，分量 2，承重断开
FLEX_RELEASE id=540beed8-14f7-49c0-8f04-1ddaec519af3 pose=22 ticketsRemoved=2 handles=0
FLEX_SEVER id=540beed8-14f7-49c0-8f04-1ddaec519af3 质量 229，承重格 204，根部质量 214，分量 2，承重断开 inventory=3+5 drift=0.0 restored=true
FLEX_REWEIGH id=540beed8-14f7-49c0-8f04-1ddaec519af3 origin=5308, 176, 80 pose=28 tickets=2 wait=1 mass=112/76/42
FLEX_REPAIR_OK id=540beed8-14f7-49c0-8f04-1ddaec519af3 mass=235→229→230 inventory=3+5 yaw=-11.999992195021816
```
