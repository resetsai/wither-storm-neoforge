# 架构实验记录 · 连续方块与独立物理代理

[返回架构决策](../../architecture.md) · [日志摘录和数值表](../logs/architecture-results.txt)

游戏测试使用 Java 21、Minecraft 1.21.1、NeoForge 21.1.269 与 Sable 2.0.7。A、B 为两次独立的游戏运行，C、D 为离线几何试算，不能合并推断玩家已经能站在柔性结构上开箱。已有[掏空机舱](hollow-machine.md)和[跨关节专项适配](joint-pattern.md)使用的是实际 Sable SubLevel，以下实验尝试把运动从方块所有权中独立出来。

## A · 专用 GameTest 服务器

[GridProbeTests.java](../../../src/blockTests/java/io/github/resetsai/witherstorm/lab/GridProbeTests.java) 创建三只 4×1×4 的 Sable BoxPhysicsObject。第一只固定在世界锚点，用两个可调约束依次接上后两只。运动位置没有创建对应的可交互方块或复制容器。每个关节目标约 ±15°，相邻代理间的接触被禁用。每段映射连续网格的四列，分界在第 4 与 5 列、第 8 与 9 列之间。

两组机器为独立的实验对照，分别存放在主世界远端和测试末地的同一组数字坐标。正式架构每台机器只保留一份。每组都具有拉杆、四个中继器、红石灯，以及朝相反方向传输的五个漏斗与箱子。两条线路都跨两个运动分界和一道区块边界。实验错时触发各自的开关，投入不同数量的物品以排除串线。

| 检查 | 所附记录中的一次运行结果 |
| --- | --- |
| 关节与位姿 | 末段偏航约 −30.002° 至 +30.002°。轴心最大偏差 0.00204 格，回正误差低于 0.001° |
| 红石 | 第 53 刻主世界亮、末地灭，第 102 刻主世界灭、末地亮，第 146 刻均灭 |
| 物品 | 主世界送达 2/2，测试末地送达 3/3。逐刻核对物品总数及原箱身份 |
| 自定义反向查询 | 从已知投影箱子正上方发射 141 条射线，逐段逆变换后检查真实方块轮廓，均命中预期箱子的顶面 |
| 旧位置与原版对照 | 第 56、126 刻，旧直线位置均未命中新箱位置。主世界原版射线落空，两个远端箱子的原版可用性检查均返回 false |
| 纯物理盒能否承重 | 静止输入的两只猪从对应顶面上方 0.12 格开始，石块组落地，盒体组脚底降至预期顶面下方约 3.94 格。这是生物对照，未测真实玩家 |

这里的自定义射线是针对已知目标计算的服务端样本。测试在定位到拉杆后调用原版拉杆方法作为输入，未通过真实客户端下发放置包，也没有改变菜单距离规则。测试覆盖分段刚性投影，未实现绘制、接缝形变、遮挡裁决、动态地板或玩家网络交互。负向对照也是测试断言的一部分。全部 12 项通过包含“原版没有命中”这一预期。

复现时运行 `./gradlew -PsableLab runGameTestServer`。首次运行需准备依赖和资产。本次在已有本地缓存下执行 `./gradlew --offline -PsableLab runGameTestServer -x downloadAssets`。只用 `run/gametest-blocks` 专用世界。不要将个人存档放进去。

早期调试中，自定义维度未出现在 GameTestServer。这一版本的测试启动流程以空 LevelStem 注册表烘焙 FLAT 预设。因此 A 用测试末地作为第二个 ServerLevel，B 另测自定义维度。另有一次复跑出现物品数异常，清理满容器可能遗留掉落物。最终用例会先确认空场、等两组机器所在区块进入更新状态，并在清理前清空本次测试的容器。原始环境还报告离线公钥访问失败及缺少可选 Create 飞轮，未进行正版登录或 Create 集成试验。

## B · 单人客户端和集成服务器

在实验构建中加入[空白维度定义](../../../src/blockTests/resources/data/witherstorm/dimension/grid_probe.json)，用现有单人试验脚本创建新世界。玩家留在主世界，命令在 `witherstorm:grid_probe` 加载两个区块并搭建跨区块机器。红石灯亮起才查询目标箱，结果为 3 颗钻石。随后切断电源，只有灯熄灭才查询输入漏斗，结果为空。最后释放两个区块的强制加载并正常保存退出。

此项没有在同一实例同时挂接 A 的运动代理。它回答的是“没有玩家进入新维度时，机器能不能更新”。本次使用 `forceload`，正式实现需要有所有者和预算的区块票，不能把整个维度永久加载。

在工程根目录执行下列命令。脚本只用于新建的单人试验世界，命令会修改其中的方块。

```sh
mkdir -p run/grid-probe
cp docs/grid-probe-director.txt run/grid-probe/director.txt
./gradlew -PsableLab -Pshowcase -PgridProbe runClient
```

[脚本源文件](../logs/grid-probe-director.txt)与常规录像脚本分目录。普通 `./gradlew build` 不含这些测试。复核的 0.3.0 JAR 与此前文件的 SHA-256 一致。

## C · 离线几何试算

运行 `python3 tools/check_flex_grid.py`。仅需 Python 标准库。[计算程序](../../../tools/check_flex_grid.py)把 5×5 的截面沿圆弧弯折，两端各接三格刚性材料。每格按一致体对角线剖分成六个四面体，共用顶点。检查内部三角面是否恰好由两侧共享，刚性端主伸长误差是否小于 10⁻¹⁰，记录局部变形梯度的行列式和最大最小奇异值。平面弯曲的竖直轴不变化，另外两个倍率直接由 2×2 矩阵求出。

20% 仅为选取动作范围的实验预算。行列式小于零表示局部翻转。通过这一静态条件无法排除远距离自交、两帧之间的穿透、楼梯或复杂方块形状错误。不能把测试输出当成安全弯角表。

C 中的刚性端部用于给数值算法提供已知答案。玩家放下方块不会自动生成这种端部。

<a name="room"></a>

## D · 全体积房间与双向命中

在仓库根目录运行 `python3 tools/check_flexible_room.py`。参见[计算程序](../../../tools/check_flexible_room.py)和[原始数值](../logs/flexible-room-results.txt)。测试房间为 10×7×7 格，含 290 格外墙、39 格楼板、155 格空气和 6 格示意设备。两层之间预留开口。全房间共 2940 个四面体，格与格之间共用 2562 个三角面。所有格使用同一个顶点表，设备没有专属的刚性范围。

| 总弯角 | 最小行列式 | 全局主伸长范围 | 结论 |
| --- | ---: | --- | --- |
| 0° | 1 | 1 至 1 | 直线基准 |
| ±24° | 0.853143 | 0.85264 至 1.14732 | 两个方向均在本试验预算内 |
| 45° | 0.724365 | 0.72375 至 1.27612 | 超出预算，拒绝 |
| 180° | −0.097928 | 0.09792 至 2.09844 | 局部翻转，拒绝 |

1. 在每个已知四面体内部选一点，投影再反解。通过的三个姿势中，最大误差为 1.27×10⁻¹⁵ 格。这个误差只衡量已知所属四面体的反解，不包括世界空间的候选搜索。
2. 取机器上三个原本等距共线的样点。向正、负方向弯 24° 时，中点离首尾连线中点分别约 0.0872 和 0.0802 格，排除了整台机器仅做刚体运动的可能。
3. 每个通过的姿势内固定一条世界射线。墙上有洞且没装机器时命中远墙。装好后，封墙、开洞、补墙依次命中 `(4,4,0)`、`(4,4,2)`、`(4,4,0)`。从室内向外的射线依次命中内壁、穿过开孔、再次命中内壁。

本项使用静态圆弧和完整立方体。设备只标记材料类别，没有运行红石、菜单或方块实体。未测跨帧碰撞、全局自交、真实客户端选取或玩家支撑。后续 Java 实现需按[路线图 M1.2](../../../ROADMAP.md)复现此场景。

## 一手依据及核查路径

- [Sable 作者说明](https://modrinth.com/mod/sable)及 [2.0.7 NeoForge 发行页](https://modrinth.com/mod/sable/version/vmXpTRHT)。本工程通过[依赖脚本](../../../gradle/sable-lab.gradle)锁定发行文件摘要。仅核查发行包和内嵌 Companion 的公开类型及运行行为。
- 发行包中的 `BoxPhysicsObject` 同时实现 `ArbitraryPhysicsObject` 和 `PhysicsPipelineBody`。本实验调用 `SubLevelPhysicsSystem.addObject/removeObject` 和 `PhysicsPipeline.addConstraint`。这证明独立骨骼代理可行。前者在 Sable 的实现包内，需用一层适配代码隔离版本变化。
- `ServerLevelPlot.addContraption` 与 `KinematicContraption` 暴露额外构件、局部位姿和方块读取接口。`SubLevel.logicalPose`、`ClientSubLevel.renderPose` 仍以 SubLevel 为单位。未找到一组公开接口同时排除原宿主的特定格、按独立姿势重画并接管玩家支撑、拾取和容器交互。此结论限于该发行版的公开接口。
- 在本地 NeoForge 21.1.269 开发依赖生成的 sources JAR 中，`GameTestServer` 第 97–103 行对应测试世界初始化。`ServerGamePacketListenerImpl.handleUseItemOn` 校验触及范围，`handleContainerClick` 重查菜单。`ChestMenu.stillValid` 委托容器，`Container.stillValidBlockEntity` 检查原方块实体和距离。`ServerPlayerGameMode.useItemOn` 构造的 `UseOnContext` 从玩家取世界。这是自定义交互不能只替换 BlockPos 的原因。
- NeoForge 的 `RegisterTicketControllersEvent`、`TicketController.forceChunk` 支持按所有者管理加载和更新，`RegisterPayloadHandlersEvent` 可注册交互与增量同步消息。这些是下一步候选接口，当前试验没有完成正式票据管理或网络协议。
