# 长期路线图

**目标**　在创造模式唤起一座高 3,000 格的完全体。三颗头与十三条触手协调巡视、追踪和攻击。风暴能掀起真实地形，吸引材料修补伤口。玩家可以在主世界沿弯曲的触手走进躯干，搭梯、挖隧道、装机器。表面、内部、建筑与空气一同变形。停下或读档后，玩家仍能打开原来的箱子。

[当前架构](docs/architecture.md) · [决策 002](docs/decisions/0002-unified-volume.md) · [实验边界](docs/archive/legacy/architecture-probes.md) · [贡献方法](CONTRIBUTING.md) · [Agent 交接](AGENTS.md)

## 现在从哪里开始

| 轨道 | 当前状态 | 已知限制 |
| --- | --- | --- |
| M6.1、M6.2、M6.4 本体动作和攻击 | [四项优先能力](docs/guides/storm-abilities.md)、[名单与委托](docs/guides/storm-management.md)、[持续巡视](docs/archive/reports/flex-patrol.md)、[中头出膛与取消](docs/archive/reports/flex-discharge.md)、[原格夹咬](docs/archive/reports/flex-bite.md)、[三眼受损与复明](docs/archive/reports/flex-eye.md) | [动作 #1](https://github.com/resetsai/wither-storm-neoforge/issues/1)、[世界接触 #2](https://github.com/resetsai/wither-storm-neoforge/issues/2)、[索敌 #6](https://github.com/resetsai/wither-storm-neoforge/issues/6) 分别验证。单次试射与轮流巡视不能代替持续自主作战 |
| M6.4a 本体动作、光束与质感（V1a–V4） | [本体视觉与动作演进计划（V1a–V4）](docs/rendering/storm-motion-visual-plan.md) 已完成 `#53`/`#54`/`#55`/`#56`/`#58`/`#61` 合并并通过云端 `EXACT` 6 机位（5 主机位 + 1 灰烬近景机位）17 帧实拍与全量 GameTests（Run `53019892861` 采自字节等价 `18dce17`；Run `53021113551` 跑于等价合入前提交 `952fb62`，Run `53024535754` 跑于 PR #52 `7032178`） | 100% 遵守[决策 007](docs/decisions/0007-authored-model.md)与[决策 010](docs/decisions/0010-pack-lighting.md)，完全不触碰环流（R0–R4）与方解石平台；本地 RTX 4070 L3 四路光影帧率终审与 `exactVerify=true` 21/21 回读延后待 GPU 可用时补测 |
| M6.2a、M6.3 局部损伤与材料 | [原格受损](docs/archive/reports/flex-storm-scars.md)、[环流与仓储](docs/archive/reports/flex-stage-supply.md)、[环流视觉 v3](docs/archive/reports/ring-visual-v3-phase-d-report.md)、[R2 真实地形实流](docs/archive/reports/ring-r2-real-terrain-report.md)、[R3 全身自愈闭合](docs/archive/reports/ring-r3-full-body-repair-report.md) | [材料 #3](https://github.com/resetsai/wither-storm-neoforge/issues/3) 已打通 R1 敲落、R2 真实供料与 R3 全身伤口队列/玻璃偏转/自愈闭环（仅 R0 真机光影终审与 R4 触手扰流/专用服压测待闭合）；全体积常规玩家采掘（M6.2a）、松散物品气流/钓竿/漏斗/落沙（M6.3a）与玻璃主世界覆层（M6.3b）仍待各自闭合 |
| M6.5 全尺寸图形与交互 | [建筑原稿 65c11af](models/storm-v1/README.md)、[逐格渲染](docs/rendering/flex-exact-renderer.md)（M6.5a RTX 4070 已闭合）、[运动牙面](docs/archive/reports/flex-storm-ride.md)、[第 2 臂](docs/archive/reports/flex-storm-nearby.md) | [主世界 #7](https://github.com/resetsai/wither-storm-neoforge/issues/7) 验证近身加载、活动触手至臂根和躯干的连续通行（M6.5a `#4` 默认画质保持 `STANDARD`，不对第三方光影包做专属适配） |
| M5 兼容与发布 | [工程臂综合验收](docs/guides/flex.md#m2-综合验收)、[双客户端开箱](docs/archive/logs/flex-pair-results.txt)、[独立服重开](docs/archive/reports/flex-server.md) | 小型工程臂和 [0.3.0 双 Plot](docs/archive/legacy/block-rig.md) 保留作回归对照。独立服真人联机与迁移仍需验收 |

里程碑表达依赖和验收顺序，不预设发布日期。勾选代表该条注明范围内的证据已入库。部分完成的条目保留空框，并在条目下记录已做和未做的部分。每次接手先核对所在分支和实际代码。选择第一个依赖已满足、未被其他人认领的条目。若任务来自更具体的 Issue，优先按其范围工作。

## M0 · 保留可复现的对照

- [x] **M0.1**　双段试验台能移动、转向、操作箱子和红石。[行走与梯道](docs/archive/legacy/block-rig.md)和[掏空机舱](docs/archive/legacy/hollow-machine.md)分别记录真实客户端和专用服证据。
- [x] **M0.2**　锁直两个 Plot 后验证原版邻接仍断开，记录[专用端口与造型匹配实验](docs/archive/legacy/joint-pattern.md)。这是架构对照，不能作为任意机器兼容的证据。
- [x] **M0.3**　[三个无方块物理代理与连续格网](docs/archive/legacy/architecture-probes.md)能分别运动和运行机器。另一次集成服务器试验确认空白维度中红石与漏斗可更新。
- [x] **M0.4**　[全体积房间静态实验](docs/archive/legacy/architecture-probes.md#room)检查内外壁、楼板、空气与六格示意机器共享映射，覆盖开孔、补墙及超限拒绝。

## M1 · 把真实机器和弯曲投影接起来

### M1.1 · 同一运行中的机器与控制器

从 [GridProbeTests](src/blockTests/java/io/github/resetsai/witherstorm/lab/GridProbeTests.java) 的三段夹具与[单人空白维度脚本](docs/archive/logs/grid-probe-director.txt)出发。在同一次开发运行里，建立一个结构、一套真实机器、三段运动控制。优先让服务端运行和恢复可重复，再接客户端绘制。试验场与普通存档隔离。

复用脚本中的 12 列，测试原点取专用维度的 `(12,110,0)`，下表坐标均为相对值。第一处分界同时跨过维度区块边缘。可复用现有脚本的布局，加载与恢复改用结构自己的区块票。

| 项目 | 逻辑坐标与验收 |
| --- | --- |
| 控制段 | 局部 X 为 0–3、4–7、8–11。关节变角时不重排这些格 |
| 信号 | Y=1、Z=1。X=3 处供电，4–7 放中继器，8 放灯。记录供电、断电及灯的实际变更刻，与静止基线比较 |
| 输送 | Y=1、Z=4。X=3–7 的五个漏斗向东，8 为箱子。首个漏斗投入三件物品，每次检查所有漏斗和箱子的总量。中途重载不重新投料 |
| 异常 | 启动时目标区块未进入更新状态，应等待。释放后不得再投递操作。重开世界只恢复原物品，不从夹具重建机器 |

- [x] **M1.1** [复现](docs/guides/flex.md) · [实测日志](docs/archive/logs/flex-lifecycle-results.txt)　服务端建立结构 UUID、逻辑区原点、活动区块票和姿态版本。把一条跨两处分界和区块边缘的四中继器电路、五漏斗输送线放在同一专用维度区域。主世界不复制库存。依次测试静止、双向弯曲、停启、释放及恢复。灯按时序通断，三件物品只到达一次，既有格地址稳定。卸载后不残留票据或物理句柄。附一份同时含结构 ID、逻辑地址、姿态和物品计数的日志。
- [x] **M1.2** [Java 实测](docs/archive/logs/flex-lattice-results.txt)　实现可独立测试的 Java 全体积映射，接入 M1.1 的姿态。按[静态房间](tools/check_flexible_room.py)做直线、双向弯曲和超限回退对照。固定控制点输入，依次测试空房、装机器、挖孔和补墙。玩家建造不得引入刚性岛或把弯点挪到门外。投影与反解误差、共享面一致性及旧位置命中均须记录。
- [x] **M1.3** [实机截图](docs/guides/flex.md#实机截图) · [客户端记录](docs/archive/logs/flex-view-results.txt)　客户端实际绘制外壁、内壁、设备与开孔。用相同来源格、局部面和姿态版本生成可见几何及选取面。跨区块无假面，开洞可看到内部。关闭装饰后重复测量。给出内外视角和同一格随动的记录。

## M2 · 玩家真实交互与动态支撑

依赖 M1。允许命中和碰撞并行开发，合并验收用同一场景。

- [x] **M2.1** [生存操作](docs/archive/logs/flex-interact-results.txt) · [反例](docs/archive/logs/flex-access-results.txt)　生存客户端在活动投影上放拉杆、挖墙、补回一格。服务端从眼位复算最近命中。遮挡、超距、旧位置、空洞、过期版本均不能误点。每次只扣一份材料或产生一次掉落，背景地形保持原样。
- [x] **M2.2** [单机](docs/archive/logs/flex-menu-results.txt) · [双玩家服务端测试](docs/archive/logs/flex-access-results.txt) · [双客户端实测](docs/archive/logs/flex-pair-results.txt)。　两位玩家打开同一个真实箱子并转移物品。测试远离、离开观察维度、断线、替换同格箱子、区块休眠与重连。旧菜单失效，物品总量守恒。不得全局跳过距离和权限检查。
- [x] **M2.3** [搭梯](docs/archive/logs/flex-ladder-results.txt) · [随动与开洞](docs/archive/logs/flex-ride-results.txt) · [碰撞测试](docs/archive/logs/flex-support-results.txt)　实现移动表面支撑、侧壁和天花板碰撞。真实玩家从水平段走到竖墙，亲自搭梯上爬，进入弯曲机房。覆盖中线、边缘、启停、俯仰、跳起与挖掉脚下。脚底无双重位移，洞口没有隐形阻挡。
- [x] **M2.4** [路径中点反例](docs/archive/logs/flex-support-results.txt) · [实机避障](docs/archive/logs/flex-guard-results.txt)　连续运动中验证表面无裂口、体积无翻转、不同部位不互穿、无人被夹进墙。两个端点都安全而中途碰撞的动作也要拒绝或缩短。记录客户端与服务端不一致的处理。

**首个综合验收已通过**　[路线与画面](docs/guides/flex.md#m2-综合验收) · [关闭前](docs/archive/logs/flex-route-results.txt) · [新进程](docs/archive/logs/flex-route-reopen-results.txt)　同一台机器在持续弯曲时从外表面向内输送物品。玩家走到现场、挖开入口、进入房间、取出物品、补墙、返回并重开世界。提供同一次运行的画面与服务端记录。分开的测试不能替代这条路线。

## M3 · 伸展、生长、局部破坏与恢复

依赖 M2 的可交互投影和支撑。

- [x] **M3.1** [伸缩记录](docs/archive/logs/flex-growth-results.txt) · [真实附着和重开](docs/archive/reports/flex-arm.md)　先展开卷曲的既有长度，再在形变预算内伸缩。末端或表面需要增材时消耗真实来源。严禁在机器内部插层、平移逻辑地址、自动填回玩家通道。箱盖、活塞行程与检修孔可禁生长且仍然弯曲。
- [x] **M3.2** [权限和恢复策略](docs/archive/reports/flex-growth.md) · [分阶段模拟](docs/archive/logs/flex-growth-results.txt)　从白名单普通方块开始吸附。来源、暂存、目标和操作编号可追踪。模拟目标被占、权限变更、区块卸载和每个阶段异常退出。拒绝不吞料，恢复不复制。
- [x] **M3.3** [断开策略](docs/archive/reports/flex-connectivity.md) · [失效、恢复和重接](docs/archive/logs/flex-connectivity-results.txt)　挖掉材料时同步删除占据、支撑与命中，更新质量和连通性。切断承重连接后停止失效关节及抓力。分离、重载后各部分库存只有一个归属。未验证的机器迁移应暂停并保留原状。

M3 的边界为[单格主动侧面附着](docs/archive/reports/flex-coat.md)和末端附着、阶段重读和原位保留。未模拟真实硬件断电。断开后保留分离部分的原始逻辑地址，暂停运动，不能把独立机器拆成新载具。

## M4 · 灵活运动、抓取与表现

- [x] **M4.1**　基于 M2 的碰撞和 M3 的连通性，按曲率与接触需要细分控制点。测试卷曲、抓住、抬起、受阻、释放和抓取部位被切断。无接触不能抓取，受力和释放速度可测量。
  - [夹取约束](docs/archive/reports/flex-grip.md) · [故障测试](docs/archive/logs/flex-grip-results.txt) · [同一物品随动与行走实测](docs/archive/reports/flex-arm.md)。[按曲率与接触选取 3、5、9 个控制点](docs/archive/reports/flex-drive.md) · [绕臂轴正反扭转](docs/archive/reports/flex-twist.md) · [实测九点夹持](docs/archive/logs/flex-wave-results.txt)。夹持原版普通物品，每次一个实体，尚未覆盖生物、载具或复杂刚体。
- [x] **M4.2**　建立原创方块材质、表面细节、受损反馈和远近细节层级。近景、内腔与远景都能辨认可达面和真实破口。对照不同视距、光照与运动速度，任何视觉补片都不能制造假地面。
  - [紫晶长臂](docs/archive/reports/flex-armature.md)保留步道、真实空洞和机房，已经加入[三种原创建材](docs/archive/reports/flex-materials.md)与[随动裂纹](docs/archive/reports/flex-mining.md)。[近景与远景实测](docs/archive/reports/flex-lod.md) · [天光与内腔](docs/archive/reports/flex-lighting.md) · [发光材料](docs/archive/reports/flex-glow.md) · [箱盖](docs/archive/reports/flex-lid.md) · [静止和行波](docs/archive/reports/flex-drive.md)。仅验收原生渲染路径下的示例结构。
- [x] **M4.3**　结合[原作研究](docs/guides/story-storm.md)和[玩法候选](docs/guides/feature-plan.md)评审吸附、追踪、救援、核心失活等机制。按选定玩法单独立项，注明配置、地形破坏上限和禁用方式。研究项不自动成为发布承诺。
  - [吸附、追踪、脱离与失活的选择和关闭方式](docs/guides/feature-plan.md#m43-试玩范围) · [可转交的引导目标](docs/archive/reports/flex-follow.md) · [同层寻路](docs/archive/reports/flex-escape.md)。
  - [可选动力核心](docs/archive/reports/flex-core.md)采用真实格，默认关闭。停机仍能继续用箱子和漏斗。[三轴平移和受阻退回](docs/archive/reports/flex-travel.md)包含途中存档重开，避障只限当前夹具的连续扫掠。

## M5 · 兼容、规模与可发布性

测量从 M1 开始，每次扩大规模前保留对照。M5 负责最终整合。

- [ ] **M5.1**　按版本维护机器兼容矩阵。分开验收红石、箱子、活塞、组合方块、轨道与矿车，以及目标模组的主控、能力、界面和专用网络。每行写明测试场景、限制和证据。可选保形约束需要具体不兼容用例和可撤销的显式选择。
  - [兼容矩阵](docs/archive/reports/flex-compatibility.md) · [双箱、门、轨道和活塞基线](docs/archive/logs/flex-mechanisms-results.txt) · [运输矿车](docs/archive/reports/flex-cart.md) · [普通熔炉](docs/archive/reports/flex-furnace.md)
- [x] **M5.2**　逐级增加材料格、活动区块、控制点和同时在线玩家数。公布硬件、视距、运行时间、服务端刻耗时 P50/P95/P99、客户端帧时间、峰值内存及每玩家流量。按测量结果确定预算、降级和停止扩张条件。
  - [单人和双人测量](docs/archive/reports/flex-performance.md) · [复核字段](docs/archive/reports/flex-perf-fields.md)。已完成空场、234 格、989 格的预算和停止条件。报告中保留超标窗口，当前停止提升默认规模。
- [x] **M5.2a**　隔离复测小机房和单人 70° 下的开销长尾。[独立 4064 格高的维度](docs/archive/reports/flex-height-probe.md)已通过两轮稀疏原版方块和机器测试。[三千格工程柱](docs/archive/reports/flex-column.md)验证真实材料、存档、按窗渲染、射线和扫掠。[材料分页](docs/archive/reports/flex-column-pages.md)已在封闭集成服接入。
  - [九段复测](docs/archive/reports/flex-performance.md#同一机位复测)有一次房主帧 P95 超标，继续把 989 方块作为可玩长臂的默认预算。三千格工程柱不具备整柱玩家交互。
- [ ] **M5.3**　验证专用服、双客户端、异常恢复、停用与迁移。保留旧存档备份和回退办法。发行包核对依赖、授权、版本、安装说明、已知问题，排除开发脚本和测试世界。
  - [独立专用服重开](docs/archive/reports/flex-server.md) · [整档备份与还原](docs/archive/reports/flex-backup.md)。仍缺带真人连接的专用服验收和版本迁移。

## M6 · 创造模式的自主本体

范围以[本体行为与验收](docs/guides/creative-body.md)为准。默认用[整模原稿](docs/decisions/0007-authored-model.md)开发，保留小型回归场景。当前优先本体动作和攻击。暂缓巨颌吞入、光束救人、末影人专属反击、凋零病和护符追踪。生存流程和剧情任务不在当前范围。M0 到 M5 的勾选仅涵盖对应技术试验。整个模组的完成度不能按勾选比例计算。

- [ ] **M6.1 感知与动作**　创造模式一次唤起。无目标时自然巡视，有目标时蓄势、追踪、触碰、夹取、回收。动作包含先后与受力变化，目标消失、失手、受阻和失去支撑应产生不同结果。沿用服务端实际接触、挤压和移动预算。保留相同限速、相同物理控制数的速度与平滑度对照及录像。
  - [ ] **M6.1a 名单与管理**　按[目标规则](docs/guides/storm-targeting.md)，管理员生成时能指定一位玩家，授予其单座风暴配置权，允许非 OP 管理攻击名单。默认只主动索敌怪物。实测转交、撤销、旧档、重载、不同主人宠物、强制排除、目标资格变化及实际中断。验证名单内不同 `LivingEntity` 以同一规则竞争且无玩家身份加成。
    - 已有[非 OP 配置、转交、撤销、旧档和所有权测试](docs/guides/storm-management.md)。[单次索敌排练](docs/archive/reports/flex-discharge.md)检查被选目标和发射前取消。持续巡视中要验证动静、接近程度、威胁与刚挣脱的记忆，排除风暴自己造成的位移。资格失效取消未发攻击。已出膛的弹体沿真实路径复查首碰，遇保护对象即停，不能隔墙跟踪或改道补射。
    - [持续巡视试验](docs/archive/reports/flex-patrol.md)已用六次观察授权复核十次锁定。八次收势，一次射向目标原位置打空，一次重新发现并首碰。以上均为无损排练，使用同一条动作时钟和一次至多一颗头的发射权限。
    - [近场牵引巡视](docs/archive/reports/flex-patrol-pull.md)在独立授权下用眼选择目标、核对视线并真实施力。主目标出界、策略改变或新墙封住视线后停止。已实测目标与区内旁观生物移动、区外生物不动。[联合巡视](docs/archive/reports/flex-patrol-engage.md)按目标的动静和伤害记录，在同一轮里决定牵引或单发。三颗头已分别在主世界实测牵引和单发，中头还实测同轮先牵后射与飞行撤销。[转头实测](docs/archive/reports/flex-patrol-engage.md#发射前的一次转头)中，匀速横移能被打中，在出膛前折返能躲开。[自动选头](docs/archive/reports/flex-patrol-engage.md#观察区内的自动选头)在两侧实测都能首次观察锁定。仍需验证目标交接和多头并发。
    - [选择顺序的六轮实机对照](docs/archive/reports/flex-patrol.md#同一观察区中的声源与威胁)已覆盖主动动静、实际伤害来源、遮挡、撤销名单和线索过期。[挣脱对照](docs/archive/reports/flex-draft-escape.md)已分开受力后的被动位移和连续横向脱离，实测短期加分、过期与撤销名单。仍需验证多束及触手合围。
  - [ ] **M6.1b 自身与配对玩家保护**　按[决策 011](docs/decisions/0011-storm-protection.md)，拒绝主动锁定，也不能由误击、范围攻击或连带地形破坏造成伤害。分别检验火弹、牵引、咬合、触手及取料。覆盖瞄准后换绑、飞行中挡路、靠近爆心、共同乘车、脚下承托与运动部位穿过射界。配对玩家的宠物始终排除主动索敌。保留非保护对象的受力、可破坏地形和外部伤害作对照。
    - 1∶1 实机[配对复核](docs/archive/reports/flex-bond.md)中，对靶排练在配对玩家站上靶格后撤销，另一次在狼主接管后取消对狼的锁定。[飞行与爆破对照](docs/archive/reports/flex-shot-flight.md)已覆盖同车、脚下、回调换绑、本体和已核实的临时附着物，也确认远处普通石靶仍能破坏、玩家仍受外部伤害。后续伤害、牵引与夹持各自验证。
- [ ] **M6.2 攻击与地形**　分别验证牵引、近身扫击、远程打击。射线有起点、遮挡和射程，接触有实际作用范围。允许从批准的地形中移走真实方块。范围、速率、总量、停用和服务器权限可核查。不跨未加载区块，不擅自吞入容器或破坏受保护建筑。
  - [单头实轴](docs/archive/reports/flex-storm-aim.md)、[真实触点](docs/archive/reports/flex-storm-contact.md)和[物料收据](docs/archive/reports/flex-stage-supply.md)分别验收。排练不授予拆取权限。
  - [ ] **烈焰凋灵之首**　有明确目标就主动开火，优先挡路的掩体、远处威胁和刚逃脱牵引的目标。弹体尺寸适配巨口，按持颌净空出膛，扫掠取首碰。一发能掀掉普通房屋、在山体留下明显缺口。三颗头使用[相同的方弹和原版普通弹体口部](docs/archive/reports/flex-shot-face.md)，已核对开关光影、真实墙面遮挡和远景。已有[实机试射](docs/archive/reports/flex-discharge.md)和[木屋、圆石屋、石壁九发对照](docs/archive/reports/flex-shot-flight.md)。[限次活体试验](docs/archive/reports/flex-patrol.md#全尺寸单发验收)已跑通真实首碰、移靶失手、同路径遮挡与飞行中转交。还需验收持续作战、掩体选择与地形和活体同时受作用的安全边界。
  - [x] **眼部牵引光束**　三头长期独立搜寻、停驻和收光，允许三束齐开。按材质、连接和支撑掀起连片地形，升空后逐渐崩解。外圈可挣脱，中心强于创造飞行，保持原版使用物品和搭建。眼缘缺损局部减弱，眼芯贯穿或损失过大才熄灭，补好后复明。
    - [单层拆取](docs/archive/reports/flex-lift.md)已在 1∶1 低空原稿上验收。对角接触不扩散，插入遮挡、接上木桶或配对玩家站上支撑时不再取下一格。17 格实收材料独立对账。`M6.2-A` 已通过 [PR #59](https://github.com/resetsai/wither-storm-neoforge/pull/59)（`2db1412`）合入 `main`（`BeamSlab` 整片剥离规划、4 刻弹性续拆 `GRACE_TICKS=4`、`StageSupply.releasePeel` 与 `world.noSave` 原子性保护、`StormWork.nearBondedPet` 配对宠物保护，`BeamSlabTests` 5 项 GameTest）；`M6.2-B` 已通过 [PR #62](https://github.com/resetsai/wither-storm-neoforge/pull/62)（`975634a`，Cloud CI [Run #53024503450](https://github.com/resetsai/wither-storm-neoforge/actions/runs/53024503450)）合入 `main`（`BeamClaim` 跨光束/触手单元格租约表、三眼并发槽位与轮询扣款、`StormLift.markDeferred` 上限 `MAX_DEFER_TICKS=16`、`BeamClaimTests` 7 项 GameTest）；`R2-A` 已通过 [PR #64](https://github.com/resetsai/wither-storm-neoforge/pull/64)（`7f20ee2`，Cloud CI [Run #53089170621](https://github.com/resetsai/wither-storm-neoforge/actions/runs/53089170621)）合入 `main`，`R2-B` 补齐 `FeedThrottle` 预算节流与 `RealTerrainRingFeedTests` 零 `/ringv3 seed` 闭环测试（升空崩解当前对应 `StormLift` / `StageSupply` 10 刻抬升与 24 刻错峰剥离入环流 `FlowPath.Peel`）。手动授权路径下的三束齐开、多束重叠合力限幅与多束挣脱隔离已通过 [PR #66](https://github.com/resetsai/wither-storm-neoforge/pull/66)（`d24afd7`，Cloud CI [Run #53134509725](https://github.com/resetsai/wither-storm-neoforge/actions/runs/53134509725)）合入 `main`。
    - [局部受力](docs/archive/reports/flex-draft.md)已复核飞行输入、实体遮挡、换绑和掉落方块。[三眼损伤](docs/archive/reports/flex-eye.md)已分别复核中眼轴向及侧眼斜向贯穿、修复、重登和独立停牵。多束重叠（`StormMultiBeamDraftTests` 8 项）、任意不规则/玻璃衬里眼部伤口解析、1∶1 实机（通过 `StormEyeLedger.setTestMask` 注入真实 `StormEyeLayout` 掩码，配合既有 `StormEyeTests` 本体维度真实方块破坏 `observe`/`flush` 路径）中途眼芯失能平滑晋升/暗眼选头跳头、活跃牵引区内真实 `ServerPlayerGameMode.useItem`/`useItemOn` 原版使用物品与搭建并跨刻留存、1∶1 真实重叠区眼缘局部减弱与眼缘缺损地形抬起受力衰减（`StormEyeMask.rimGain` → `BeamSlab.effectiveBudget` → `StormBeam`），以及外圈挣脱/创造飞行压制与受损边沿防误记挣脱（`StormBeamClosureTests` 5 项）均已通过服务端 GameTest 验收。自主三头长期独立并发巡视/停驻/收光/暗眼独立退让与修复复锁（`StormPatrol.multi` / `StormStage.scanMulti` / `/flex storm patrol multi`，配置化管理员绑定长时窗 `MULTI_LIFETIME=24000`、`StormHunt` `preferredExclude` 目标扇出，以及 `StormAutonomousPatrolTests` 3 项隔离批次 GameTest）与 1∶1 `EXACT` 云端实机截图验证（`tools/recipes/m62-three-head-autonomous-patrol-exact.txt`，Cloud Client [Run #53192236467](https://github.com/resetsai/wither-storm-neoforge/actions/runs/53192236467)）已通过 [PR #78](https://github.com/resetsai/wither-storm-neoforge/pull/78) 补齐闭合。
  - [ ] **巨颌咬合**　按啮合位置、硬度与连接咬断建筑和飞行大块。受阻时摇头撕扯、重咬或松口。以真实齿面接触判定。保留口腔和内腔，咬中不转移活物。
    - [试柱夹咬](docs/archive/reports/flex-bite.md)用原稿 117 组位置和高度区分支撑、擦碰及落空。三头实咬各取一格原木，中头前排石柱第二口取一格。缺牙或中途换绑取消，离线重开不续咬。下阶段处理多格竞争、断面载荷和运动目标。
  - [ ] **触手抽击和硬拆**　单面接触扫飞，绕住或多臂夹牢才能带走，也可抄起目标脚下的地皮。被卷住仍能操作和挖臂，未脱身者可被举高甩出。横扫遇黑曜石受阻，持续收紧或多臂扭拉才可能撕断，遵守保护及不可破坏规则。
- [ ] **M6.2a 局部战损**　依[决策 009](docs/decisions/0009-local-damage.md)，无全身生命实体、总血条、攻击靶子或怪物模组专用适配。不把攻击或命中转换为采掘。遵守原版模式、持物 `canAttackBlock`、方块与事件规则。只有真实原格被授权实际破坏才按局部缺损队列修复，保留玻璃衬里、机器与原始材料身份。已验证[有限原格窗口](docs/archive/reports/flex-storm-edits.md)，全体积常规采掘和缺口修复待完成。
  - [27 发原版 TNT](docs/archive/reports/flex-explosion-test.md)和[36 场投射物、爆炸对照](docs/archive/reports/flex-explosion-projectiles.md)已区分原稿格与主世界投影。1∶1 下颌的[真实爆坑与冷重载](docs/archive/reports/flex-storm-scars.md)已验证。原稿维正常点燃 TNT 后，100 格海晶灯被破坏，主世界隐藏旧面 106 个，露出新面 172 个。冷启动后重新加载同一区域，伤口、漏斗与木桶对账一致。实测复原用原版授权命令；后续 `R3-1`（[PR #73](https://github.com/resetsai/wither-storm-neoforge/pull/73) `2f9fcc1`）已合入全身伤口账本与流式同步（`BodyWounds`、`WoundQueue`、`StormDamageStore`、`"scar1"`、`StormHoleMask`、`OwnerPool` 增量重打包），并由 R3 完成 1∶1 原版 TNT 爆坑按原料自愈与玻璃衬里偏转实拍验收。全体积常规玩家采掘交互及 `M6.3b` 非空气玩家方块主世界投影仍待闭合。
- [ ] **M6.3 吸附与修复**　真实材料离开来源、可见地靠近结构，[完整体出场](docs/decisions/0005-full-size-intake.md)，持续吸引、优先修补、余料带 NBT 入仓。环流按远景 A、近身 D、卷起 C 组合实现，远近可辨认的大块必须共用唯一真实来源。真缺口会改变碰撞和能力。空手不能自愈。停机和重开都不复制材料、不封玩家通道、不改机器地址。验证多处战损、再受击、人工填补、断开和接回。
  - `R1`（`#51`）、`R2`（`#64`/`#65`）与 `R3`（`#73`/`#75`/`#76`/`#79`/`#81` + [R3 实拍报告](docs/archive/reports/ring-r3-full-body-repair-report.md)）已打通真实地形拆取入环、全身伤口队列、`"flow4"` 活体修复弧、双通道 `FeedThrottle`、玻璃偏转与拆玻璃全量愈合（`delta=0`）；全身多部位断开/接回及 `R4` 触手穿环扰流与专用服压测仍待验收，父项保留空框。
- [ ] **M6.3a 同化与采集**　[决策 004](docs/decisions/0004-assimilation.md)要求材料落格后外观为完整风暴方块，原 ID、状态和安全 NBT 保留。验证精准采集取回，普通拆取只掉风暴方块且销毁内容。拒绝、撤销、断线和旧档不误清空玩家容器。`R3-2`（[PR #75](https://github.com/resetsai/wither-storm-neoforge/pull/75) `cdd2dd7`）已合入 `StageSupplyRecord`、`ThroatRouter`、`RingPalette`、`TissueHarvest`、`TissueRepair` 并经 `TissueIdentityTests` 验证 FlexRig 路径精准采集归还原方块与安全 NBT；[PR #83](https://github.com/resetsai/wither-storm-neoforge/pull/83) 补齐 `body_v1` 全身修复原料身份持久化与采集落盘（`StormDamageStore` Format-2、`BodyTissueHarvest`、`StormNativeAction`、`BodyTissueHarvestTests` 3 项 GameTest）；1∶1 全身常规采掘、断线与旧档回归仍待闭合。
  - [ ] **拦截与物品**　[决策 006](docs/decisions/0006-interception.md) 的徒手抓取路径已按[决策 012](docs/decisions/0012-ring-knockdown-replaces-grab.md)在 `R1`（[PR #51](https://github.com/resetsai/wither-storm-neoforge/pull/51)）退役并由近战/弹射物/TNT 实体敲落取代。普通物品和装备随气流运动、可拾取/钓回/漏斗收纳且不充当修补材料，以及落沙正常落地仍待验收。吸引不能靠强载远区或重建实体延寿。
  - [ ] **修补边界**　[玻璃衬里](docs/decisions/0003-wound-lining.md)对战损和玩家主动开挖都有效。分别测试半包覆、完全包覆、拆掉一格、运输中新增玻璃和重开。普通玻璃只阻断实际覆盖的面。未经保护的裸露组织可接受修补，原生空腔、设备和预留空间不能被占用。
- [ ] **M6.3b 可见性与性能**　比较封闭内腔、打洞、玻璃衬里与走入内部。按真实送绘面数、帧时间、服务器每刻耗时、流量和内存检查近景、远景及多人。验证避免整卷扫描和重复计算，保持设备、支撑和交互语义。
  - R3-2 1∶1 `EXACT` 云端实拍（`r3-2-scar-lining-exact.txt`）已记录既有投影边界：`StormScars` 仅将 `Blocks.AIR` 记为空洞、将普通玻璃等非空气玩家方块记为 `Cell.UNKNOWN`，因此主世界 `EXACT` 外壳投影暂将玻璃衬壁格恢复为原烘焙壳面（`body_v1` 维度实块与服务端防抖均正常）；玻璃/玩家方块覆层或半透明透视渲染留待本里程碑统一补齐。
- [ ] **M6.4 多部位联动**　根部与多个活动分支共享一套网格。可同时作不同动作，受损一侧独立退让。跨根的选取、通行、机器、实物吸附、保存和联机保持一致。分开记录独立数学验证、画面演示与可操作结构。
- [ ] **M6.4a 动作质感**　连续镜头验收[全体近根发力与广域待机](docs/archive/reports/flex-root-motion.md)。曲线、重量、错拍、重心与头部配合都要自然。覆盖低位动作、意图接手与回收。后续已合入 [PR #63](https://github.com/resetsai/wither-storm-neoforge/pull/63)（`cce38a4`，视觉探针/眼部 ROI 断言与 `StormAshView` 超时自检）及 `ARM-NOTCH-01` / [决策 013](docs/decisions/0013-arm-kinematics-and-c1-skinning.md)（[PR #72](https://github.com/resetsai/wither-storm-neoforge/pull/72) `274f2f0`，`CoupledCurvatureSolver` 与 C¹ Hermite 触手蒙皮）；本地 RTX 4070 L3 终审与完整低位动作/意图接手仍待闭合。
  - [身体重心与反作用](docs/archive/reports/flex-storm-body.md)、[十三臂根部](docs/archive/reports/flex-root-motion.md)和[下颌与牙缝](docs/archive/reports/flex-storm-teeth.md)已进入同一动作时钟。
  - 用[十分钟待机采样与连续镜头](docs/archive/reports/flex-attention.md)检查三头独立转动、领视、迟滞、停顿和收势。左右大臂从根部下探，腹臂和内臂也须有空间幅度。排除长时间僵持、简单同步循环和中段突折。待机不交错，攻击可达域允许重叠。
  - 按[颌轴和牙列复查](docs/archive/reports/flex-jaw-pose.md)逐一检查三头。保留侧头清楚的开合与独立转向，避免眼线穿躯干、扫邻头和后脑嵌肩。大幅上仰时复核张颌余量。下颌从后根打开，白牙保持方形，闭合有止点，张开没有跨越空气的黑条。侧头结果不能代替中头。
  - [牵引光](docs/rendering/flex-storm-light.md)从真实眼缘分层过渡至白粉亮芯，保留紫红半透明中层、纵向流光和能读出范围的宽锥。用近眼、地面和三头远景同时校验。光锥、遮挡、受力与失能都要能追溯到同一眼面。
- [ ] **M6.4b 后续任务算法**　按[决策 008](docs/decisions/0008-motion-and-reach.md)保留重叠攻击范围与共享目标。分别验收调度、动态防交错、真实碰撞响应和物料归属。待机避让限于表演。
- [ ] **M6.5 全尺寸集成**　目标约 3,000 格为整体静态总高。接入经授权的模型数据、区域和锚点。先测稀疏索引和按需加载，再验真实空腔、局部细节、远景、行为、分区联动、多玩家和故障恢复。保留 M5.2 的停止扩张条件，不能从高度试验柱推断全尺寸可用。
  - 已验证[原稿维度](docs/archive/reports/flex-original-world.md)、[实际尺寸](docs/archive/reports/flex-storm-scale.md)、[空间查询](docs/archive/reports/flex-storm-spatial.md)和[区块与性能基线](docs/archive/reports/flex-render-cost.md)。[变形页视锥剔除](docs/archive/reports/flex-storm-frustum.md)已完成首轮几何验证。已验证[静止下颌切片](docs/archive/reports/flex-storm-scars.md)中走进爆坑、补回后重新挡路及失去原格确认后取消支撑。极端卡顿有纠正，活动颌连续丢帧仍能脱落。全身动态承载、跨切片、多人和未知形状须另验。
  - 按[决策 010](docs/decisions/0010-pack-lighting.md)，已在实验光影包与 MakeUp 9.6b 上验证[地面、屋顶及穿孔投影](docs/rendering/flex-storm-shadow.md)，继续验收运动轮廓、包内受光及[牵引光线](docs/rendering/flex-storm-light.md)局部补光。关闭光影包不改原版受光，始终不接管天空、雾、天气和用户配置。Sodium 与 Iris 用最新版 1.21.1 兼容组合做近景、远裁剪、深度与开关包对照。

  - [x] **M6.5a 全身原格渲染（#4）**　不论距离，以真实体素逐面确定轮廓、材料、空隙、共享角点和变形权重。先以单独可选的 `EXACT` 在实际客户端验证。当前 `OVERVIEW`、`STANDARD`、`FINE` 仅作过渡和回退。按页缓存、保守剔除和同材平片压缩需对照逐格基准，不能抹掉孔洞、边界、遮蔽或动作差异。相同姿态分别核验自研路径、Sodium、Iris 关包和开包，记录首烘、活跃页、帧时、上传字节、内存、热切换与设备。以 RTX 4070 Laptop 8GB 为验收目标，软件光栅结果单独列出。
    - [逐格表面](docs/rendering/flex-storm-exact.md)已按原稿复核 44,712,048 个单位面。[可选渲染器](docs/rendering/flex-exact-renderer.md)已在软件光栅与 **RTX 4070 Laptop 8GB** 完成全项闭环：按 `owner` 合并源缓冲池 + 单次 2D 派发 + 16 槽单连续 VBO `glMultiDrawElementsIndirect` + 3-Pass 并行保序剔除 + `Reach.classify` / `rigidOwner` 延迟读取；四路不限帧矩阵（`1280×720 view=12 vsync=false cap=260`）：原生 `bind` **309.83 FPS**（改后 P50 `3.193 ms` 持平）、Sodium 0.8.15 **296.11 FPS**、Iris 1.8.14-beta.1 关包 **310.56 FPS**、MakeUp Ultra Fast 9.6b 开包 **112.35 FPS**（改后 `107.33 FPS` / `live 107.61 FPS`，显存峰值 `2,481 / 8,188 MiB`，已记录性能落差根因并明确不做包专属适配）；修复了 MakeUp TAA 抖动漏面、远景 `z=7800` 对数深度 Z-fighting（`207.2 → 26.1` 格/D24 刻度，上躯干亮紫穿墙像素 `7 → 0`、`farGap()` 消除 FP32 抵消）并添加刚性贪心合面 `1/128` 格切向保守外扩；完成 RTX 4070 **热切换（开包 `112 FPS` → 关包 `326 FPS` → 再开包 `108 FPS`）与第 2 臂 3×3×3 实时开孔/复原**（`holes=27/0`，`emitted=61/0`，`OwnerPool` 原地更新无回退）；回读 `pass=0` 21/21 `peak=0.0`、`pass=1` 21/21 `peak=1.83e-4`、`pass=2` 近颌 7/7 `peak=0.0`，`STORM_EXACT_CLOSED sourceBytes=0`，`LEAK_COUNT=0`。默认画质仍保持 `STANDARD`；其他第三方光影包及高分辨率不在本轮闭环范围。
  - [ ] **M6.5b 主世界与本体往返（[交互 #7](https://github.com/resetsai/wither-storm-neoforge/issues/7)）**　用同一玩家在 1∶1 的原稿上连续完成下列路线。记录服务端与客户端相同的原格、姿态、库存和实体身份。不得用跨维传送、复制实体或隐形踏板掩盖接缝。
    1. 从主世界踏上运动触手，走过弯段和臂根、搭梯进入躯干，再跳回原世界。用[下颌随动和跳离](docs/archive/reports/flex-storm-ride.md)和[第 2 臂开孔与承托](docs/archive/reports/flex-storm-nearby.md)作局部对照。按[区块成本](docs/archive/reports/flex-chunk-cost.md)复测冷启动、跨列、共享、远离与释放，另验高延迟、移动中脚下开孔、补回后重新挡路。 已实测[连续两次切换支撑区](docs/archive/reports/flex-storm-handoff.md)后保留同一原格与 5 件物品，[隔离前沿骑手队列与冷却表驱逐](docs/archive/reports/flex-storm-lease-handoff.md)已在 RTX 4070 实机通过连续交接，[全身跨运动组连续接缝](docs/archive/reports/flex-native-cell.md#全身连续性黑名单能力化与原格交互升级阶段-a--b--b1b9-与审计修复)已通过臂根接躯干与侧颌铰链隔离 GameTest；已补齐 1∶1 本体梯子攀爬（`StormFloor.ladder` 接入 `FlexBodies.ladder`）、跨臂根连续接缝观察票据顺延（`StormLandingLease.Watch` 记录当前锚点属主组并通过 `StormRig.joinedMask` 放行连续臂根/触手根接缝、保持 `24/6` 格距离、原列集合、`1200` 刻时限与侧颌铰链硬拒绝），以及运动中脚下开孔/补回/跳离空气的 GameTest 闭环（**374/374**）。已按跨模型红队审计加固无悬停连续走查探针与门禁（`PerfM65b1Walkthrough` 改为末端连续多刻 `onGround`+误差校验、连续 `≥3` 格梯子局部坐标测爬升、客户端真实转向按键消除阶段间 `hover`/传送并强制校验 `STORM_LEASE_MOVE`）；另已通过 [PR #77](https://github.com/resetsai/wither-storm-neoforge/pull/77)（`5a92852`）修复 `StormRideTests.walkingPastDamage` 3×3 区块就绪竞态；因仍待重跑云端无头走查归档，且跨列、多人共享、客户端高延迟与 RTX 4070 实机复核尚未闭环，**本小项（M6.5b 第 1 条）暂未宣告完成**，父项 M6.5b 仍保留空框 `[ ]`。
    2. 从外壁挖到内腔，摆放箱子、红石、漏斗与跨边界多方块机器。两人操作同一箱，变形中运货，停机重开保持物品总量和邻接。复测遮挡、超距、权限与原版持物限制。 第 2 臂已完成[放置原格木桶、开桶、存入 17 个圆石、卸载重载并原数取回](docs/archive/reports/flex-native-cell.md)的单人局部试验；后续已补齐[B1–B9 完整原格交互（含配对双箱 54 格共享菜单、局部变形双箱渲染、`1..8` 格原子放置与逆序回滚、通用方块实体跨维菜单代理、动态方块实体仿射 BER 代理、`overhang` 超格碰撞、原版潜行/交互分流及审计重构）](docs/archive/reports/flex-native-cell.md#全身连续性黑名单能力化与原格交互升级阶段-a--b--b1b9-与审计修复)（**372/372** GameTest），并在 RTX 4070（`-PnoMouseGrab=true`）通过[单箱冷重开 `check_storm_chest.py`、工作台/潜影盒/橡木栅栏/双格门、双箱合并 `double=true` 及双客户端 TCP 回环（`Dev` + `FlexGuest`）联机验收](docs/archive/reports/flex-native-cell.md#rtx-4070-11-客户端实机验收-pnomousegrabtrue)；同时已获服主批准在云机软件光栅（Mesa `llvmpipe`）下完成[独立离线局域网专用服（`-Pflex runServer`）双客户端联机、弯折共开取物与冷重开持久性闭环验收](docs/archive/reports/flex-native-cell.md#rtx-4070-11-客户端实机验收-pnomousegrabtrue)（`srv1=0 srv2=0 dev=0 guest=0`），**本小项（M6.5b 第 2 条）已完成**；因第 1、3、4 条仍待各自 1∶1 连续与多人测量证据，父项 M6.5b 仍诚实保留空框 `[ ]`。
    3. 玩家、原版实体和模组实体走通用接触。分别验收[主世界访客与原格居民](docs/archive/reports/flex-mobile-authority.md)的支撑、寻路、农田、工作站、库存和交易。能站稳不足以证明 AI 能读写方块。禁止按生物注册名补写种地等专用行为。 已补齐猪、村民、物品在运动第 2 臂上零实体分类随动、跨切片与挖空失撑的 GameTest；原格居民仍独立在 `body_v1` 内运行原生 AI。
    4. 对比无人、单人、多人远隔和高速跨区。记录主世界与原稿维度各自的活动区块、票据释放、每刻成本、纠正次数和网络开销。冷区状态未知时不得按空气放行操作。 已将 `StormWorkset.CAP` 从 `4` 扩展至 `16` 并补齐 0 人基线、冷区未加载拒绝、5 处远隔窗口并存及空闲 `TTL=40` 释放零区块残留的 GameTest 验收；仍待 1∶1 客户端与独立专用服多人实机测量。

## 环流视觉 v3（M6.3 方块环美学与真实互动闭环）

本节跟踪环绕凋零风暴躯干的实体方块环（Ring-Flow）视觉重构、守恒原语与实机玩法联调闭环。Phase A–D 已通过 PR #40（`e1e89f2`）合入 `main`，后续按 R0–R4 分阶段打通生产接线。不可变美术标杆以[环流视觉 v3 基线](docs/rendering/ring-visual-baseline-v3.md)、[决策 010（原版光影与雾效）](docs/decisions/0010-pack-lighting.md)与[决策 012（敲落取代抓取）](docs/decisions/0012-ring-knockdown-replaces-grab.md)为准，完整开发计划与验收数据见[开发计划](docs/rendering/ring-visual-v3-plan.md)和[Phase D 验收报告](docs/archive/reports/ring-visual-v3-phase-d-report.md)。

- [x] **Phase A · 五层阶梯几何与开普勒轨道动力学**　在 `FlowPath` / `FlowRenderer` 实现 5 层错落阶梯环（3–5 组潮汐弧段、25°–40° 前视暗窗）、19.6° 对角倾角与 ±1.5° 进动、差速开普勒旋转与分层引力滞后，以及前 60% 拔地段严格零翻滚的入环轨迹；在 1∶1 全身原格尺幅（`-Dwitherstorm.detail=EXACT`）收紧环径至 `radius=1820` 贴合上躯干，并按 `scaleBoost` 保持 1∶1 三维厚度与 1∶32 前视净空（`clearance=16.3993 >= 15.9`，[Run #52961861466](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52961861466)）。
- [x] **Phase B · 三段式同化色阶、战局专属品红与 8192 守恒上限**　维持 `FlowPacket.LIMIT == 8192`（冷包 `219,620 B`，稳态增量 `60 B`）与 2 字节视觉元数据开销；外环 L4–L5 保留 `47.65%` 原生地形色斑，内环 L1–L2 过渡至可辨识的深黑曜紫（`0x24163D` / `0x7050A4`）；严格遵守原版天光与距离雾效（零 `setupNoFog()`、零矢量辅助线），高饱和品红（`RGB(235, 58, 224)`）仅限 `DEBRIS_EJECT`、`REPAIR_DIRECT`、`REPAIR_RECALL` 战局状态。
- [x] **Phase C · 实体敲落、玻璃衬里防抖与超限碎屑守恒原语**　按[决策 012](docs/decisions/0012-ring-knockdown-replaces-grab.md)在 `StageSupply` / `StormReserve` / `WoundFront` / `TissueRepair` 实现环中实块敲落（继承切向速度、冷区块与事件取消零丢块、`gameTime` 60–100 tick 防重吸、总量零差错）、喉口玻璃衬里 `0.5` 格悬停防抖与原生/碎屑双桶分流、以及超限碎屑 `0.3×` 哑光缩放与 `20 tick` 安全退场原语（游戏侧近战/弹射物/TNT 命中事件接管、`CarryNet` 徒手抓取退役与全身修复调度留待下方 M6.3 联调）。
- [x] **Phase D · 活体风暴实拍、同机位对照与云端自动化门禁**　将 1∶1 `EXACT` 与 1∶32 实拍脚本全部切换为活体 `/flex storm idle` + `/flex storm pull`（三头独立转动、13 条触手穿环摆动、三道斜向牵引光束表演、无底部龙卷风；`/ringv3 seed` 验收四光影与 1∶1 环流视觉，真实 `TendrilCut -> StageSupply` 授信入账由 Dedicated GameTest 验收）；归档 1∶1 `EXACT` / 1∶32 四光影实拍、轨道视频与 `main @ 6094089` 同机位 Before/After 对照，协议升至 `flow3`。
### 环流完全体收口路线图（R0–R4）

截至 `main @ 5b3007a`，**R1**（玩家敲落与防复吸、`CarryNet` 退役）、**R2**（零 `/ringv3 seed` 真实地形持续喂料与环容动态驱动）与 **R3**（全身伤口队列、`"flow4"` 活体修复弧、双通道 `FeedThrottle`、玻璃衬里 `MODE_DEFLECT` 与拆玻璃全量愈合）均已合入主线并通过全量 Dedicated GameTests（501/501，含 `BodyTissueHarvestTests` 新增 3 项全身原料身份采集测试）与 1∶1 `EXACT` 云端客户端实流实拍（[Run #53262798195](https://github.com/resetsai/wither-storm-neoforge/actions/runs/53262798195)）；当前仅剩 **R0**（本地 RTX 4070 真机光影终审）与 **R4**（13 条触手穿环扰流与独立专用服多人压测）待闭合。后续继续严格按“单 PR 单议题、依赖自底向上”的顺序推进：

- [ ] **R0 · RTX 4070 真机光影终审**（前置：无，可随时执行）
  - **范围**：在本地 RTX 4070 补录原生、Sodium、Iris 关包及 Iris + MakeUp 9.6b 开包下的 1∶1 `EXACT` 环体与 `StormShadow` 黄昏阴影实机对照（补齐云端 Mesa `llvmpipe` 软件光栅盲区）。
  - **验收门禁**：开包/关包无阴影断层、近雾融合（`fogEnd < 96.0f`）无穿帮、帧率相对 M6.5a 基线无回退；归档报告与同机位截图。
- [x] **R1 · 玩家敲落闭环与防复吸接线**（已通过 [PR #51](https://github.com/resetsai/wither-storm-neoforge/pull/51) `74233f3` 合入 `main`，两轮红队审计清零，Cloud CI [Run #52987220506](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52987220506) Base `12/12` + Flex `383/383` 全绿）
  - **范围**：接入玩家近战、弹射物与 TNT 爆炸命中事件至 `StageSupply.knockdown` / `knockdownExplosion`（经 `FlowReplica.hit` 与服务端复算校验）；在 `StormBeam` / 牵引吸附入口接入 `StageSupply.isEntityProtectedFromSuction`（校验 `witherstorm_knockdown_protect_until` NBT）；按[决策 012](docs/decisions/0012-ring-knockdown-replaces-grab.md)退役 `CarryNet` / `CarryOverlay` 旧徒手抓取通道（[决策 006](docs/decisions/0006-interception.md)保留为不可变历史记录，不修改原文件）。
  - **涉及模块**：`FlexEvents`、`FlexInput`、`StormWork`、`StormBeam`、`StageHand`、`CarryNet`、`CarryOverlay`、`CarryRack`、`StageSupply`。
  - **验收门禁**：1∶1 实机射箭/近战/TNT 击落环块，掉落物继承切向速度、60–100 刻内不被复吸、冷区块与事件拦截均保持总量 `delta=0`。
- [x] **R2 · 真实地形供料与环容动态驱动**（前置：**M6.2 眼部牵引光束整片拆取**；`R2-A` 已通过 [PR #64](https://github.com/resetsai/wither-storm-neoforge/pull/64) `7f20ee2`、Cloud CI [Run #53089170621](https://github.com/resetsai/wither-storm-neoforge/actions/runs/53089170621) 合入 `main`；`R2-B` 已通过 [PR #65](https://github.com/resetsai/wither-storm-neoforge/pull/65) `b7f1a53`、Cloud CI [Run #53101338583](https://github.com/resetsai/wither-storm-neoforge/actions/runs/53101338583) Base `12/12` + Flex `405/405` 合入 `main`；零 `/ringv3 seed` 1∶1 `EXACT` 实流实拍已通过 [Run #53105086159](https://github.com/resetsai/wither-storm-neoforge/actions/runs/53105086159) 并归档于[R2 真实地形实流实拍报告](docs/archive/reports/ring-r2-real-terrain-report.md)，详参[M6.2→R2 深度调研与分阶段规划](docs/guides/m62-r2-beam-lift-and-ring-feed-plan.md)）
  - **范围**：`R2-A` 修复 `FlowBroadcast` 同刻两步增量 `removed + added` 替换（`DELTA_REPLACE_THRESHOLD=256`）、新增 `RingCapacity` 动态环容驱动（`MAX_CAPACITY=8064`、`SHRED_HEADROOM=128`）与 `StageSupply` 超限主动驱逐/双桶分流（`RingCapacityBroadcastTests` 9 项 GameTest）；`R2-B` 新增 `FeedThrottle` 单刻扣款/落盘预算节流并接入 `StormWork` / `StormBeam` / `StormLift`，经 `RealTerrainRingFeedTests` 验收零 `/ringv3 seed` 真实地形拆取 → 前 60% 零翻滚入环 → 客户端同步 → 敲落防复吸 → 超限碎屑入仓 → 冷重载 `delta=0`。
  - **涉及模块**：`StormLift`、`StormBeam`、`TendrilCut`、`FeedThrottle`、`StormWork`、`RingCapacity`、`FlowBroadcast`、`StageSupply`、`StormReserve`。
  - **验收门禁**：脱离 `/ringv3 seed`，纯靠授权牵引拆取自然形成 1∶1 环流并归档实流实拍；拆取 → 入环 → 敲落防复吸 → 超限入仓 → 冷重载全链路对账 `delta=0`。
- [x] **R3 · 全身伤口队列与环体自愈派单**（分段实现已通过 `R3-1` [PR #73](https://github.com/resetsai/wither-storm-neoforge/pull/73) `2f9fcc1`、`R3-2` [PR #75](https://github.com/resetsai/wither-storm-neoforge/pull/75) `cdd2dd7`、`R3-3` [PR #76](https://github.com/resetsai/wither-storm-neoforge/pull/76) `6283c4a`、`R3-4` [PR #79](https://github.com/resetsai/wither-storm-neoforge/pull/79) `193aba7`、`R3-5` [PR #81](https://github.com/resetsai/wither-storm-neoforge/pull/81) `5b3007a` 合入 `main`，并经 [PR #83](https://github.com/resetsai/wither-storm-neoforge/pull/83) 补齐 `body_v1` 全身原料身份持久化/采集落盘及 13 项跨模型红队审计加固，全量 501/501 Dedicated GameTests 全绿；零 `/ringv3 seed` 1∶1 `EXACT` 云端实流实拍已通过 [Run #53262798195](https://github.com/resetsai/wither-storm-neoforge/actions/runs/53262798195) 与加固版 `tools/check_r3_repair.py` 机械校验 `R3_REPAIR_CHECK_OK` 并归档于[R3 全身自愈实拍报告](docs/archive/reports/ring-r3-full-body-repair-report.md)，详参[R3 全身修复方案](docs/guides/r3-full-body-repair-plan.md)）
  - **范围**：`R3-1` 建立全身原稿伤口账本、缺口队列与 `"scar1"` 流式同步（`BodyWounds`、`WoundQueue`、`StormDamageStore`、`StormHoleMask`、`OwnerPool` 增量重打包）；`R3-2` 实现同化原语、精准采集归还原方块/安全 NBT 与玻璃衬里检验（`StageSupplyRecord`、`ThroatRouter`、`RingPalette`、`TissueHarvest`、`TissueRepair`、`TissueIdentityTests`、`AssimilationLiningTests`）；`R3-3` 升级 `"flow4"` 协议与活体修复抛物线/战局品红火花（`RepairArc`、`FlowSparks`、`Flow4RepairArcTests`）；`R3-4` 接入 `RepairDispatch` 自动派单、`Format-2` 账本、双通道 `FeedThrottle`、`GrowthChunk.confirmBatch` 与 `MODE_DEFLECT` 偏转弹回防误敲落；`R3-5` 补齐 `BodyConnectivity`、主世界 3D 目标投影缓存与 `R3FullBodyRepairE2ETests` 端到端闭环；[PR #83](https://github.com/resetsai/wither-storm-neoforge/pull/83) 补齐 `StormDamageStore` Format-2 原料身份映射、`BodyTissueHarvest`、`StormNativeAction` 精准采集落盘及 `BodyTissueHarvestTests`。
  - **涉及模块**：`BodyWounds`、`WoundQueue`、`StormDamageStore`、`StormHoleMask`、`BodyTissueHarvest`、`StormNativeAction`、`StageSupplyRecord`、`ThroatRouter`、`RingPalette`、`TissueHarvest`、`TissueRepair`、`RepairArc`、`FlowSparks`、`RepairDispatch`、`FeedThrottle`、`GrowthChunk`、`BodyConnectivity`、`StageSupply`、`StormWork`。
  - **验收门禁**：1∶1 `EXACT` 零 `/ringv3 seed` 实拍（[`tools/recipes/r3-5-full-body-repair-exact.txt`](tools/recipes/r3-5-full-body-repair-exact.txt) + 加固版 [`tools/check_r3_repair.py`](tools/check_r3_repair.py)）已验证 7 波 63 格真实 `oak_log` 供料 → 静止原版 TNT 在 `(1,-585,998)` 炸出 35 格真实爆坑（服务端 `R35_TNT_CRATER_CONFIRMED`）→ 玻璃衬里先于首批到达触发 `MODE_DEFLECT` 偏转弹回（`pre_glass=0, during_glass=0, deflected=4`）→ 拆玻璃后 100% 愈合（`post_glass=35`, 服务端 `STORM_SUPPORT_SCAN holes=0` & 客户端 `STORM_SCAR_VIEW holes=0`, `R35_TOOTH_HEALED`, `finalLeases=0`, 76 次服务端权威采样 `Delta=0`）；精准采集取回原方块与安全 NBT 由 `TissueIdentityTests`（FlexRig）与 `BodyTissueHarvestTests`（`body_v1` 全身修复路径）双轨锁死（1∶1 全体积常规玩家采掘留待 `M6.2a`，玻璃主世界覆层留待 `M6.3b`）。
- [ ] **R4 · 触手穿环扰流与多人专用服压测**（前置：**M6.4 多部位联动** + **M6.5b 多人远隔窗口**）
  - **范围**：在 `FlowPath` 接入 13 条活动触手穿环时的局部斥力/扰流偏移；在独立专用服 + 双客户端环境下完成 `flow4` 同步带宽、远近切换、高延迟击落防重放及 8,192 满载压测。
  - **涉及模块**：`FlowPath`、`FlowBroadcast`、`StormWork`、专用服压测脚本。
  - **验收门禁**：触手穿环无硬穿模；双客户端与专用服长时运行零丢块、零错包，服务端/客户端 P95 满足 M5.2 预算。

## 本体动作、光束与材质质感演进路线图（V1a–V4，弹性阶段制）

本节正式集成 M6.4a 本体视觉与动作优化路线，聚焦四大《故事模式》视觉支柱（体素触手重量感与鞭浪、牵引光束戏剧节奏、黑曜石暗黑层次与洋红眼色、以及可选的本体周边灰烬微粒）。完整视觉标杆、6 机位（5 主机位 + 1 灰烬近景机位）同机位回归剧本、Gemini 4 Neon 单写主控 + 并行只读子代理协作规范与动态调整触发器见[本体视觉与动作演进计划](docs/rendering/storm-motion-visual-plan.md)。全程遵守[决策 007](docs/decisions/0007-authored-model.md)（`models/storm-v1` 原稿 100% 锁定）、[决策 008](docs/decisions/0008-motion-and-reach.md)与[决策 010](docs/decisions/0010-pack-lighting.md)（**绝不接管天空、雾、天气或用户配置**），不推翻双站 `nlerp` 蒙皮公式与 GPU 3-Pass 剔除架构，**完全不触碰环流（R0–R4）与方解石平台**。各阶段按“前置探针 → 最小切口 → 双轨门禁 → 实拍复盘动态调整”单 PR 推进，合入前统一对接最新 `main`：

- [x] **V1a · 中颌蒙皮台阶修复**（已合入 `#53` / `2055d90`；云端机位 4 `EXACT` 实拍验证无台阶）
  - **范围**：在 `CentralJaw.java:45-57`（`y < LOW` 分支位于 L79+）加入 4 格三次 smoothstep 过渡，消除 `y=-152, z=-126` 处硬跳变；不动 `storm-v1-jaw.json`，与触手运动学零耦合。
  - **验收门禁**：`StormHeadTests`、`tools/check_storm_heads.py`、`tools/check_storm_spatial.py` 全绿，机位 4 近颌 `EXACT` 实拍平滑无台阶。
- [x] **V1b · 腹部 6 触手解冻与触手避让/平行传输校准**（已合入 `#54` / `9d646d1` + `#61` / `19234f6`；`check_storm_arms --strict --lanes` `folded=0 narrow=0 witnesses=0`，MHI `13.58%`，触发器 1B 不触发）
  - **范围**：压低 `ArmRoam.java` 静态方位覆盖、提升 `StormScore.java` `G4–G9` 增益、缩短 `StormFrame.java:68` 根部过渡除数至 `.07`；`#61` 移除 `StormFrame.java:119` 残留 `previous.slerp(rotation, .50)` 恢复 `group >= 4` 未约束平行传输参考，并收紧 `ArmLanes.java:19` `case 5` 避让平面消除 `SWEEP/24@88` 5/6 号触手重叠（`ArmPath.java` 与 `StormBody.java` 零改动）。
  - **验收门禁**：`tools/check_storm_arms.py --strict --lanes` 零撕裂/零自交、`StormHeadTests` 与离线门禁全绿，机位 2 & 3 活体 `EXACT` 实拍与 MHI 热力图确认自然摆动且无尖锐 V 型折痕。
- [x] **V2 · 牵引光束与 `BITE` 生命周期对齐《故事模式》**（已合入 `#55` / `2774762`；云端机位 1/4/5 实拍验证 `Pull_Lock` 爆发与 `IDLE`/`BITE`/`HURT` 零穿帮，触发器 2A 不触发）
  - **范围**：在客户端 `StormLightView.java:238-246` 实施门控，使待机/蓄力/`BITE`/`HURT` 不显示光锥、仅 `PULL`/`SWEEP` 锁束期全功率爆发；因 `StormDraft.java:224` 直接调用 `StormLightShape.sample(..., true)`，门控完全收口于客户端，不动服务端权威与网络协议。
  - **验收门禁**：`StormAimTests` / `StormBarrierTests` 零回归，机位 1、4、5 实拍覆盖 `IDLE` / `PULL` 蓄力与锁束 / `BITE` 峰值（`t=65..74`）/ `HURT` 且咬合与受击期零光束穿帮。
- [x] **V3 · 暗黑黑曜石材质光影与洋红眼色双路径统一**（已合入 `#56` / `9a37a9b` + `#61` / `19234f6`；云端昼夜三时段实拍验证暗紫边缘光可读且无青绿偏色，触发器 3A 不触发）
  - **范围**：同步校准 `storm_body.fsh`（原生 `pass=0`，含 `#61` L41 近景图集主光统一）、`StormBodyCompat.java`（`pass=1` 768 项烘焙顶点色查表，无视角输入故仅 `pass=0` 含暗紫 `rim` 边缘光）、`StormExactRenderer.java` 与 `storm_unpack.glsl`，压低偏灰紫底色并将眼充能统一为纯正洋红/紫光。
  - **验收门禁**：机位 1、4、5 云端 `EXACT` 实拍无死黑无青绿眼色且白牙紫缝清晰；`exactVerify=true` 21/21 回读与硬件帧率验收列为下方 L3 补测项。
- [x] **V4 · 本体周边灰烬/暗紫微粒点缀（可选轻量 PR）**（已合入 `#58` / `c71db58` + `#61` / `19234f6`；云端全尺寸 `EXACT` 实拍验证灰烬微尘可见且 ADR 010 零侵入）
  - **范围**：新增客户端粒子发射器 `StormAshView.java`（按 `max(288, 2800/divisor)` 适配全尺寸风暴），**100% 遵守[决策 010](docs/decisions/0010-pack-lighting.md)，零天空/零雾/零天气干预**。
  - **验收门禁**：云端 `EXACT` 6 机位（5 主机位 + 1 灰烬近景机位）17 帧（Run `53019892861`，采自字节等价 `18dce17`）与全量 `Dedicated GameTests`（Run `53021113551` 跑于字节等价 `952fb62`；Run `53022423984` / `53024535754` 跑于 PR #52，Base 12/12 + Flex 388/388）已闭环通过。
- [ ] **L3 硬件补测（延后）**：本地 RTX 4070 四路光影帧率终审（原生 / Sodium / Iris 关包 / Iris + MakeUp 9.6b）与 `exactVerify=true` 21/21 实机回读，待本地 GPU 恢复后按 M6.5a 同口径补测闭合。

## 交接规则

在 Issue 和 PR 中沿用以上编号。更改架构时保留决策原因、替代方案、验证办法和被取代的旧规则。完成一个条目时用相对路径或提交链接附上证据，更新本页顶部的下一项及 README 的可玩范围。没有仓库写权限时，仍可在本地提交和验证，待核实正确远程后再同步。
