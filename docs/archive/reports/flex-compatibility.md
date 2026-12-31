# M5.1 · 机器兼容性矩阵

**范围**　Minecraft 1.21.1、NeoForge 21.1.269、Sable 2.0.7、JDK 21，柔性开发版。机房中的机器在原始整数坐标更新。下表区分三项能力。即使逻辑运行正常，移动部件的碰撞可能缺失，玩家也可能无法放置或操作它。

[本次 GameTest](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/MechanismTests.java) · [机房与交互](../../guides/flex.md) · [承重](flex-connectivity.md)

| 机制和场景 | 逻辑区的实际行为 | 弯曲投影验证 | 玩家操作与边界 |
| --- | --- | --- | --- |
| 拉杆、四个中继器与灯 | [静止和弯曲两轮](../logs/flex-lifecycle-results.txt)的亮灯延迟均为 8 刻，熄灯延迟均为 12 刻 | 方块状态随材料版本同步。主世界照明传播未验证 | 已有[玩家放置拉杆记录](../logs/flex-interact-results.txt)。开关、中继器和比较器有专用交互，未覆盖全部时序电路 |
| [石质压力板和灯](flex-plate.md) | 脚心在触发区内时供电 15，沿用原版复查和释放，双人交接与卸载已测 | 25° 生存步行和同一存档重开，板贴合原地板 | 支持完整地板上的石质板与玩家。窄接触判定，陡坡、物品和其他生物未覆盖 |
| 五个漏斗与单箱 | [三颗钻石](../logs/flex-lifecycle-results.txt)只送达一次，恢复后数量不变 | [双人操作](../logs/flex-pair-results.txt)绑定同一只箱子。[按有效菜单人数开合箱盖](flex-lid.md) | 已有[单人快捷转移实测](../logs/flex-menu-results.txt)。本次另测活塞遮盖后旧菜单失效、拒绝重开、移除遮盖后可开 |
| 两台黏性活塞分别推石头越过两处分界 | `pistonsAndLid` 伸出后石头在 X=4、8，收回后回到 X=3、7 | 伸缩终点和运动中间态碰撞均已比对。原版移动占位无可选轮廓 | [普通和黏性活塞可由玩家放置](flex-build.md)。未适配推挤主世界玩家、方块实体迁移 |
| [石质压力板、铁门与橡木门](flex-gate.md) | 门洞中有人时延后危险切换，离开后按当前电平复查 | 生存右键放铁门、踩板、弯至 16° 后通过，双端两半门一致 | 铁门只由电源驱动。橡木门可空手。两者各收回一件，暂只保护玩家 |
| 两扇双格橡木门 | `doorPair` 在 X=3、7 供电，X=4、8 的门上、下半同步开关 | 检查门板朝向、板面命中和门内空隙，覆盖 24 个半门样本 | 空手可点下半开门、上半关门。铁门、缺半截和另一侧无权时拒绝。允许从背包放置橡木门 |
| 两对双箱与盖上净空 | `pairedContainers` 从任一半读取 54 槽及 2+3 个铜锭，遮住右半后两侧均不可取，恢复后总量不变 | 两半分别可命中，碰撞点存在。用原版 `BlockPattern` 校验双箱和上方两格净空 | 两侧均可开 54 槽菜单，双人共享原半箱库存。遮盖、锁、换箱和权限失效会阻断访问。允许放置相邻普通箱子并合并 |
| 普通铁轨、探测铁轨和灯 | `detectorCart` 箱子矿车通过探测点使灯点亮，离开后复位 | X=3、4、7、8 的薄轨可选中，轨道格底部向上 0.05 格的采样点没有额外实心碰撞 | [三种平地轨道支持生存放置和拆除](flex-rails.md)。[可放普通矿车或运输矿车](flex-cart.md) |
| 载货箱子矿车 | 每轮用同一台车按原版物理经过两处分界，每刻核对唯一实体和 7 个铁锭 | 逻辑区内有车，主世界按同一 UUID 沿贴轨点[绘制](flex-cart.md)，不生成第二辆车 | 已验证无人车转弯、双人共用真实车厢、攻击回收和掉落守恒。未接入骑乘、主世界车体碰撞与推车 |
| 普通熔炉 | [漏斗进料和供燃料，按原版时钟烧制](flex-furnace.md)，经历存档恢复 | 点燃后仍绑定原方块实体和原版菜单，进度与燃料同步 | 生存放置、成品槽取出、拆炉回收和经验结算已覆盖。未开放高炉、烟熏炉 |
| [机械动力 Create 6.0.10](flex-create-lab.md) | 四区块轴系正转、换向、断轴及修复，三格物品仓库拆分重组和跨端能力访问通过。工作区区块卸载重载后仍有 17 颗钻石 | 3、5、9 个控制段，末端偏航约 88°。另测[客户端 37 根转轴及换向箱](flex-shafts.md)，约 50° | 隔离集成服生存玩家拨杆，两次重进测试分别使用原世界。尚未开放玩家施工、机器控制面、GUI、装配运动、过载或配方 |
| 其他第三方机器与专用网络 | 未验证 | 未测方块实体动态渲染、动画与交互面 | 需逐个测试控制器重识别、能力缓存失效、跨区块同步、距离与权限和重载后数量 |

## 双箱与门的交互

最初的对照发现，原版能从双箱两侧读到完整的 54 槽，也能用红石开门，但同一位模拟玩家从投影使用双箱和空手开门均被拒绝。保留当时两行日志供比对。

```text
MECH_PAIR static+turn yaw=13.686927992327806 lanes=3->4,7->8 combined=54 items=2+3 clearance=match/blocked/match menu=refused single=ok
MECH_DOOR static+turn yaw=13.687826844923995 closed/open/closed halvesChecked=24 manual=refused
```

[菜单绑定](../../../src/flex/java/io/github/resetsai/witherstorm/flex/FlexMenus.java)使用原版 `ChestBlock.getContainer` 给出的 `CompoundContainer`。只有两个半箱朝向一致、互相配对，且确实包含原位的两只方块实体，才会开放六排菜单。从左或右点击时，槽位顺序相同。权限、锁、盖上遮挡、可视性与距离都会在两侧分别检查。点击使用实际射程，保持菜单使用射程加一格且至多八格。两半可彼此遮挡。更换任一方块实体、原租约结束、断线或换成同 UUID 的新连接，旧菜单均不能继续取物。

[相邻格校验](../../../src/flex/java/io/github/resetsai/witherstorm/flex/PairedAccess.java)还用于门。原版允许手开的门要求所用手为空，两个半门同材质、同朝向、铰链、供电和开关状态一致，且都允许交互。对命中半门调用一次原版使用逻辑，由邻居更新另一半。铁门、缺半截和另一侧禁止使用时拒绝。静止和运动两轮都先点击下半打开、上半关闭，再单独测红石。这里验证已装配结构。另见[从背包直接放门与合并普通箱子的对照](flex-build.md)。

[双人和失效测试](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/MechanismAccessTests.java)在逻辑 X=3、4 放一对朝北的箱子。两个服务端模拟玩家从不同侧打开同一组库存，经服务器槽位包处理函数连续快捷转移同一槽，只有第一人取到物品。另测权限撤销、遮盖、锁、仅另一半超距、两侧分别原位替换、重连、休眠和错误配对。换箱前先取走相应半箱中的材料，测试不会凭空补货。三颗钻石和五个金锭在玩家与箱子间守恒，最后存回，两位玩家均可见。

## 试验方法

[夹具](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/RigFixture.java)编号 50–53，使用专用 GameTestServer 的测试末地作为逻辑维度。X=3→4 同时跨越逻辑区块边缘，X=7→8 跨越另一处分段。四组测试用真实三段 Sable 控制姿态。机器由测试直接写入逻辑区，原版邻居更新、方块事件、探测器和矿车按服务器刻推进。服务端模拟玩家检查射程、遮挡、命中、菜单和交互，未连接客户端。这些结果不等于在主世界看到动画。

静止一轮后，用相同装置重复转弯一轮。活塞、门和双箱在第 6、12、18 个有效采样刻及第 26、32、38 刻检查。每轮首末偏航差静止时需小于 0.1°，运动时需大于 4°。每轮各放入一辆载货矿车，从局部 X=2.5 出发，初速度为每刻 0.28 格，此后不传送或追加强制速度。每轮沿 X 递增并检查轨道对齐，越过 X=9.7 后清理该轮的车和测试载荷，检查探测器与灯复位。每次采样都检查控制器未受阻、投影材料与真实格状态一致。

每轮交界处把登记表保存到内存 NBT，释放区块票和物理句柄，重新读取同一个结构 UUID 与逻辑原点。随后从现有方块状态恢复，矿车在第一轮结束后已清理。这个步骤未重启服务器，也未检验正在行驶的矿车或正在伸缩的活塞跨存档恢复。

每次采样都用 [FramePacket](../../../src/flex/java/io/github/resetsai/witherstorm/flex/FramePacket.java) 编码、解码和应用一次基线或增量。从这份副本和收到的姿态重建 `ProjectedGrid`，再检查命中和 `SurfaceMotion` 碰撞。手动交互请求使用副本命中，服务端沿 [Interactions](../../../src/flex/java/io/github/resetsai/witherstorm/flex/Interactions.java) 路径重复计算。没有发送真实网络流量，亦未执行客户端绘制。

## 实机与模板

[生存搭建双箱、门与活塞](flex-glow.md) · [完整原版多方块模板识别](flex-pattern.md)。游戏截图来自集成服，隔离夹具的模板和轨道对照在独立 GameTest 中运行。

## 运动中活塞的反例与修复

每次遇到真实 `PistonMovingBlockEntity`，用 `Shapes.joinIsNotEmpty(..., BooleanOp.NOT_SAME)` 比较同一方块的逻辑区碰撞与同步副本碰撞。计数单位为“一个格的一次采样”。[修复前](../logs/flex-mechanisms-results.txt)有 **32 次差异，共 32 次采样**。当时[CellGrid](../../../src/flex/java/io/github/resetsai/witherstorm/flex/CellGrid.java) 只持有方块状态，缺少活塞方块实体中保存的被推方块及伸缩进度。

现在 [PistonSample](../../../src/flex/java/io/github/resetsai/witherstorm/flex/PistonSample.java) 只发送局部位置、被推动的状态、方向、伸缩标志、源端标志和进度。网络端使用无世界、不更新的临时活塞读取器查询原版形状。没有任意方块实体数据或库存。即使各格的方块状态 ID 没有变化，进度改变也会推进版本。渲染和碰撞使用同一份材料快照，跨到相邻格的伸出部分由原始格持有。原版移动占位块的选取形状为空，空轮廓保留。

[修复后测试](../logs/flex-mechanisms-fixed.txt)要求中间态至少出现一次且碰撞差异为零。两组黏性活塞共测 32 个样本，差异为 0。另以合成快照覆盖六个移动方向的越格外形、水平伸出面的支撑、仅进度变化和清除。仍未包含整个活塞扫掠区中对玩家的主动挤推或方块实体动态迁移。

## 复现与证据

在独立副本中保留 `src/main`、`src/flex`、各测试资源、`JointPatternBridge.java` 和实验配置所需的 Mixin。加入 `RigFixture.java`、`PlayerFixture.java`、`MechanismTests.java`、`MechanismAccessTests.java` 与 `InteractionTests.java` 作为柔性测试源。使用已有资源清单和依赖缓存，运行 `./gradlew --offline -Pflex -PsableLab runGameTestServer -x downloadAssets`。四项机制测试、编号 54 的双人测试和两项既有交互回归在同一次运行中完成。双箱模板只做净空匹配，不执行召唤流程。

```text
MECH_CART launch=1 samples=28 x=2.5->9.73678029445 yawDelta=0.0 crossings=2 signal=on cargo=7 displayEntity=false
MECH_PAIR static+turn yaw=13.68698559351039 lanes=3->4,7->8 combined=54 items=2+3 clearance=match/blocked/match menu=54 single=ok
MECH_GAP transient piston collisions differ on 32/32 cell samples
MECH_PISTON static+turn yaw=13.681699993429966 lanes=3->4,7->8 lid=open/blocked/open endpoints=ok movingSamples=32 collisionMismatches=32
MECH_ACCESS slots=54 users=2 sameSlot=once veto=USE/OPEN/KEEP_OPEN range=partner covered=denied lock=denied replaced=both sameUUID=denied lease=expired items=3+5 doorVeto=both iron=denied malformed=denied
MECH_CART launch=2 samples=28 x=2.5->9.73678029445 yawDelta=22.400265209257586 crossings=2 signal=on cargo=7 displayEntity=false
MECH_DOOR static+turn yaw=13.687826844923995 closed/open/closed halvesChecked=24 manual=lower+upper
MECH_CART_RESET launches=2 off=true
All 7 required tests passed :)
```
