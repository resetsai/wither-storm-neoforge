# 全体积柔性结构 · 开发和复现

目标版本为 Minecraft Java 1.21.1、NeoForge 21.1.269、JDK 21、Sable NeoForge 2.0.7。使用 `-Pflex` 开启独立开发构建。请使用新建的测试存档。它会增加一个专用维度。不要在同一实例同时安装 0.3.0 和柔性版。

[长臂试玩与生存路线](../archive/reports/flex-arm.md) · [附着与恢复](../archive/reports/flex-growth.md) · [承重与断开](../archive/reports/flex-connectivity.md) · [夹取实物](../archive/reports/flex-grip.md) · [布局](../archive/reports/flex-armature.md) · [性能采样方法](../archive/reports/flex-performance.md) · [机器兼容矩阵](../archive/reports/flex-compatibility.md)

## M1.1 · 真实机器和运动控制

[FlexRig](../../src/flex/java/io/github/resetsai/witherstorm/flex/FlexRig.java) 是主世界中的结构登记表。原型每个存档只装配一座试验舱。专用维度 `witherstorm:workshop` 的 `(12,110,0)` 是局部原点。逻辑 X=3→4 跨过区块边缘，X=7→8 跨过第二个运动分界。四个中继器沿 Z=1 的线路向东，五个漏斗沿 Z=4 向东。方块实体和库存只存在于原区块。红石、漏斗都用原版更新。

- [GridLease](../../src/flex/java/io/github/resetsai/witherstorm/flex/GridLease.java) 用结构 UUID 请求能更新的区块票。短机房两张，长臂四张。服务器启动时先撤销本控制器遗留的票，再按登记表和观察世界的区块状态分配。工作区尚未开始更新时不放置方块、不回复成功交互。
- [SableMotor](../../src/flex/java/io/github/resetsai/witherstorm/flex/SableMotor.java) 为短机房持有三个小型物理代理、一个基座约束和两个可调关节。长臂按曲率和接触在 3、5、9 点之间切换。代理没有方块和库存，不能代替玩家脚下的表面。停机时先移除关节再移除代理，最后归还区块票。
- 建造操作只允许在空区进行一次。新装配的许可不写入存档。读档、恢复和重建物理控制器不会补回被挖掉的方块或发放第二份材料。遇到中断或冲突时停止装配。运动休眠时交互失效。释放票据与底层区块实际卸载之间可能有延迟。

[三轴平移](../archive/reports/flex-travel.md) · [绕轴扭转](../archive/reports/flex-twist.md) · [多人性能](../archive/reports/flex-performance.md) · [行波与物理控制](../archive/reports/flex-drive.md) · [发光材料](../archive/reports/flex-glow.md) · [采掘反馈](../archive/reports/flex-mining.md) · [可选动力核心](../archive/reports/flex-core.md) · [矿车](../archive/reports/flex-cart.md) · [普通熔炉](../archive/reports/flex-furnace.md) · [专用服](../archive/reports/flex-server.md) · [整档备份](../archive/reports/flex-backup.md)

## 验证环境

```sh
./gradlew -Pflex build
./gradlew -Pflex -PsableLab runGameTestServer
mkdir -p run/flex-showcase
cp docs/flex-proof.txt run/flex-showcase/director.txt
./gradlew -Pflex -PsableLab -Pshowcase runClient
```

[专用 GameTest](../../src/flexTests/java/io/github/resetsai/witherstorm/flex/FlexTests.java) 用独立测试末地代替被测试启动器忽略的自定义维度，在内存中按 NBT 往返恢复登记表。[集成服脚本](../archive/logs/flex-proof.txt) 在真实的空白工作区中运行同一套[断言](../../src/flexTests/java/io/github/resetsai/witherstorm/flex/FlexProbe.java)。两条路径有独立的运行目录。测试注册的 `/flexverify` 仅在本地 Showcase 实验世界中工作。

重开集成服要使用第一遍日志里 `[showcase] creating Showcase-…` 的 UUID。将 [flex-reopen.txt](../archive/logs/flex-reopen.txt) 复制为相同的 `director.txt`，用 `-PshowcaseReopen=这里替换为UUID` 作为 Gradle 参数重跑。若重开时出现实验性世界提示，脚本用游戏内的备份并加载按钮保留归档。开发脚本会执行命令，只在隔离目录使用。退出后检查日志里的 `FLEX_RELEASE`，重开时检查 `FLEX_REOPEN_OK` 和原来的 UUID。第二次运行不应出现 `FLEX_INSTALL`。

两组脚本均在服务端操作拉杆，未通过玩家输入发起。三颗钻石只由实验注入一次。普通构建不会自动赠送物品。

## M1.1 实测

[日志摘录](../archive/logs/flex-lifecycle-results.txt)含三次运行。13 项专用服测试通过。集成服首次装配等了 54 刻，之后在第 6、27、55、76 个有效采样刻切换拉杆。第 14、39、63、88 刻记录到灯亮、灭、亮、灭。两轮的亮灯延迟均为 8 刻，熄灯延迟均为 12 刻。第二轮末段累计偏航约 −24.14° 至 +24.14°。三颗钻石经漏斗到达同一只箱子。休眠归还两张票，检查三个代理及三个约束均已移除。

另起游戏进程读取同一个存档。版本从上次停机时的 292 继续，姿势恢复至约 −24°。原结构 UUID、逻辑坐标和箱子里的三颗钻石一致。离线运行跳过了下载资产任务，登录服务不可用，未安装 Create，以上实验没有验证正版登录或第三方机器。

## M1.2 · 全体积变形

[Lattice](../../src/flex/java/io/github/resetsai/witherstorm/flex/Lattice.java) 从实测的控制点四元数分段球面插值，积分得到中心线。在每个整数截面定义一对横向基向量。截面内的顶点可以直接从这三个量算出，避免每个方块存八份顶点。每格按从 000 到 111 的六条递增路径剖分为六个四面体。截面是平面，故对同一段 X 来说，Y 和 Z 的相对先后不影响梯度，六种排列只产生四个不同的矩阵。共用边上的整数点只有一个定义。

每个矩阵都检查正向、主伸长预算和整体可逆性。将同一个基座方向作为参考，要求全体积变形梯度转换到该参考系后对称部分正定。任意两点间的线段都在凸的逻辑区域内，沿线分段积分，该方向的投影严格递增，因此同一时刻两个不同点不能重合。这是保守的充分条件，会拒绝部分其实没有自交的大幅卷曲。它不判断跨帧运动和与地形或玩家的碰撞。

[Facet](../../src/flex/java/io/github/resetsai/witherstorm/flex/Facet.java) 沿整格面和四面体分界切开局部多边形。[ProjectedGrid](../../src/flex/java/io/github/resetsai/witherstorm/flex/ProjectedGrid.java) 从候选格的变形三角面挑选最近命中，用重心坐标还原原始面上的落点。选取与碰撞分别使用方块的原版形状。格缓存只有公开的方块状态。这个小型原型每刻扫描固定的 1056 个地址，变化时重建缓存。扩大规模之前要改为分区增量。

[15 项 GameTest 的相关记录](../archive/logs/flex-lattice-results.txt)覆盖单向和反向弯曲的双层机房。±24° 的示意机器弦中偏差与离线程序相符。已知格内最大反解误差低于 2×10⁻¹⁵ 格。45° 超限和 180° 翻转均回退。组合俯仰、偏航、伸长和远坐标下，薄片切出 60 个三角面，重心误差低于 7×10⁻⁹ 格。实机三段运动另查了 201 次当前箱子位置和 70 次旧位置，均符合预期。此处射线起点由测试直接给出，尚不代表玩家与服务端达成一致。

## M1.3 · 绘制与同步

在空旷的主世界飞到预定位置外侧，保证模拟距离覆盖整个区域。例如在创造模式飞到 `99 107 178`，等待区块加载，依次执行下列命令。装配和每次运动后先用 `/flex status` 确认状态。需要管理员权限。测试世界的种子为 1，其他世界要另选空地。

```mcfunction
/flex build 80 99 160
/flex status
/flex bend -32
/flex bend 29
/flex pitch 5
/flex shift 2
/flex sleep
/flex wake
```

[Observers](../../src/flex/java/io/github/resetsai/witherstorm/flex/Observers.java) 在半径 128 格内发送首帧，此后发送控制点姿态、基点、伸长、版本和变更格。每 100 个姿态版本刷新全量。客户端丢失基线时停绘并等下一次全量。关联中的夹取物只同步身份和位置，姿态包不携带库存或方块实体 NBT。专用服内的编码测试把 201 帧写入缓冲再读回，含 22 次差分，载荷共 31,205 字节，未计协议头、网络压缩和定期刷新。

[FlexRenderer](../../src/flex/java/io/github/resetsai/witherstorm/flex/FlexRenderer.java) 对真实方块的烘焙模型按四面体分界切面，复用同一局部顶点并插值 UV。箱体用客户端模型单独烘焙。渲染、选取分别保留模型表面与原版轮廓形状。两者使用相同局部原点、格索引和姿态。帧间绘制用相邻版本插值。模型更新或材料改变时清缓存。不附加装饰，也没有单独的外壳。体积随动来自 Sable 物理采样。此阶段未实现通用方块实体渲染器、透明排序、动态箱盖与主世界光照传播。

### 实机截图

将 [flex-view.txt](../archive/logs/flex-view.txt) 放到 `run/flex-showcase/director.txt`，运行 `JAVA_TOOL_OPTIONS=-Dwitherstorm.viewProbe=true ./gradlew -Pflex -PsableLab -Pshowcase runClient`。首次运行时用 `renderDistance:6` 可看到下方海面。仅限专用实验世界。脚本用命令替换电源、拆墙和补墙，此处没有使用玩家挖掘。引擎输出 PNG，仓库保存 JPEG 副本。

| 外部俯视 | 内部通电 |
| --- | --- |
| ![俯视](../media/flex/top.jpg) | ![内部](../media/flex/active.jpg) |

| 原有墙体 | 拆除四格 | 补回 |
| --- | --- | --- |
| ![墙](../media/flex/sealed.jpg) | ![透过破口看到箱子](../media/flex/opened.jpg) | ![复原](../media/flex/resealed.jpg) |

[视图采样](../archive/logs/flex-view-results.txt)记录同一只箱子局部东面的世界坐标、开口与姿态版本。测试射线从舱内固定局部点打向箱子。每份抽查都检查 X=3→4 地板接缝被邻格剔除。该抽查不验证玩家的触及距离。

## M2.1 · 准星、挖掘、放置

[FlexInput](../../src/flex/java/io/github/resetsai/witherstorm/flex/FlexInput.java) 对每个按键在最新完整姿态上做一次拾取。浅蓝轮廓沿同一格的原版轮廓边切段并随渲染姿势移动。优先比较观察世界内的地形和可选实体。击中投影会拦截原版点击，按住挖掘时锁定最初的格和材料，挖穿后必须松开再点。普通的原版交互仍然用于没有投影的地方。

[Interactions](../../src/flex/java/io/github/resetsai/witherstorm/flex/Interactions.java) 从服务端玩家眼位按当前射程重新选最近面。请求只带结构 UUID、姿态号、材料版本、递增序号、意图、手、局部格与面。姿态最多容忍落后 8 个版本，区内只要发生材料变更就会保守拒绝旧请求。必须重新命中同一格同一面。服务端检查两端的世界边界、区块更新、建造权限、模式、工具和冷却。活跃按键每服务器刻最多累计一次进度。丢失连续输入、换工具、换目标均会重置。

[BlockEdits](../../src/flex/java/io/github/resetsai/witherstorm/flex/BlockEdits.java) 借助实际逻辑层的放置上下文、方块快照和 NeoForge 放置/破坏事件操作原区块。放置朝向经局部基变换。普通方块只接受原版单格物品，并显式允许试验舱材料、梯子、拉杆、中继器、红石线、单箱和漏斗等。另有[橡木门、合并双箱与普通及黏性活塞的专用适配](../archive/reports/flex-build.md)。拒绝特殊组件和无法验证的物品。放置有碰撞的方块会保守检查整个格的包围盒。挖掘时走原方块采集、工具磨损和掉落回调，将本次新产生的邻近物品与经验转移到命中点外侧。没有直接给玩家补物品。每个改动有包含两个空间位置的可取消 [VolumeActionEvent](../../src/flex/java/io/github/resetsai/witherstorm/flex/VolumeActionEvent.java)。尚未验证第三方领地模组，也没有支持任意模组的物品使用逻辑。

使用 [flex-interact.txt](../archive/logs/flex-interact.txt) 重跑。与 M1.3 一样拷到 director.txt，执行 `./gradlew -Pflex -Pshowcase runClient`。首次测试在两个维度的同一视线位置分别放了金块和墙，生存玩家站在独立石台上操作。关掉交互时外墙还在而钻石镐已磨损。接入后[同轮服务端记录](../archive/logs/flex-interact-results.txt)显示墙砖库存 2→3→2，拉杆 2→1→2，金块完整。弯曲后再次挖掘，同一方向击中了局部 X=7 的另一格。此轮站在地形上，移动支撑另测。

| 准星命中 | 拆除后看见金块 | 拉杆通电 | 补墙 |
| --- | --- | --- | --- |
| ![命中](../media/interact/beforewall.jpg) | ![挖开](../media/interact/brokenwall.jpg) | ![拉杆](../media/interact/leverpowered.jpg) | ![补墙](../media/interact/wallback.jpg) |

[弯曲后](../media/interact/bentwall.jpg) · [再次开孔](../media/interact/benthole.jpg)

## M2.2 · 同一只箱子

[FlexMenus](../../src/flex/java/io/github/resetsai/witherstorm/flex/FlexMenus.java) 为本次操作创建原版单箱、双箱、普通熔炉或漏斗的菜单，槽位直接绑定原方块实体。仅此菜单的 `stillValid` 会验证真实实例、当前租约、打开者、权限、可见性、锁和投影表面距离。没有覆盖全局原版菜单。远离、断线、离开观察维度、箱盖受阻、替换同格方块实体或释放租约都会使旧菜单失效。睡眠再唤醒不能复活旧菜单。

[单机脚本](../archive/logs/flex-menu.txt)让三颗钻石通过漏斗进入箱子。生存客户端在石台上打开箱子，弯曲 −10° 后用原版快捷转移，远离后菜单关闭。回到近处、休眠和唤醒后再打开，背包始终只有三颗。见[这一轮的服务端记录](../archive/logs/flex-menu-results.txt)。

| 打开 | 弯曲后 | 提取 | 离开 |
| --- | --- | --- | --- |
| ![开启](../media/menu/chestopen.jpg) | ![弯曲](../media/menu/chestmoved.jpg) | ![取走](../media/menu/chesttake.jpg) | ![失效](../media/menu/chestaway.jpg) |

[瞄准箱子](../media/menu/chestaim.jpg) · [唤醒后再次打开](../media/menu/chestwake.jpg)

[InteractionTests](../../src/flexTests/java/io/github/resetsai/witherstorm/flex/InteractionTests.java)独立测试了两位服务端模拟玩家打开同一方块实体，在弯曲时先后提交同一槽位的快捷转移，存回、远离、跨维度、断线、用相同资料重连、替换同格箱子及休眠。物品总量始终为三。另有地形遮挡、超距、错误面、错误材料版、未来姿态、无权建造、过旧姿态、重复序号、旧位置和空洞共十种拒绝，另有一次有效对照。原版槽位点击经过服务器收包处理。模拟玩家没有实际网络连接，操作包先编码、解码再送入同一处理函数。见[专用测试日志](../archive/logs/flex-access-results.txt)。

## M2.3 · 行走、攀爬、随动

[FlexBodies](../../src/flex/java/io/github/resetsai/witherstorm/flex/FlexBodies.java) 只在柔性构建中接入移动。沿用玩家的直立包围盒以及原版先 Y 后两个水平轴的碰撞顺序。每条轴扫动时，先剔除不相关的格，再把真实碰撞面三角形裁到玩家在另外两轴的矩形内，计算能走的最近距离。不能使用选取形状代替碰撞面。可跨越的台阶允许试探抬脚、横移和落地，同时复查主世界天花板。倾斜梯子逐步向外让出很小距离再贴回梯面。

[SurfaceMotion](../../src/flex/java/io/github/resetsai/witherstorm/flex/SurfaceMotion.java) 用脚底范围最高点决定落脚高度，用脚底中心附近的局部材料点作水平随动。脚底中心悬空时使用仍有支撑的边缘。玩家起跳、飞行、失去接触、失去材料或姿态不连续时不延续附着。只有本地玩家消费一次姿态差，服务器检查正常移动包。服务器保留四份最近姿态，材料改变时清掉旧几何。没有关闭原版的飞行和地形碰撞检查，只有真实接触才提供额外的支撑和攀爬判断。

### 实机复现

下面均在专用测试存档中使用 `./gradlew -Pflex -Pshowcase runClient`。输入由 Showcase 客户端按键和鼠标映射驱动。通过脚本设置初始位置、清空预装梯子、配置物品和控制姿态。两个脚本来自两次独立运行。日志同一行的 `ct`、`st` 分别为客户端与服务器游戏时间，异步采样可能相差数刻。

1. [搭梯路线](../archive/logs/flex-ladder.txt)先删除原有两列梯子，给生存玩家六个梯子。玩家从 X=90.5 走到 X≈82.73，朝竖壁逐格右键，服务端记录六次成功扣料。持续向前，双端都检测到攀爬。抵达 X≈80.75、Y≈106 的顶面。[日志](../archive/logs/flex-ladder-results.txt)中途没有传送。
2. [随动与开洞路线](../archive/logs/flex-ride.txt)让玩家站在延伸端。依次侧移 2 格、向一侧弯曲 24°、抬升 5°、起跳、反向弯曲并收回。最后回到初始平台，实测水平偏差约 0.000012 格。重新放到指定测试格，挖掉脚下的砖，落到金块顶面 Y=97。[日志](../archive/logs/flex-ride-results.txt)含挖掘、掉落和最终坐标。

| 从外端出发 | 清空预装梯子 | 第三格 | 第六格 | 登顶回望 |
| --- | --- | --- | --- | --- |
| ![出发](../media/support/ladderstart.jpg) | ![墙](../media/support/ladderwall.jpg) | ![三格](../media/support/rung3.jpg) | ![完成](../media/support/rung6.jpg) | ![屋顶](../media/support/ladderdown.jpg) |

| 初始 | 一侧弯曲 | 反向弯曲 | 复位 | 穿过破口后仰望 |
| --- | --- | --- | --- | --- |
| ![出发](../media/support/ridestart.jpg) | ![向右](../media/support/rideright.jpg) | ![向左](../media/support/rideleft.jpg) | ![复位](../media/support/rideend.jpg) | ![下方](../media/support/footunder.jpg) |

初始对照从 Y≈100 掉到地形 Y=69。加入碰撞后首轮碰到微倾梯面的格边，卡在 Y≈100.2。单纯取脚下最高角作水平锚点也使回程横向漂移约 0.45 格。以上复现采用修正后的实现。数值只代表该场景。普通物品的支撑和跟随见[甲板随动](../archive/reports/flex-deck.md)，原版更新后散落在工坊里的普通物品见[回收条件](../archive/reports/flex-loose-drops.md)。经验球目前只有静态碰撞。

## M2.4 · 连续避障

每个相邻姿态之间，客户端线性插值共享顶点。服务端检查同一轨迹。设一个四面体在两个时刻的梯度为 A 和 B。中间梯度为 `(1−t)A+tB`。端点最大主伸长已受控，矩阵范数的凸性给出中间上界。下界检查额外要求 `(AᵀB+BᵀA)/2−0.8²I` 正定，加上两个已检查的端点，这三项按 `(1−t)², 2t(1−t), t²` 非负加权，足以保证全程的主伸长下界。两个端点还要在同一参考系下对称部分正定。因此全程共面边界仍相接，整个凸逻辑体积都保持一一对应。这会保守拒绝部分可行动作。

[SweepGuard](../../src/flex/java/io/github/resetsai/witherstorm/flex/SweepGuard.java) 先验地形、边界和区块，再验玩家。对平移包围盒使用相对运动。三角面上任意点的位移是三个顶点位移的凸组合，在各轴上均有界。用该界扩张障碍盒并裁剪三角面，不能证明分离时递归二分，达到深度上限仍不确定就拒绝。乘员要同时满足身体相对接触和沿平台位移方向的主世界净空。阻挡时只更新实际材料，保留上一次可用姿态并在存档中记录。解除后每步最多移动 0.22 格，继续逐步检测。

[实机脚本](../archive/logs/flex-guard.txt)在预定路线放黑曜石，又由悬停的创造玩家占位，分别阻止了侧移。两次移开后均可恢复，最后改用生存玩家站在平台上平移、弯曲、俯仰和复位。[实测记录](../archive/logs/flex-guard-results.txt)中有两个独立的 `FLEX_BLOCKED` 和 `FLEX_CLEAR`。开发者可从 `/flex status` 看到当前阻挡原因。普通生物、车辆、其他模组动态碰撞体和高延迟联机没有覆盖。旁观模式不参与支撑或避障。

| 地形挡住 | 拆除后 | 玩家占位 | 离开后 |
| --- | --- | --- | --- |
| ![障碍](../media/guard/guardterrain.jpg) | ![继续](../media/guard/guardclear.jpg) | ![站在墙前](../media/guard/guardperson.jpg) | ![让路](../media/guard/guardfree.jpg) |

### 两个实际客户端

单独执行 [flex-pair.txt](../archive/logs/flex-pair.txt)。本次运行包含两个 NeoForge JVM。访客通过仅绑定 127.0.0.1 的集成服端口 39144 进入，不广播房间。脚本专用回环入口、访客按键和世界指令不打进普通 JAR。使用单独的项目缓存，避免两个 Gradle 任务互相清除仍在加载的类文件。两个终端均在仓库根目录执行。两个客户端分别使用自己的游戏目录。

```sh
# 终端 A
mkdir -p run/flex-showcase run/flex-guest
cp docs/flex-pair.txt run/flex-showcase/director.txt
./gradlew -Pflex -Pshowcase runClient

# 终端 B
./gradlew --project-cache-dir .gradle/guest -Pflex -Pshowcase -PshowcaseGuest runClient
```

[双端日志](../archive/logs/flex-pair-results.txt)中，访客与主机同时站在真实投影上并打开同一箱子。−9° 弯曲后访客转移三颗钻石，主机可见槽位清空。访客重新连接仍有三颗。替换原箱子后两人的菜单都立刻失效。访客远离或去末地时仅关闭其自己的菜单，返回后可以再开。显式休眠会撤销支撑，应先下船，实验预先在下方三格铺了接应平台。第二次完整运行两端均正常退出。实验环境无法访问 Mojang 验证服务，使用游戏自带的本地开发联机路径，未验证互联网专用服。

| 时刻 | 主机 | 访客 |
| --- | --- | --- |
| 同时打开 | ![主机打开](../media/pair/pairboth.jpg) | ![访客打开](../media/pair/shot_both.jpg) |
| 弯曲之后 | ![主机弯曲后](../media/pair/pairbent.jpg) | ![访客弯曲后](../media/pair/shot_bent.jpg) |
| 访客取走 | ![主机箱空](../media/pair/pairafter.jpg) | ![访客背包三颗](../media/pair/shot_after.jpg) |

[重连](../media/pair/shot_rejoin.jpg) · [替换后菜单关闭](../media/pair/pairclosed.jpg) · [访客转入末地](../media/pair/shot_other.jpg)

第一次完整联机在维度切换时出现 29 次位置纠正，原先用可跳变的世界时间判断姿态过期，并把迟到的增量包当作失去基线。改为客户端自身更新计数，收到合法增量后可以沿用同一世界的精确材料基线。在第二次完整脚本里 `FLEX_CORRECT` 为 0 次。这一结果不能推广到任意延迟。

## M2 综合验收

使用 1.21.1、NeoForge 21.1.269、Sable 2.0.7。启动前只把[生存路线](../archive/logs/flex-route.txt)拷到 `run/flex-showcase/director.txt`，用 `./gradlew -Pflex -Pshowcase runClient` 新建专用世界。完全退出后改用[重开脚本](../archive/logs/flex-route-reopen.txt)，再执行同一命令，加 `-PshowcaseReopen=<名称中 Showcase- 后的 UUID>`。开发工具只允许重开这个命名空间中的测试世界。保留用户存档的独立备份。

[服务端分阶段审计](../archive/logs/flex-route-results.txt)和[新进程记录](../archive/logs/flex-route-reopen-results.txt)共用结构 `afac2cf1-64ce-489a-bf3e-49db9f9a0b12`。机房预装后在入口放一道墙，玩家传到甲板起点、切换生存。随后启动 `/flex sway 9` 周期摆动，往第一只漏斗放三颗钻石。测试脚本对准移动中的局部点，使用游戏按键、容器点击和前进操作。行走过程中没有传送。表中物品按钻石数量计，墙面只数本次挖补的两格。

| 观测 | 姿态版本 | 墙 | 输送线含箱子 | 玩家钻石 | 玩家砖 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 进入输送线，箱子仍为空 | 304 | 2 | 3 | 0 | 2 |
| 挖完入口 | 493 | 0 | 3 | 0 | 4 |
| 进入机房 | 555 | 0 | 3 | 0 | 4 |
| 箱子已打开 | 623 | 0 | 3 | 0 | 4 |
| 转移结束 | 654 | 0 | 0 | 3 | 4 |
| 回到外侧并补好墙 | 819 | 2 | 0 | 3 | 2 |
| 新进程，三次复测 | 962、1019、1076 | 2 | 0 | 3 | 2 |

| 开口前 | 破口 | 机房内 |
| --- | --- | --- |
| ![墙](../media/route/routewall.jpg) | ![开口](../media/route/routehole.jpg) | ![跨入](../media/route/routeinside.jpg) |
| [瞄准箱子](../media/route/routebox.jpg) | ![箱内三颗](../media/route/routeloot.jpg) | ![移入背包](../media/route/routetook.jpg) |
| ![返回](../media/route/routereturn.jpg) | ![补墙](../media/route/routerepair.jpg) | ![重开](../media/route/routeload.jpg) |

**重进世界时的支撑**　初版重开在工作区就绪前下落，Y 从约 100 降到 70。修正后，服务端把脚底的结构 UUID、局部格、材料、接触点和站位偏移写入玩家持久数据。重进时仅对仍符合条件的玩家短暂暂停位移。客户端一次保护 100 刻，服务器在等待加载时每 20 刻续期，总上限 400 刻。先下发基线，再确认脚下材料、真实支撑、周围净空和世界边界，通过后用服务端位置同步恢复站位。没有无敌或全局悬浮。目标被挖掉、玩家离开原位置、结构变化或超时会放弃恢复。主动休眠前应先下到安全地点。

[冷重登失败与回归记录](../archive/logs/flex-landing-results.txt)中，旧版在第 101 刻放开移动，工坊仍未就绪。日志的 wait=74 只计算工坊等待，不包含主世界锚点加载。修正后的 GameTest 在第 146 刻恢复 50° 臂上的创造模式站位，修正距离约 0.026 格。位置变化超过 0.5 格、未能确定支撑或达到 400 刻时会放弃恢复并提示，仍有下落风险。本轮为服务端测试。

较早的集成服复测退出时姿态版本 849，重开时从 849 继续，没有第二次装配。等待 47 刻后落点 Y=100。加载时服务器两次拒绝了向下 0.0784 格的请求。之后三次采样均在 Y≈99.996，站地标记为真，摆动仍然生效。此结果只覆盖完整退出和单人重开。首次重现低帧率输入时，服务端会因间隔超过 3 刻重置挖掘。修正后容忍至多 8 刻间隔，每个有效服务端刻仍最多累计一次，空缺的刻没有进度。
