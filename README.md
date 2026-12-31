# 凋零风暴 · 3,000 格的纯方块本体

Minecraft Java 1.21.1 · NeoForge 21.1.269 · Sable 2.0.7 · Java 21

[快速试玩](#快速试玩) · [指定管理玩家](#指定管理玩家) · [攻击与目标](docs/guides/storm-abilities.md) · [长期路线图](ROADMAP.md) · [文档索引](docs/INDEX.md) · [架构](docs/architecture.md) · [贡献指南](CONTRIBUTING.md) · [开发交接](AGENTS.md)

**从主世界走上一条正在摆动的触手，沿臂根进入躯干，在自己挖出的房间里开箱、铺红石、装机器。** 这是项目的长期目标。风暴以完全体出场，三颗头各自追踪目标，触手会合围和拆建筑，受损部位要靠吸来的真实方块修补。项目专注[创造模式的本体行为](docs/guides/creative-body.md)。

| [1∶1 原稿与游戏内量尺](docs/archive/reports/flex-storm-scale.md) | [中头向主世界试射](docs/archive/reports/flex-discharge.md) |
| --- | --- |
| ![原稿正面，量尺标出 3000 格总高](docs/media/motion/scale-one.png) | ![巨颌张开后，弹头带着尾焰飞向左侧试验墙](docs/media/storm-discharge.jpg) |

**主线 `main` · 柔性构建 `0.4.0-alpha.1`（`-Pflex`）**　整模能显示和运动，局部已经可以真实交互。全身任意通行、建造和自主作战仍在开发。以下记录对应本分支的源码，早期同版本号的 JAR 可能缺少新指令。

## 现在能做什么

| 在游戏中 | 已验证的范围 | 还缺什么 |
| --- | --- | --- |
| 看整座风暴 | [三头与十三臂](docs/archive/reports/flex-storm-score.md)共享动作时钟。能看到[根部发力](docs/archive/reports/flex-root-motion.md)、[待机巡视](docs/archive/reports/flex-attention.md)、[张颌](docs/archive/reports/flex-jaw-pose.md)和[眼部牵引光](docs/rendering/flex-storm-light.md) | 受阻、失手、避让和局部失能需要与每次实际命中一起验证 |
| 巡视与开火 | [按射界选头](docs/archive/reports/flex-patrol-engage.md#观察区内的自动选头)，候选头[轮流观察](docs/archive/reports/flex-patrol.md)，动静、威胁和[刚挣脱光束](docs/archive/reports/flex-draft-escape.md)都会影响选择。飞行中换绑会复核[配对保护](docs/archive/reports/flex-bond.md)。三头共用一种[方形弹体与原版口部材质](docs/archive/reports/flex-shot-face.md) | 无损巡视限 1∶1 的指定观察区，单次最长 2,400 刻。[近场牵引](docs/archive/reports/flex-patrol-pull.md)和[联合巡视](docs/archive/reports/flex-patrol-engage.md)各自授权，限 400 刻。联合巡视能在[蓄势时提前瞄准](docs/archive/reports/flex-patrol-engage.md#发射前的一次转头)，发射后直飞。三头协攻待接入 |
| 攻击地形 | 在 1∶1 原稿上单独授权[单格拆取](docs/archive/reports/flex-storm-grip.md)或[连片取料](docs/archive/reports/flex-lift.md)。3×3 单层原木全部拆下，双层石墙保留。[两轮靶场对照](docs/archive/reports/flex-shot-flight.md)中一发拆除木屋 243–252 格，首轮石壁最深 8 格 | 地形试射遇实体会停下。口部动作和整栋房屋的破坏量分场验证，多层建筑受力和多臂合围待接入 |
| 飞入牵引光 | [中心与外圈](docs/archive/reports/flex-draft.md)已在实机测试创造飞行、猪、铁锭和落沙。[三眼](docs/archive/reports/flex-eye.md)各自判断损伤，眼缘缺损削弱局部，眼芯贯穿可使该束停牵，修复后能复明 | 需要指定试验区。持续自主扫掠、三束协同和任意受损形状仍在开发 |
| 让巨颌咬住实物 | [相向夹咬](docs/archive/reports/flex-bite.md)按上下牙原格和实际止点结算。三头均能咬断木柱底格。中头遇石柱会重咬，遇黑曜石会松口 | 只接收明确授权的竖直试柱。摇头撕扯、整栋楼和运动目标尚未接入 |
| 从主世界走进缺口 | [下颌爆坑](docs/archive/reports/flex-storm-scars.md)重开后仍在。玩家不切维度就能走进去，指令补回牙齿后少走 3 格。[运动牙面](docs/archive/reports/flex-storm-ride.md)已测试随动和主动跳离，也实测了[从第二臂上层走到洞底](docs/archive/reports/flex-storm-armwalk.md) | TNT 在原稿维度引爆。只在主世界投影旁点燃 [TNT](docs/archive/reports/flex-explosion-test.md) 不会直接炸开身体。另一次按键实录中，合帧后发生了位置纠正和失足 |
| 踩上活动触手 | [第 2 臂中段](docs/archive/reports/flex-storm-nearby.md)在 1∶1 下接住玩家和 5 件石料。站在静止臂上挖、补脚下一格会随之下降、回升。一次[跨过两处边界](docs/archive/reports/flex-storm-handoff.md)后，松键仍随同一原格上升约 41 格 | [按需取原格](docs/archive/reports/flex-chunk-cost.md)实测两次单列冷生成分别等了 33 和 265 刻。未核实前不允许降落。[另一次复跑](docs/archive/reports/flex-storm-ground.md)中，玩家坐标更新滞后，越过 24 格申请范围后失去支撑。长时间静站与跨臂根待验 |
| 放置与存取 | 从主世界右键放置[真实木桶与单箱](docs/archive/reports/flex-native-cell.md)。木桶卸载原格列后取回 17 个圆石，单箱关闭客户端再进同档后也取回 17 个 | 仅在第 2 臂已核实的局部开放。随处施工、双箱、多人同时操作和独立服重启待验 |
| 梯道、机房与运货 | [44 格工程臂](docs/guides/flex.md)已跑通红石、漏斗和[双人同箱](docs/archive/logs/flex-pair-results.txt)。[机械动力实验](docs/archive/reports/flex-create-lab.md)另验跨弯传动和 60 槽仓库两端存取 17 颗钻石 | 这些是小型回归场景。3,000 格原稿上从触手通往躯干的路线还没打通 |
| 生物使用方块 | [原稿维度里的村民](docs/archive/reports/flex-mobile-authority.md)能按原版 AI 认领工作站、收割、补种并保存库存 | 主世界访客即使踩稳，仍可能只读到空气。通用寻路、耕作和跨表面交易尚未打通 |
| 截住飞行方块 | [服务端试验](docs/archive/reports/flex-stage-hand.md)验证创造玩家空手拦截、带走、放回。整模试过天然材料，工程臂另验箱内物品和损伤值保留 | 真实双端瞄准、多人争抢和整模自动修补还需联调 |
| 环绕方块环（v3） | [环流视觉 v3](docs/archive/reports/ring-visual-v3-phase-d-report.md)已实现 5 层阶梯开普勒实体方块环、三段式地形同化、战局专属品红、[敲落取代抓取](docs/decisions/0012-ring-knockdown-replaces-grab.md)与 `8192` 单元满载守恒，并在 1∶1 `EXACT` 与 1∶32 活体风暴上通过 377/377 GameTest 与四光影实拍 | RTX 4070 MakeUp 9.6b 黄昏实机光影终审与全身战损自愈贯通待合入后继续 |
| 本体动作与质感（M6.4a） | [本体视觉与动作演进计划（V1a–V4）](docs/rendering/storm-motion-visual-plan.md)已完成中颌平滑、腹部触手解冻与 5/6 避让校准、牵引光束生命周期、暗黑黑曜石与洋红眼双路径统一及客户端灰烬微尘（`#53`/`#54`/`#55`/`#56`/`#58`/`#61`），并通过云端 `EXACT` 6 机位 17 帧实拍与全量 GameTests | 本地 RTX 4070 四路光影帧率终审与 `exactVerify=true` 21/21 实机回读待 GPU 可用后补测 |

## 快速试玩

用 JDK 21 在本分支构建。省略 `-Pflex` 会得到旧版双段试验台。

```sh
./gradlew -Pflex build
```

把 `build/flex/libs/witherstorm-0.4.0-alpha.1.jar` 和单独下载的 [Sable NeoForge 2.0.7](https://modrinth.com/mod/sable/version/vmXpTRHT) 放入同一测试实例的 `mods` 目录，服务端和客户端匹配同一构建。不要与 0.3.0 混装。Windows 可用 `.\gradlew.bat`。

即使文件名都写着 `0.4.0-alpha.1`，也请按提交号核对。眼部失能、环流与咬合使用新增或更新的消息。不要混用新旧端。换构建前先[备份完整测试世界](docs/archive/reports/flex-backup.md)。

新建允许命令的测试世界，在主世界用权限等级至少 2 的创造玩家操作。选择开阔空域，保持原点所在区块已加载。先用 **1∶32** 看约 94 格高的整模。第一条在当前 X、Z 定位。飞到原点正南约 65 格、眼睛高度接近 Y=150，向北看。逐条执行，留时间看动作。

```mcfunction
/flex storm show ~ 165 ~ 32
/flex storm demo
/flex storm idle
/flex storm status
```

要看 **1∶1**，回到希望设置原点的位置。末尾数字是缩尺分母，`1` 表示原大。切到绑定姿态可核对高度，再切回待机。推荐机位、头号和动作见[整模操作指南](docs/archive/reports/flex-stage.md)。原版主世界的建造高度不变。

```mcfunction
/flex storm show ~ 1650 ~ 1
/flex storm bind
/flex storm measure
/stormruler
/flex storm idle
```

**停止前留意委托。** `/flex storm stop` 会停止当前整模并清空它的管理委托和名单配置。只想结束巡视可以用 `/flex storm patrol stop`。看动作无需开通地形破坏。

在[低空靶场](docs/archive/reports/flex-discharge.md)可以用 `rehearse` 对靶排练，`hunt` 按名单选一次活体目标，或用 [`patrol start`](docs/archive/reports/flex-patrol.md) 持续无损巡视。上面的高空观赏机位不适合直接炮击地面。

在近处试牵引，请先查看[试场布置与权限](docs/archive/reports/flex-patrol-pull.md)。`patrol pull` 由可用的眼睛按名单找目标，周围的生物和物品即使未被选中，也可能被卷走。`patrol stop` 可提前停止。普通 `pull` 保持无受力排练。

**只在获准做破坏试验的独立靶场使用以下指令。** `fire` 会炸掉靶格及周围的普通材料。`patrol mark` 只授权一次[活体命中](docs/archive/reports/flex-patrol.md#单次实测与排练分开)。后者要求观察半径 8～24 格，首碰原目标才请求 2 点测试伤害，遇到其他实体或墙面即停，不爆破地形。`patrol engage` 允许同一颗头在近处牵引或按上面的单体规则试射一次，详见[何时改用口射](docs/archive/reports/flex-patrol-engage.md)。改变名单不会自动开启任一项。

## 指定管理玩家

当前主世界同时只有一座活动整模。创造管理员可以在没有活动风暴时用下列命令直接生成并委托给在线玩家。将 `Alex` 换成实际玩家名。已有风暴可以直接用 `/stormconfig manager Alex` 转交，无需重建。

```mcfunction
/flex storm spawn ~ 1650 ~ Alex 1
```

**受托玩家无需 OP。** 例如要查询当前配置、额外允许牛参与索敌，再撤销这一例外，可以在主世界执行以下命令。

```mcfunction
/stormconfig status
/stormconfig type allow minecraft:cow
/stormconfig type remove minecraft:cow
```

- 默认仅主动选择怪物（`MobCategory.MONSTER`）。创造玩家、旁观者、受托人及其宠物始终排除。宠物按 `OwnableEntity` 公开的主人 UUID 识别。
- **风暴不能锁定或伤害自己和当前配对玩家。** 配对玩家就是这座风暴的受托人。显式允许也不能覆盖保护。按[保护规则](docs/decisions/0011-storm-protection.md)，发力和命中时还要防止误伤、牵走或炸掉脚下承托。换绑后按新关系复核。正常行走、建造、挖掘及其他来源的伤害不变。各攻击路径在 M6.1b 分项验收。
- `/stormconfig reset` 恢复默认名单和 96 格观察半径，保留委托。只有管理员能转交或用 `/stormconfig revoke` 撤销。受托人不会因此获得生成、试射、停机或破坏地形的权限。
- 名单配置本身不会启动攻击。按[指令表](docs/guides/storm-management.md)配置类型、具体玩家、基准模式和范围。长期[选敌规则](docs/guides/storm-targeting.md)考虑动静、接近程度、威胁和是否刚挣脱，玩家身份不加分。

## 整模怎样工作

[原稿](models/storm-v1/README.md)的静态边界是 **4,336 × 3,000 × 2,942** 格，含 4,293,537,655 个非空气格。专用维度 [`witherstorm:body_v1`](docs/archive/reports/flex-original-world.md) 按需生成真实区块。主世界按动作姿态显示表面。服务端用[附近的真实材料和姿态](docs/archive/reports/flex-storm-spatial.md)核对命中与支撑。远处能看见整座风暴，不需要同时加载全部方块。

- [连续网格](docs/decisions/0002-unified-volume.md)保留方块、容器和邻接。内腔、设备和外壁共享形变。Sable 用于旧版 Plot 与工程臂的力学试验，整模使用自研的姿态和局部接触。风暴不挂总血条实体，[局部损伤](docs/decisions/0009-local-damage.md)以原格实际改变为准。
- [全身逐格渲染](docs/rendering/flex-exact-renderer.md)可用 JVM 参数 `-Dwitherstorm.detail=EXACT` 试验。原格数据包含 [44,712,048 个单位面](docs/rendering/flex-storm-exact.md)，含封闭内腔与玻璃边界。常规档仍会分级显示。云端软件光栅结果不能预测 RTX 4070 Laptop 的帧率。
- [Sodium、Iris](docs/archive/reports/flex-shader-compat.md) 为可选组合。开启光影时实测过[地面、屋顶及穿孔投影](docs/rendering/flex-storm-shadow.md)。关闭光影包不改原版世界受光，始终保留玩家的天空、雾、天气和配置。
- [环流视觉 v3](docs/rendering/ring-visual-baseline-v3.md)（[开发计划](docs/rendering/ring-visual-v3-plan.md) · [Phase D 验收报告](docs/archive/reports/ring-visual-v3-phase-d-report.md)）以纯真实方块构成 5 层阶梯环带，全程遵循原版光照与距离雾效，不引入丝带、线框或自发光覆盖。

## 下一步的验收目标

| 目标 | 验收重点 | 跟踪 |
| --- | --- | --- |
| 自主动作与攻击 | 三头独立巡视，触手从根部广域发力。口射烈焰弹、眼部牵引、巨颌撕咬、触手抽击和夹持按真实接触生效 | [动作 #1](https://github.com/resetsai/wither-storm-neoforge/issues/1) · [地形 #2](https://github.com/resetsai/wither-storm-neoforge/issues/2) · [名单 #6](https://github.com/resetsai/wither-storm-neoforge/issues/6) |
| 材料与自愈 | [修补、环流和余料入仓](docs/decisions/0005-full-size-intake.md)共用真实来源。[玻璃衬里](docs/decisions/0003-wound-lining.md)阻断所覆盖的修复面，保留机器和预留空间。[同化后](docs/decisions/0004-assimilation.md)精准采集保留原物，普通拆取只掉风暴方块并销毁内容 | [材料 #3](https://github.com/resetsai/wither-storm-neoforge/issues/3) |
| 全身交互与性能 | 从运动触手走进躯干，让玩家和生物使用真实方块。逐格保留孔洞与轮廓，剔除不可见面。分别测量主世界与原稿维度的加载成本 | [交互 #7](https://github.com/resetsai/wither-storm-neoforge/issues/7) · [渲染 #4](https://github.com/resetsai/wither-storm-neoforge/issues/4) |

[原作资料](docs/guides/story-storm.md)与[已选玩法](docs/guides/storm-abilities.md)分别记录。巨颌吞入、光束救人、末影人专属反击、凋零病和护符追踪本轮暂缓。余料入仓继续开发。生存流程和剧情任务不在当前范围。

## 技术试验与旧版本

<details>
<summary>柔性构建的工程臂、机房与历史测试</summary>

### 旧工程臂与机房回归

[![44 格长臂在空中回弯，原版岩石与局部晶核](docs/media/palette/basecurl.jpg)](docs/flex-palette.md)

```mcfunction
/flex arm ~-8 ~12 ~
/flex status
/flex reach demo
/flex wave 16
/flex bend 70
/flex extend 12
/flex extend 0
/flex twist 30
/flex travel 8 2 -3
/flex halt
```

先等状态显示运行，再用 [出击演示](docs/archive/reports/flex-reach.md) 观察蓄势、追踪、夹持与收回。演示会在叉槽上方投下一个绿宝石块掉落物，等约 30 秒或用 `/flex halt` 结束后再试手动控制。

一次存档只能建一座。用 `/flex build ~-7 ~12 ~` 可以改选 12 格机房。[长臂以原版石材为主](docs/archive/reports/flex-palette.md)，有 989 个真实方块，44 格步道连接带梯道的机房和夹持槽。[Sable 在 3、5、9 个控制点之间切换](docs/archive/reports/flex-drive.md)。[绕臂轴扭转](docs/archive/reports/flex-twist.md)、弯曲、伸展与[整座平移](docs/archive/reports/flex-travel.md)保留机房内的线路、邻接和库存。主世界视野中的形变网格与选取、碰撞都用同一姿态，配置和限制见[柔性开发指南](docs/guides/flex.md)。

| [行波和转弯](docs/archive/reports/flex-drive.md) | [夹持同一叠物品](docs/archive/reports/flex-grip.md) | [生存挖穿和补墙](docs/archive/reports/flex-mining.md) |
| --- | --- | --- |
| ![长臂转弯](docs/media/wave/wave112.jpg) | ![五颗绿宝石抬离原位置](docs/media/wave/crystalraise.jpg) | ![木镐挖通外墙](docs/media/mine/chiphole.jpg) |

- [正反 36° 扭转步行](docs/archive/reports/flex-twist-walk.md) · [寻找露天出口](docs/archive/reports/flex-escape.md) · [手持信物引导](docs/archive/reports/flex-follow.md) · [拆除与修复核心](docs/archive/reports/flex-core.md)
- [单人和双人性能](docs/archive/reports/flex-performance.md) · [侧面附着和存储检查](docs/archive/reports/flex-growth-save.md) · [两人看同一箱盖开合](docs/archive/reports/flex-lid.md) · [放车和回收](docs/archive/reports/flex-cart.md)
- [行走、搭梯、进入机房、取货和重开](docs/guides/flex.md#m2-综合验收) · [双人同箱](docs/archive/logs/flex-pair-results.txt) · [双箱、门和活塞](docs/archive/reports/flex-glow.md)
- [吸附与保护](docs/archive/reports/flex-growth.md) · [局部挖断与重接](docs/archive/reports/flex-connectivity.md) · [原创建材](docs/archive/reports/flex-materials.md) · [机器适配范围](docs/archive/reports/flex-compatibility.md)
- [独立专用服测试](docs/archive/reports/flex-server.md) · [构建与观测](docs/archive/reports/flex-performance.md) · [存档与回退](docs/archive/reports/flex-backup.md)

[3,000 格高工程柱](docs/archive/reports/flex-column.md)与[4,064 格高度验证](docs/archive/reports/flex-height-probe.md)只在开发环境启用。前者验证空心柱的存储、按窗口传输和局部几何，不代表完整大型模型能全量模拟。

实验版只验证已列出的交互。吸附需主动指定来源。没有全自动地形吞噬、完整首领、跨任意模组的菜单兼容或通用实体支撑。移动时遇到障碍物可能暂停。

</details>

<details>
<summary>旧版 0.3.0 双 Plot 试验台与 0.2.0 对照</summary>

### 现有可运行版本 0.3.0

本版围绕一个可走、可爬、可在运动中操作的双段结构验证技术。实际材料、容器和红石保存在 Sable 的 Plot。世界存档只额外记录两个区域 UUID、锚点和电机目标。没有身体实体，也没有完整首领、自动吞噬地形或剧情任务。

- [设计中的统一网格与全体积形变](docs/architecture.md) · [验证范围与复现](docs/archive/legacy/architecture-probes.md)
- [原作百科与出处](docs/guides/story-storm.md)
- [原作特性的工程取舍](docs/guides/feature-plan.md)
- [实现、实测数据与边界](docs/archive/legacy/block-rig.md)
- [跨关节实验，包括原版召唤、红石、物品传输与逐块弯曲](docs/archive/legacy/joint-pattern.md)（仅开发测试）
- [把活动段掏空，从表面向内部搭机器](docs/archive/legacy/hollow-machine.md)（仅开发测试）
- [服务端日志摘录](docs/archive/logs/blockrig-results.txt) · [完整客户端路线与采样](docs/archive/logs/client-motion.txt)

### 安装和试玩

使用 Java 21、Minecraft 1.21.1、NeoForge 21.1.269。把 `witherstorm-0.3.0.jar` 和 [Sable NeoForge 2.0.7](https://modrinth.com/mod/sable/version/vmXpTRHT) 放入测试实例的 mods 目录。不要同时安装 0.2.0。本版没有旧版实体注册，不建议在含旧触手的存档上直接切换。Sable 单独下载，未随本项目打包。Sable 作者提醒某些模组可能不兼容，请使用独立测试世界。

新建允许命令的创造模式世界，站在开阔平地，使用下列指令。第一条在玩家上方 12 格、西侧 7 格建立试验台。飞上去观察，活动臂朝东，梯墙朝西。每个维度仅允许一座。创建前检查活动范围内是否有方块、实体或其他移动结构。避开山体、树木和玩家建筑。

```mcfunction
/blockrig build ~-7 ~12 ~
/blockrig shift 2
/blockrig bend 15
/blockrig pitch 12
/blockrig status
```

| 指令 | 功能 |
| --- | --- |
| `/blockrig build <x> <y> <z>` | 生成双段试验台，根部为西侧梯墙底部。需要已加载的空旷范围。 |
| `/blockrig shift 0..4` | 沿世界 Z 正方向平移到指定偏移，单位格。 |
| `/blockrig bend -18..18` | 水平偏航角，单位度。 |
| `/blockrig pitch -12..12` | 活动臂上抬或下俯，单位度。 |
| `/blockrig feed` | 从试验台的箱子扣一块普通圆石，附着到主体下方安全空位，最多九格。 |
| `/blockrig status` | 读取当前根部和活动臂的实测姿态。 |

指令需要权限等级 2。平移和两种角度都可以设回 0。从东端沿平台走向西墙，转弯时注意随视角修正方向。原版 F3+B 可临时隐藏紫色侧带并显示调试框。可以在两块刚性平台内部进行普通建造。**仅在 0.3.0 试验台中，机器应完整搭在同一段上**。两边没有天然红石邻接，转动可能产生挤压或缝隙。当前试验台没有自动拆除指令，避免连同玩家机器一起清除。

### 旧版开发

```sh
./gradlew build
./gradlew runClient
./gradlew -PsableLab runGameTestServer
python3 tools/check_flex_grid.py
python3 tools/check_flexible_room.py
```

最后两条是独立的几何实验，使用 Python 3.10+ 标准库。复现顺序与适用范围见[验证记录](docs/archive/legacy/architecture-probes.md)。

Windows 使用 `.\gradlew.bat`。首次运行需联网下载依赖。构建结果位于 `build/blocks/libs/`。Sable 发行版锁定 SHA-512 并只提取嵌套的 Companion 用于编译。发布前应自行核对 [PolyForm Shield 1.0.0](https://github.com/ryanhcode/sable/blob/main/LICENSE.md) 条款。测试使用 `run/gametest-blocks` 专用世界并在固定地点创建试验场，不要放入私人存档。

### 复现旧版游戏录像

复制 [脚本](docs/archive/logs/blockrig-director.txt) 为 `run/showcase/director.txt`，再运行 `./gradlew -Pshowcase runClient`。该开发模式自动创建独立的单人世界，在当前测试世界以玩家权限执行脚本，包含飞行相机、按键、命令、截图和退出。只使用可信脚本。测试脚本中的单次 `feet` 定位是各试验的起点，行走过程中只注入原版按键。新建世界与使用 `witherstorm.reopen` JVM 属性指定既有 Showcase 测试世界 UUID 的路线分别记录在 [主脚本](docs/archive/logs/blockrig-director.txt)和[重开脚本](docs/archive/logs/reopen-director.txt)。发行包排除脚本处理程序。

### 旧版隔离

0.2.0 的独立体素触手只作历史对照，代码在 `src/legacy`，使用 `./gradlew -PlegacyTendril runClient` 才启用旧版。原有 10 项实验可与通行对照一起通过 `./gradlew -PlegacyTendril -PsableLab runGameTestServer` 运行。[旧版记录](docs/archive/legacy/legacy-0.2.md)的轴向添加截面不能用于现有玩家机器。0.3.0 只在选定底面附着，保持既有局部格子的位置。

</details>

## 开发和验证

```sh
python3 -B tools/bind_storm.py
./gradlew -Pflex build
./gradlew -Pflex -PsableLab runGameTestServer
./gradlew -Pflex runClient
```

使用独立测试世界。按[开发指南](docs/guides/flex.md)复现，再读[专用服限制](docs/archive/reports/flex-server.md)与[备份说明](docs/archive/reports/flex-backup.md)。云端自动构建采用[薄壳工作流](.github/workflows/build.yml) + [声明式配置](tools/ci_config.json) + [执行器](tools/ci_run.py)，详见[贡献指南](CONTRIBUTING.md#云端-ci-仓库文件结构)。提交证据时注明源码版本、模型比例、客户端或服务端、图形档位及实测边界。联调进度见[草稿 PR #5](https://github.com/resetsai/wither-storm-neoforge/pull/5)。

基于 NeoForge 官方 MDK，模板授权见 [TEMPLATE_LICENSE.txt](TEMPLATE_LICENSE.txt)。Sable 单独安装，发布前请核对 [PolyForm Shield 1.0.0](https://github.com/ryanhcode/sable/blob/main/LICENSE.md) 条款。
