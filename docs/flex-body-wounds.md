# 3,000 格原稿稀疏伤口账本（任务 06 / M6.3，M6.2a 接线）

本记录对应 `docs/process/next-tasks/06-body-sparse-wounds.md`、[决策 012](decisions/0012-sparse-wound-ledger.md)（Q1 = A：原稿固定底稿 + 稀疏伤口清单）和 [决策 009](decisions/0009-local-damage.md)。M6.2a 第一步把已核实的权威原格破坏接到同一本稀疏账本。

**本篇记录什么：** `BodyWoundBook` 的稀疏登记规则、反例拒绝、NBT 往返校验；以及 `BodyWoundWatch` 在已提交写入后按 `StormEdits` 读回再登记伤口。`GameTestServer` 上用 `StormAssets` / `StormEdits` 和测试世界真实方块完成账本 6 项与接线 8 项 GameTest。

**本篇不记录什么：** 向 `witherstorm:body_v1` 写入修补方块、`StageSupply` 改投、客户端演出、全体积常驻加载、真实 `body_v1` 维度内的挖空与冷启动重载证据（留给任务 10）。不把命中、挥剑或显示缓存当成采掘。

## 稀疏规则

- 底稿：`StormVolume` 只读按需点查，不为 4,293,537,655 个原稿实心格建逐格 `HashMap`。原稿实心格（`stateAt > 0`）默认属于身体组织（`Status.INTACT`），原生空气（`stateAt == 0`）默认属于 `Status.NATIVE_AIR`。
- 例外清单：按 `StormEdits.Section` 稀疏存储已核实伤口，每节为按原版 YZX 槽位升序排列的 `int[]`（0..4095）。预算上限与 `StormEdits` 一致：`MAX_WOUNDS = 1,048,576`、`MAX_SECTIONS = 65,536`。
- 登记条件：
  - `observe(x, y, z, loaded, authoritative, actualIsAir, hasBlockEntity)` 仅在 `authoritative && loaded && inside && baseState > 0 && actualIsAir && !hasBlockEntity` 时登记为伤口，返回 `Decision.RECORDED`（重复登记返回 `ALREADY_RECORDED`）。
  - `observe(StormEdits edits, x, y, z, authoritative)` 与 `reconcileVerified(StormEdits edits, Section section, boolean authoritative)` 直接读取 `StormEdits` 核验后的状态；未对账或 `state < 0`（`UNKNOWN`）一律视为未加载拒绝。
- 未知语义：区块未加载或超出 `body_v1` 边界时，`query` 返回 `Status.UNKNOWN`（已有已核实伤口仍返回 `Status.WOUND`），`observe` 返回 `IGNORED_UNLOADED` / `IGNORED_OUT_OF_BOUNDS`，绝不猜成空气或新伤口，也绝不清除已有已核实伤口。
- 节级对账：`reconcileSection` 原子扫描一节 4096 格；`Cell.UNKNOWN` 与原生空气忽略；读取抛异常或超出预算时不污染既有伤口记录。
- 持久化：`save()` / `read(CompoundTag)` 只保存格式版本、原稿 `Sha256` 摘要和有序节槽位数组，不保存方块、NBT 或库存。读取时直接检查 `tag.get("Sections") instanceof ListTag` 及其元素类型（`list.isEmpty() || list.getElementType() == Tag.TAG_COMPOUND`），避免 MC 1.21.1 `getList` 在类型不符时静默返回空列表清空已有伤口；拒绝格式不符、摘要不匹配、重复节、畸形节、乱序/重复槽位以及原生空气坐标，且任何失败均**不修改**原账本状态。
- 边界：`StormScars` 保持 display-only（无 `setBlock`）；`StormEdits` 保持只做稀疏投影。本账本不写方块、不移动材料、不生成物品、不改仓库计数。
- 接线：`AuthoredSection` 在原版 `setBlockState` 成功返回后分别通知 `StormScars`（显示）和 `BodyWoundWatch`（伤口）。`BodyWoundWatch` 只在 `witherstorm:body_v1` 服务端主线程观察已加载区块，先把真实读回写入 `StormEdits.verified`，再调用 `BodyWoundBook.observe(StormEdits, …)`。登记成功后把稀疏清单写入维度 `SavedData` `body_wounds`。持久化失败或读回失败时回滚内存账本。玩家后放方块、原生空气、未加载、非权威和仍为固体或带方块实体的格子不入账。

## GameTest 与真实原体维的差别

`GameTestServer` 无法加载数据包维度 `witherstorm:body_v1`。`BodyWoundBookTests` 与 `BodyWoundWatchTests` 使用真实打包的 `StormAssets.load().join().design().volume()`、`StormEdits` 和测试世界中的真实方块验证登记规则、接线反例和序列化。真实 `body_v1` 的运行期钩子、挖空、卸载与冷启动重载仍未验证，留给任务 10。

## 失败条件与反例

- 动手前对照：实现前原体维没有组织伤口账本，`StormScars` 仅用于缺口外观显示，真实挖空原稿实心后无处查询已核实的可修补伤口登记。
- 仍须拒绝的反例（均由 `BodyWoundBookTests` 覆盖）：
  - 未对账的 `StormEdits.verified` 节（`IGNORED_UNLOADED` / 0 变更）
  - 原稿原生空气被挖空或观察（`IGNORED_NATIVE_AIR`）
  - 玩家在原稿空气处新放方块再挖掉（`IGNORED_NATIVE_AIR`，不赋予组织身份）
  - 未加载区块或越界格（`IGNORED_UNLOADED` / `IGNORED_OUT_OF_BOUNDS`，保留已有伤口）
  - 非权威维度或仅投影变化（`IGNORED_NON_AUTHORITY`）
  - 挖空失败、事件取消后仍非空气，或带方块实体（`IGNORED_NOT_AIR`）
  - `reconcileSection` 遇 `Cell.UNKNOWN` 或回调中途抛异常（原子回滚、不泄漏部分伤口）
  - NBT 摘要篡改、混入原生空气槽位、错误 `ListTag` 元素类型（`StringTag`）、畸形节缺 `Slots`、乱序槽位（全部拒绝且断言原有 2 个伤口完好保留）

## 新增测试与日志标记

类：`BodyWoundBookTests`（6 项，template `joint`，未占用工坊 480..483、485..487、490..494 槽位）：

- `authoredSolidRecorded` — `FLEX_BODY_WOUND authoredSolid=recorded count=1 sections=1 repeat=ALREADY_RECORDED`
- `nativeAirAndPlayerPlacedRejected` — `FLEX_BODY_WOUND nativeAir=rejected playerPlace=rejected count=0`
- `unloadedAndUnknownPreserveState` — `FLEX_BODY_WOUND unloaded=unknown newRejected=true existingPreserved=true count=1`
- `nonAuthorityAndFailedDigRejected` — `FLEX_BODY_WOUND nonAuthority=rejected failedDig=rejected blockEntity=rejected`
- `saveAndReloadRoundTrip` — `FLEX_BODY_WOUND reload=ok count=2 badHash=rejected nativeAirNbt=rejected wrongListType=rejected malformedSection=rejected outOfOrder=rejected`
- `sectionReconcileAtomic` — `FLEX_BODY_WOUND reconcileAtomic=ok added=1 unknownIgnored=true`

## M6.2a 权威破坏接线

动手前对照：任务 06 之后，测试仍须手工调用 `BodyWoundBook.observe`。`StormEdits.dig` 单独挖空原稿实心格时，稀疏账本保持空。`verifiedBreakRecordsWound` 把这一条写成失败条件：未经过 `BodyWoundWatch` 的投影挖空不得入账。

接线后的路径：测试世界真实方块从原稿对应材料变为空气 → `StormEdits.verified` 对账并 `observe` → `BodyWoundBook` 登记 → NBT 快照读回。`GameTestServer` 仍不能加载 `body_v1`，夹具把原稿地址映射到测试世界探针格。预留槽位 540–547，不占用 560–569。

类：`BodyWoundWatchTests`（8 项，template `joint`，槽位 540–547）：

- `verifiedBreakRecordsWound` — `FLEX_BODY_WOUND watch=recorded count=1 persist=ok slot=540 orphan=unregistered`
- `playerPlacedBreakRejected` — `FLEX_BODY_WOUND watch=playerPlaceRejected count=0 slot=541`
- `nativeAirBreakRejected` — `FLEX_BODY_WOUND watch=nativeAirRejected count=0 slot=542`
- `unloadedBreakPreservesWounds` — `FLEX_BODY_WOUND watch=unloadedPreserved count=1 slot=543`
- `nonAuthorityBreakRejected` — `FLEX_BODY_WOUND watch=nonAuthorityRejected slot=544`
- `cancelledBreakRejected` — `FLEX_BODY_WOUND watch=cancelledRejected blockEntity=rejected slot=545`
- `persistRoundTripAfterBreak` — `FLEX_BODY_WOUND watch=persistRoundTrip count=2 badHash=rejected slot=546`
- `persistFailureRollsBack` — `FLEX_BODY_WOUND watch=persistRollback count=0 readFail=unloaded slot=547`

仍须拒绝的反例：玩家在原生空气处放下方块再挖掉；原生空气本身；未加载观察；非权威观察；取消或失败后仍为固体；带方块实体；持久化抛错；节读取抛错。上述路径都不得增加伤口计数。

## 未验证项

- 真实 `witherstorm:body_v1` 维度内的挖空登记、卸载与进程重启重载（任务 10）
- 真实客户端、专用服、双人联机
- 原体余料落格与 `StageSupply` 改投（任务 07/08）
- 本分支尚未在本地跑全量柔性 GameTest；全量通过数以 GitHub 托管 CI 的 `All N required tests passed` 为准
- 全体积常规采掘、玻璃衬里修补和材料身份仍属 M6.2a 后续，本步不勾选路线图
