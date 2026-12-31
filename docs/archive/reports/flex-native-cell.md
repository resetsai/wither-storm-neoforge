# 在主世界操作原格附着物

这是 #7 的 1∶1 近身原型。先用 [真实承托申请](flex-storm-nearby.md) 取得第 2 臂材料片，再以创造管理员主手右键点击。只认原版默认组件的石头、木桶与单箱，不能覆盖原稿、已有设备、已挖开的伤口或未核实空格。贴在所选原面外侧，桶口朝外。空手右键已核验的木桶或单箱才允许打开。双箱、未知方块实体和整机安装没有在本次放开。创造模式保留手中用于放置的原版方块。

- 两端共用工程臂的三角形拾取方法。服务端独立验射程、姿态、源位置、最近轮廓、所选材料和表面朝向，再查主世界方块与实体遮挡。原稿体积额外挡住来自另一部位的点击。保守拒绝经过原稿缺口的部分视线。新格 8 个角归入唯一受支持运动组，并做同一套四面体正向检查。
- 只向已加载的 `body_v1` 写一格。保留双世界权限、`VolumeActionEvent`、原版放置快照和 NeoForge 放置事件。取消时仅撤销仍与本次写入一致的未改动方块，不清除被换入或写入物品的容器。写入后重新核对其余真实格和区块对象。此次没有跨崩溃事务保证。
- 承托包仅加已验证 `BlockState`，不给客户端发送容器 NBT。打开后通过原版 `ChestMenu` 的 27 格实例直接操作同一只 `BarrelBlockEntity`，不新建交换库存。每次维持菜单重新验证身份、姿态、可达和权限，不全局修改菜单距离。原版 OPEN 翻转会当刻使承托片失效，菜单只在同一已加载区块、同一桶实例、其余实格完全一致时允许这一次过渡。
- 动态姿态、跨切片、动作遮挡和多人同时开关仍需单独验证。当前对新格在世界中的包围盒做保守相交检查，转弯或斜置时相邻面也可能导致拒绝。单纯的 FULL 证据不包含机器、随机刻或漏斗持续运行。

## 验收

独立新世界，使用 [演示命令](../logs/flex-native-cell.txt) 与 `-Pflex -Pshowcase`。原点 (1000,480,160)，朝 (-949,-334,245) 顶面投射，预期真实存储位置 (-949,-333,245)。开发脚本用游戏的右键输入及原版菜单快捷转移，`/stormnative status` 仅查本地已加载区块与玩家槽数。

第一轮虽然曾收到 `menu=OptionalInt[1]`，但开桶时的状态翻转令该菜单过早被关掉，17 个圆石仍在玩家身上。修正后第二轮对照如下。

| 服务端刻 | 动作 | 桶内圆石 | 玩家圆石 | 光标 |
| ---: | --- | ---: | ---: | ---: |
| 817 | 首次放置事件取消 | 空气 | 0 | 0 |
| 824、862 | 重试，成功放置空桶 | 0 | 0 | 0 |
| 934 | 右键原生菜单可用 | 0 | 17 | 0 |
| 955 | 快速移入 | 17 | 0 | 0 |
| 983 | 关闭菜单 | 17 | 0 | 0 |
| 1122 | 撤票，目标列已卸载 | 未读取 | 0 | 0 |
| 1230 | 重新申请后读回 | 17 | 0 | 0 |
| 1270 | 重新右键 | 17 | 0 | 0 |
| 1291 | 快速取回 | 0 | 17 | 0 |

原格变动时出现 `STORM_SCAR_UNSUPPORTED`，表示全身原稿差量只负责缺口。木桶属于局部已验证附着物，由独立的 `STORM_FIXTURES cells=1 faces=5` 呈现。离开承托区域后没有全图的机器显示能力。这里只证明原稿区块卸载和重载之间同一真实物料保持 17 件，未断言服务器崩溃重开时也能跨玩家数据和区块文件原子交接。

### 固定区与未核实实体对照

首次合并到定向 GT 时，`StormFixtureTests.resolveRealState` 暴露出旧下颌固定区也意外接受了木桶状态。保留该负例，只有携带明确近身地址且实区范围相符的读取才可解释木桶外形。当前端只能获得形状时没有任何菜单权。服务器还必须验证原稿本来是空气、当前实格为木桶、真实方块实体存在、与所在区块和状态一致。原稿被未知机器覆盖时仍拒绝。追加的 `StormPatchTests` 核对单格遮挡顺序、撤去后的新首碰、旧版本请求失效，以及跨负坐标的 256 种申请位置。

## 单箱的真实命中与冷重开

真实材料片只接受原版单箱。服务端按原始状态、实体的精确类型、所在区块、位置和实例核对。没有把箱子当满格，实测顶面命中高度为 14/16。水浸、陷阱箱、双箱组件、未知存储和未核实实体都保守拒绝。放置及打开前还要排除四邻的原版箱体与原稿维度中的开盖阻挡，操作中仍重验。任何客户端图样、体积或命中位置都不能代替菜单授权。

当前渲染使用资源包实际的原版单箱模型与箱子图集，将箱底、上盖和锁的局部角点送进同一组原稿变形。客户端只接收方块状态。物品栏由服务端对该操作人开放的原版菜单同步，其他观看者不接收容器库存。当前模型展示合盖状态，未同步开箱动画，也没有加入双箱、未知机器或运行中的物流装置。

定向 GameTest 19 项通过。新增测试使用真实箱子核对上表面、当前身份、盖顶石块阻挡、相邻箱和不支持的状态。旧下颌试验区不接收容器。

### 临时档复测

1. 把 [首次放置脚本](../logs/flex-native-chest-save.txt) 作为本项目隔离演示目录的 `director.txt`，以 `./gradlew --offline -Pflex -Pshowcase runClient -x downloadAssets` 新建专用临时世界。确认日志中 `[showcase] creating Showcase-…` 的新档编号，正常退服保存。
2. 换用 [重新进入脚本](../logs/flex-native-chest-reopen.txt)，同一命令增加 `-PshowcaseReopen=<本次临时档编号>`，不含 `Showcase-` 前缀。只使用自己刚创建的那一档。脚本会改动测试场景，不适用于已有游戏档。
3. 执行 `python3 tools/check_storm_chest.py <首次日志> <重新进入日志>` 核对单档身份、事件取消、实际阻挡、一次打开、光标、数量和正常保存。该工具验证物料和操作，不判断画面。

在 21.1.269 的一次性集成档，第一次放置被事件取消，第 1343 刻目标仍为空。第 1348 刻在原稿 (−949,−333,245) 放入朝北、非水浸的单箱。在箱盖上方放实心石块并尝试从侧面打开，服务端拒绝。撤掉石块后第 1516 刻实际打开，1549 刻箱内 0、玩家 17，1577 刻箱内 17、玩家 0，1604 刻关菜单仍是 17。原稿卸载后正常退出。

另一客户端进程重开同档，第 3779 刻未开菜单已读回原格同一状态与 17 件圆石。3816 刻再次打开，3864 刻箱内 0、玩家 17，3888 刻关菜单仍为 17，所有观测光标均为 0。该证据只覆盖正常冷重开和真实容器，不承诺系统崩溃时玩家文件和区块的原子性。

### 画面问题和物理问题分开验收

首次运行的 STANDARD 粗表皮遮住了新放的箱子。另一个隔离副本缺少本项目的计算着色器资源，冷启动的 EXACT 回退到逐帧 CPU 解码，实际点击和菜单仍然成功，但没有绘制附着模型。这两次画面都不能算显示通过。

- 对第二臂中段这段演示用原格，`VolumeSurface` 在三个分档均使用原格步长，范围至少包含 X=−952…−940、Y=−334、Z=243…248 的落脚中心、15³ 原格取样和周围 2 格余量。仅保证这段范围，其他部位的分档仍可能偏离原格。
- `python3 tools/check_storm_scars.py` 在旧版失败于 `arm reach has coarse parents`。改后同时核对原有牙面 108 孔与臂面 6 孔。三档均精确撤 108 面、补 154 面，顶点、朝向、材料、AO 与骨架绑定逐项核对。远坐标双精度偏差峰值约 2.52×10⁻⁹ 格。
- 紧贴服务端姿态和材料流的显示只保留图样，在同一世界、原点、场次、代际和模式下取当前发送周期内的同一份材料。物理与交互仍使用原来的严检和时钟，不引用显示图样，也不因慢帧扩大权限。
- 同一轮新世界复测，回填六格后第 2780 刻再次在 (−949,−333,245) 放入单箱。STANDARD 实际看到带搭扣的闭合模型，`STORM_FIXTURES cells=1 faces=18`。2844 刻空手右键打开，2856 刻从服务端查到菜单。该次没有向箱内存入物品，属于独立画面与点击对照，不能和前两次拼成同一档。EXACT 慢帧画面仍需单独复查。

## 全身连续性、黑名单能力化与原格交互升级（阶段 A / B / B1–B9 与审计修复）

在独立分支 `feat/m65b-part2-native-interaction` 上，按接手延续性、架构一致性与后续开发性三原则完成五项底座升级：

1. **阶段 A（`f0417f1`）**：`StormNativePress.previous` 从 `WeakHashMap` 改为 `StormSupport.actorMap()`，消除玩家重生复用网络 ID 的门控撞号；`StormNativeAction` 切到 `StormSupport.at(player)` 与玩家下发流对齐，抽出 `matchesTarget(...)` 支持双人共开同一真实木桶/单箱及跨已对齐重叠切片维持菜单。
2. **阶段 B（`0fcee24`）**：移除 `StormJoin.paired`、`StormWorkset.aligned`、`StormFloor.recentFoot`、`StormSupport.nextFromSole`/`confirmedStep` 对 `LIVE` 非空 `parts` 的一刀切限制，改为严格校验重叠区两端 `realState` 与 `group` 一致；补齐 `LIVE` 模式下 `HOPPER -> HOPPER -> CHEST` 与 `LEVER -> REPEATER -> REDSTONE_LAMP` 运货及通断同步验证。
3. **B1（`003dbe1`）**：由 10 物品白名单改为**安全黑名单 + 变形局部系 `LocalPlacement` + 单格容器/红石实体能力化**（拦截命令/结构/拼图、屏障/光源、传送门/末地门框、刷怪笼、床/重生锚、落沙、双高植物/门、活塞运动块及改组件物品；放开其余默认组件原版与模组 `BlockItem`、单格容器/熔炉/高炉/烟熏炉/发射器/投掷器及无库存 `COMPARATOR`）。
4. **B2（`3811c17`）**：新增 `StormRig.joinedMask(mask, group)`，解除单运动组一刀切限制，打通触手根 ↔ 躯干、颈部等连续接缝（实测 `(-438, -181, 122)` `group 2 ↔ 0` 在 `t=2468..2472` 连续 `paired`、`material != null` 且 `StormChart.positive`，跨接缝附着物归属共享父组 `0`），**仅**对两条铰链侧颌缝（`10↔11`、`14↔15`）保留拆分保护，杜绝焊接张口。
5. **B3（`f3167bb`）**：补齐主世界左键破坏 `StormNativePress.BREAK` / `StormNativeAction.destroy()`（遵守决策 009 `canAttackBlock`、`VolumeActionEvent.BREAK`、`BlockEvent.BreakEvent`，并将 `body_v1` 掉落物迁回主世界），并新增 `nativeBreakRulesAndAuthoredHole` 与 `generalContactMovingArmMobs`（猪、村民、物品在运动第 2 臂上零实体分类随动、跨切片与挖空反例）。
6. **B4（`cf323c1`）**：新增 `StormNativeMenu` 与作用域受限 Mixin（`NativeMenuBlock`、`NativeMenuEntity`），移除 `BlockEntity` 白名单（仅将 `TrappedChestBlock` 补入黑名单保留原有测试不变量），支持所有非黑名单 `RenderShape.MODEL` 方块实体与跨维自定义菜单（如工作台、酿造台、以及同类模组功能台）。
7. **B5（`84c6e4b`）**：将 `StormNativeAction.place()` 升级为 **`1..8` 格原子放置与逆序回滚事务**（捕获 `setBlock` + `setPlacedBy` 快照，全格校验越界/空气/碰撞/BE/`StormChart.positive`/事件，任一格拒绝则逆序原子回滚至 `AIR`），解除 `DoorBlock` 与 `DoublePlantBlock` 黑名单，为门、双高植物与多格模组台提供统一底座。
8. **B6（`756bd48`）**：放开非黑名单 `EntityBlock`（含 `RenderShape.ENTITYBLOCK_ANIMATED` 与 `BaseEntityBlock` 默认 `RenderShape.INVISIBLE`，如潜影盒、钟、饰纹陶罐、潮涌核心、告示牌、旗帜及同类模组 BER/GeckoLib 方块；非 `EntityBlock` 的 `RenderShape.INVISIBLE` 如结构空位仍拒绝），在 `StormFixtureView` 增加基于局部 8 角点仿射基向量的客户端 `BlockEntityRenderer` 代理（无服务端 NBT、退化或翻转基返回 `null`，纯数学 `affineBasis` 位于服务端安全的 `StormChart`）；同时解除 `StormFloor.material` 对 `overhang` 的一刀切拒绝，在确认超格碰撞范围不越出窗口且不跨不同运动组的前提下，于 `StormChart` 中对 `overhang` 目标格同步绑定角点权重并参与 `positive` 校验，使讲台（`18/16`）、栅栏与石墙（`24/16`）等超格碰撞箱参与真实物理阻挡。
9. **B7（`de119bd`）**：将 `StormWorkset.CAP` 从 `4` 扩展至 `16`（保持单刻至多 1 新快照、`TTL=40` 空闲释放与 `COOLDOWN_CAP=256` 不变），补齐 `multiPlayerScatteredWindowsAndColdZoneGate`（验证 0 人基线、冷区未加载不强制载入也不按空气放行、5 处远隔窗口同时驻留、以及空闲 `TTL` 释放零区块引用残留）。
10. **B8（`5f2512c`）**：对齐原版潜行/交互分流语义——`StormNativePress` 新增 `USE=-2` 与 `resolveHand(...)`，`StormNativeAction` 新增 `shouldTryUse(...)` 并让 `open()` 返回消费标志。非潜行手持工具或方块右键已附着容器/门/拉杆/模组台时优先打开或切换（未消费如普通石头则回落到 `place()`）；潜行右键已附着方块优先放置（如漏斗贴箱）；右键原始本体格（`state < 256`）时不劫持吃食物、拉弓等非方块物品。
11. **审计重构（`c95f9a1`）**：将 `StormNativeMenu` 改为 `getChunkNow(...)` 非加载校验并抽出 `activeSession(sp)`；`destroy()` / `open()` 补齐邻格失效；`visibleBlock` 调整为先验 `authorized(point)` 再读 `chunk`；客户端 `StormNativeInput` 复用 `StormNativeAction.breakable(Level, ...)`；消除 `StormFloor.material` 二次 `cornerMask` 分配、`StormFixtureView.bake` 重复 `cellSkins` 及 6 段容器菜单日志样板。
12. **B9（`ddc0982` + `baac4d1`，配对双箱完整支持）**：经用户确认以方案 A 替代原 `paired=deny` 契约——`StormFixtures` 与 `StormStorage` 放开完整配对的 `LEFT`↔`RIGHT`（同朝向、同运动组、无含水、双方顶盖均无阻挡），仍严格拒绝孤立半箱与错配；`StormStorage.canPlace(...)` 负责合并前校验，并在 `captureBlockSnapshots` 期间显式同步写入伴生箱升级；`StormNativeAction` 以 `CompoundContainer` 打开 `GENERIC_9x6` 54 格共享菜单（`visiblePair` 每刻重验双侧 `bound` 与权限）；`StormFixtureView` 接入 `DOUBLE_CHEST_LEFT/RIGHT` 与对应图集，两半各自绑定自身 8 角点变形权重。
13. **审计修复（合并前收口）**：修复 `StormNativeAction.place()` 双重回滚漏洞——在内层 `finally` 立即填充 `byPos` 防止 `setPlacedBy`/伴生写入抛异常漏回滚，并在外层 `rollbackSnapshots(...)` 中禁止对原本非 `AIR` 的已有方块写入 `Blocks.AIR | UPDATE_SUPPRESS_DROPS`（核验原 `ChestBlockEntity` 身份后安全恢复 `SINGLE` 状态与全部物品/NBT）；补齐 `StormNativeTests.doubleChestEarlyRollbackPreservesPartnerAndItems`（总计 **372/372** GameTest）；`StormNativeAction.open()` 统一对齐 `destroy()` 的 6 邻格快照失效；收口 `place()`/`destroy()` 经已加载区块读取，并清理 `StormStorage` 残留死方法。

### RTX 4070 1∶1 客户端实机验收（`-PnoMouseGrab=true`）

全部使用隔离演示目录 `run/flex-showcase`、RTX 4070、`-Pflex -Pshowcase -PnoMouseGrab=true`（不抢占鼠标与焦点）运行：

1. **阶段 1：单箱保存 + 卸载 + 冷重开**（临时档 `Showcase-9acfdfba-6603-45b8-8ef6-52e40fe041e9`）：
   - 保存轮（`m65b-live-chest-save.log`）：`STORM_STORE_VETO` 取消保持空气 → `t=1280` `STORM_NATIVE_PLACE cells=1` → 顶盖石块阻挡拒绝（`不能打开原格容器`）→ 撤石打开 `menu=OptionalInt[1]` → 存入 `17` 圆石 → 卸载 `loaded=false` → 干净退出保存。
   - 冷重开（`m65b-live-chest-reopen.log`）：`t=3033` 读回 `stored=17` → `t=3070` 再次打开 `menu=OptionalInt[1]` → 取出 `0/17` → 干净退出保存。
   - `python tools/check_storm_chest.py`：**通过**（`single → 17 → unload → cold reopen → 0, player 17, cursor 0`，退出码 `0`）。
2. **阶段 2a：B4 + B8 工作台跨维菜单**（临时档 `Showcase-6f88abf8-4090-4d8e-abfc-0206b96204bc`）：
   - `t=1262` `STORM_NATIVE_PLACE pos=-949, -333, 245 cells=1 state=minecraft:crafting_table`，`STORM_FIXTURES cells=1 faces=5`。
   - **手持钻石镐**右键打开：`t=1322` `STORM_NATIVE_USE result=CONSUME menu=true`，跨维保持有效直至 `t=2032` 租约到期释放（`STORM_LEASE cols=0 users=0 tickets=[]`），菜单随之自动安全关闭。
3. **阶段 2b：B6 + B5 + B8 + B3 全功能交互**（临时档 `Showcase-684f5c8f-63c1-41bb-a7c5-97925f8d745e`）：
   - **潜影盒（动态 BER 代理 + 破坏）**：`t=1261` 放置（`STORM_FIXTURES cells=1 faces=0`，无 `Skipping unsupported local BER` 警告），截图 `LiveShulker.png` 确认材质/朝向/光照正确 → `t=1375` `STORM_NATIVE_BREAK` 干净破坏。
   - **橡木栅栏（`24/16` 超格碰撞 + 破坏）**：`t=1440` 放置（`STORM_FIXTURES cells=1 faces=5`），截图 `LiveFence.png` 确认轮廓正常 → `t=1555` `STORM_NATIVE_BREAK` 干净破坏。
   - **双格橡木门（原子放置 + 持镐开关 + 邻格同步）**：`t=1620` `STORM_NATIVE_PLACE cells=2`（`STORM_FIXTURES cells=2 faces=9`）→ `t=1700` 手持钻石镐命中上半格 `STORM_NATIVE_USE pos=-949, -332, 245 result=CONSUME menu=false`，同秒 `STORM_FIXTURES cells=2 faces=9` 同步重绘。门扇开启后原稿黑石露出，`t=1730` `attack` 命中并破坏 `(-949,-334,245)` `blackstone`。
   - 失败轮如实记录：首轮因 PowerShell 写出 UTF-8 BOM 导致 `\uFEFForigin` 未识别；次轮门放置在正中视角后掠过 `3/16` 薄门板命中黑石（均已修正脚本顺序与编码并复测通过）。

4. **阶段 3：B9 双箱合并 1∶1 实机验收**（临时档 `Showcase-8f155c0b-4fa7-4a87-b93a-ca1daa7bfd1b`，日志 `m65b-live-double-chest-4.log`）：
   - `t=1262` 首只单箱放置（`STORM_FIXTURES cells=1 faces=18`）→ `t=1327` 相邻放箱自动原位合并成双箱（`cells=2`，`type=right`，`STORM_FIXTURES cells=2 faces=36`）→ 截图 `LiveDoubleChest.png` 确认双箱接缝、金属搭扣与光照完全准确 → `t=1441` 打开 54 格共享菜单（`STORM_NATIVE_OPEN ... menu=OptionalInt[1] double=true`）→ `t=1475` 租约到期释放（`tickets=[]`）并干净退出。
   - 失败轮如实记录：第 1 轮世界加载期遇偶发 `jvm.dll+0x3026bd` 访问违例；第 2 轮定位写入前 `available()` 误调合并后 `isolated(...)`；第 3 轮定位 `captureBlockSnapshots=true` 延迟 `updateNeighbourShapes` 导致伴生箱未升级——均已在 `baac4d1` 根治并通过 **371/371 GameTest**。
5. **阶段 4：真实双客户端 TCP 回环联机验收**（`Dev` + `FlexGuest` 经 `127.0.0.1:39144`，双端 `-PshowcaseGuest` 独立构建/运行目录与 `-PnoMouseGrab=true`，执行 `docs/flex-pair.txt`，日志 `m65b-pair-host-3.log` & `m65b-pair-guest-3.log`）：
   - 共开 `FlexMenus$2`（`storage=3`）→ 弯折 `-9°` 随动保持有效（`host z=164.5→165.25`、`guest z=162.8→163.28`）→ 访客取走 3 钻（`storage=0, guest=3`，总量守恒）→ 断开重连重开 → 替换箱子双方自动关菜单 → 远距/跨维末地仅失效访客 → `/flex sleep` 双方自动关菜单并释放票据，双端退出码均为 `0`。
   - 失败轮如实记录：首轮误用 `-Pguest` 导致共用 `run/flex-showcase` 触发 Rapier DLL 文件锁；次轮因 Gradle `:compileJava FROM-CACHE` 缺少 `EntityMovement.class`，加 `--rerun-tasks --no-build-cache` 预编译后一次通过。
6. **阶段 5：云机独立离线局域网专用服（`-Pflex runServer`）双客户端联机与冷重开验收**（经服主批准在云机 Temurin 21.0.13.1 + Xvfb + Mesa `llvmpipe` GL 4.5 软件光栅下执行，独立专用服监听 `127.0.0.1:39144`，`online-mode=false`，`eula=true`）：
   - **预检与自动 `eula=true`**：先验证本地已有 `eula=false` 时自动改写为 `eula=true`、缺失 `server.properties` 自动创建离线回环默认配置且关闭 Sable 额外 UDP，正常停服退出码 `0`。
   - **首轮联机（`flex-m65b2-lan`）**：`FLEX_INSTALL id=a688a52f-2c90-4244-9758-922dab06a5c3` → 漏斗向工坊箱 `(20,111,4)` 输送 3 钻 → `Dev` 与 `FlexGuest` 经 TCP `127.0.0.1:39144` 同时打开同一原格箱（`FLEX_OPEN v=226` / `v=227`，`local=8, 1, 4`，`slots=27`）→ `/flex bend -9` 弯折中双方随动并保持 `ChestMenu` 有效（`Dev z=164.50→165.25`、`FlexGuest z=162.80→163.28`）→ `FlexGuest` 取走 3 钻（箱内归 `[]`、访客 `diamonds=3`，总量守恒）→ 存入 17 圆石 → 双方断开 → `save-all flush` + `stop`（`FLEX_RELEASE pose=593 ticketsRemoved=2 handles=0`，退出码 `0`）。
   - **冷重开持久性**：同世界冷重启 `-Pflex runServer`，自动唤醒同一 UUID 与姿态版本（`FLEX_WAKE id=a688a52f-2c90-4244-9758-922dab06a5c3 pose=593 tickets=2`）→ 双方重连（`FLEX_LANDING_END waited=1`）→ 复核箱内仍为 17 圆石、`FlexGuest` 仍持 3 钻 → 双方再次同时打开同一 `ChestMenu`（`FLEX_OPEN v=771` / `v=772`）→ 干净退出并停服（`FLEX_RELEASE pose=856 ticketsRemoved=2 handles=0`，四进程退出码均为 `0`）。

### 相对 `ba06b9e` 基线的两处已批准契约放开边界

为避免后续会话误判回归，特此明示以下两处经仓库主人正式裁决采纳的契约演进：
1. **配对双箱契约（`StormPatchTests`：`paired=deny` → `unpaired=deny`，`ddc0982`）**：由“禁止任意相邻单箱合并”演进为“仅放开同朝向、同运动组、无含水、双方顶盖均无阻挡的严格配对 `LEFT`↔`RIGHT` 双箱，仍拒绝孤立半箱、错配双箱、含水箱与陷阱箱”。
2. **臂根连续接缝契约（`StormJoinTests`：`StormRig.joinedMask`，`3811c17`）**：由“单窗口仅允许单一 `group`”演进为“允许触手根（如 `group 2 ↔ 0`）、颈部与躯干共享连续蒙皮接缝并跨切片配对，**仅**对两条铰链侧颌缝（`10↔11`、`14↔15`）保留拆分隔离，杜绝焊接张口”。

### 已知边界

- 床/重生锚、流体/含水态、重力落沙（含铁砧）、陷阱箱与活塞运动块仍按黑名单保守拒绝；孤立半箱或错配双箱亦严格拒绝。
- 动态方块实体客户端代理目前仅实例化无 NBT 的默认状态渲染替身，未同步容器开盖动画或任意模组自定义渲染 NBT。
- 独立 `runServer` 已在云机软件光栅（Mesa `llvmpipe`）下完成离线局域网双客户端联机与冷重开验收（M6.5b 第 2 条闭环）；硬件 GPU 渲染表现仍以 RTX 4070 实机记录为准，且软件光栅结果不替代后续真机发行包或正版联机边界。
