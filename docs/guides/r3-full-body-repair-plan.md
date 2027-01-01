# R3 全身伤口队列与环体自愈派单：深度规划与单 PR 拆分方案

**基线锚点**：`main @ 274f2f0`（`fix(flex): ARM-NOTCH-01 消除巨臂关节 V 型缺口与帧滞后 (#72)`；前置 R2 已由 PR #64 / PR #65 / PR #67 合入 `main`）
**开发分支**：按 PR 拆分独立短分支（`feat/r3-1-body-wounds-scars` 等），依序合入 `main`
**关联追踪**：[路线图](../../ROADMAP.md)（R3 全身伤口队列与环体自愈派单 / M6.2a 局部战损 / M6.3a 同化落格与玻璃衬里）、[M6.2→R2 深度调研与分阶段规划](m62-r2-beam-lift-and-ring-feed-plan.md)、[决策 003（玻璃衬里）](../decisions/0003-wound-lining.md)、[决策 004（同化与采集）](../decisions/0004-assimilation.md)、[决策 005（完整体出场与吸附）](../decisions/0005-full-size-intake.md)、[决策 009（局部战损）](../decisions/0009-local-damage.md)、[决策 010（原版光影与雾效）](../decisions/0010-pack-lighting.md)、[决策 011（自身与配对玩家保护）](../decisions/0011-storm-protection.md)、[决策 012（敲落取代抓取）](../decisions/0012-ring-knockdown-replaces-grab.md)、[视觉基线 v3](../rendering/ring-visual-baseline-v3.md)

## 1. `main` 现状核实与 6 项核心工程缺口

基于 `main @ 274f2f0` 的静态核查，R3 全身自愈派单存在以下 6 项必须前置化解的结构性缺口：

| 编号 | 核实缺口 | 现状代码证据与约束 | R3 化解方向 |
| --- | --- | --- | --- |
| G1 | **双轨状态源（`FlexRig` vs `body_v1`）** | 局部修补与同化仅覆盖 `FlexRig` 邻域，真实 1∶1 原格损伤存储在 `body_v1`（`StormEdits` / `StormScars`），全身级联战损尚未统一到单一权威伤口队列 | 由 `BodyWounds` + `WoundQueue` 统一按 `Section` 增量索引 `body_v1` 暴露面缺损，通过 `WoundFront` 只读适配投影到环体派单，不扫描 3,000 格全体积 |
| G2 | **`StageSupply.java` 行数触顶（`596 / 600` 行）** | `tools/check_arch_fitness.py` 硬上限为 **600 行/文件**；`StageSupply.java` 当前 `596` 行（仅余 `4` 行），继续堆叠逻辑将直接阻断门禁 | 严禁在 `StageSupply.java` 内联新逻辑；拆出 `ThroatRouter`、`RingPalette`、`StageSupplyRecord` 等独立领域名词类（禁用 `Manager/Helper/Util/Service/Impl` 后缀） |
| G3 | **`FlowPacket` 缺失 3D 修复目标坐标** | 当前 `flow3` 协议仅携带 `origin/voxel/peel/visual` 标志位，无修复目标坐标，客户端无法精确导向伤口缺口 | 协议平滑升级至 `"flow4"`（见 P3），仅对修复态单位附加可选 `hasTarget`（`flag bit 5`）坐标字段，并在同一包内支持原地 `updated` 列表 |
| G4 | **`StormReserve` 召回守恒不变量未接线** | `StormReserve.java` 已具备 `cooledDebris` 分桶与序列化（`268` 行），但缺少“召回在途 → 到达校验/落格失败/被击落 → 原路退回”闭环守恒接线 | 建立 1-flight-per-wound 租约与 `fromReserve` 显式来源标记，提供 `takeLoose`/`rollbackTake` 原子闭环，确保全链路 `Δ == 0` 且不污染 `packed` 容器桶 |
| G5 | **`StormScars` 2048 孔洞 / 64 分区清空悬崖与冷区块语义** | `StormScarPacket.LIMIT = 2048` 且 `StormScarIndex.MAX_SECTIONS = 64`；超限或冷区缺口触发全量清空并退化为原稿预览，`TissueBook.reconcile()` 遇冷区块还会误报容器受损 | 引入 `"scar1"` 分区级 `StormEditsSnapshot` 流式同步与 `OwnerPool` 增量重打包（见 P2/P3），修复 `TissueBook.reconcile()` 冷区块误报 |
| G6 | **M5.2 单刻 `20ms` fsync 预算压力** | `StageSupply` 与 `GrowthChunk` 状态变更均可能触发同步落盘；若全身多伤口并发派单/到达，将击穿 M5.2 每刻 `20ms` 预算 | 构建双车道 `FeedThrottle` 20ms 仲裁器（`DEBIT >= 20` / `REPAIR >= 8` 防饿死下界 + 总 IO 计量）与 `GrowthChunk.confirmBatch` 批次提交 |

## 2. 5 项用户锁定设计决策（P1–P5）

以下 5 项决策在 R3 全阶段硬锁定，任何 PR 不得擅自放宽或回退：

- **P1 · `StageSupply` 存储版本与 `fromReserve` 拦截边界**
  `StageSupply` 持久化始终写入 `Format = 2`（读取兼容 `Format = 1` 与 `Format = 2`，旧版二进制 fail-closed）。`Flight` 记录新增可选字段 `FromReserve`（布尔）与 `RepairTarget`（3D 原格坐标）。`StageSupply.intercept()` 对 `fromReserve == true` 的在途召回单位一律拒绝拦截（ADR 012），防止私仓来源被误劫持或产生账本分叉。
- **P2 · 冷区块 fail-closed 与远场显示解耦**
  凡涉及玩法判定（派单校验、碰撞支撑、到达落格、敲落退回），遇到冷区块/未加载分区 100% 执行 fail-closed（`Cell.UNKNOWN`，绝不按空气或实心放行，也绝不同步强载冷区块）。客户端远场显示则保留最后一次经服务端确认的 `StormEditsSnapshot`，避免因 `StormScars` 卸载或超限出现闪烁或伪原稿覆盖。
- **P3 · 网络协议 `"flow3" → "flow4"` 与 `"scar1"` 分区流式同步**
  - 环流协议升至 `"flow4"`：使用 `flag bit 5`（`hasTarget = 32`）携带 3× int-block ZigZag VarInt + `launchAge` + `duration` + `face/mode`，仅修复/弹开态携带 **6–10 B**，普通轨道单位保持 **0 B** 额外开销；同一数据包内支持原地 `updated` 列表取代 `twoStepDelta`。
  - 新增 `"scar1"` 分区级 `StormEditsSnapshot` 流式通道（每玩家每刻受控配额 `<= 4` 分区），彻底消除单包 `2048` 孔洞与 `64` 分区清空悬崖。
- **P4 · 四级修复材料白名单与容器密封红线**
  修复选料严格遵循四级优先级：第 1–3 级（`REPAIR_DIRECT` → `REPAIR_RECALL` 环轨 → `StormReserve.bulk`）仅限 `BeamExcavation.natural` + `OAK_LOG` + `COBBLESTONE`；第 4 级兜底采用 `StormReserve.cooledDebris`（含 `ShellBlocks.STORM`）。任何容器与带方块实体（`BlockEntity`）的物料严格密封在 `StormReserve.packed` 中，绝不参与修复选料或同化消耗。
- **P5 · 品红修复单位击落租约释放与冷却**
  玩家击落处于品红态的 `PHASE_REPAIR_DIRECT` 或 `PHASE_REPAIR_RECALL` 单位时，立即释放其绑定的伤口租约，并为该伤口施加 **70 刻**（允许区间 `60–80` 刻）单伤口重派冷却；`PHASE_LINED_DEFLECT`（玻璃衬里弹开态）明确排除在 `RingKnockdown` 击落判定之外。

## 3. 分阶段 PR 拆分规划（R3-1 ~ R3-5）

严格遵守“单 PR 单议题、依赖自底向上”原则。本路线触及 `StormScars`、`StageSupply`、`StormReserve`、`FlowPacket`、`FlowBroadcast`、`WoundFront`、`TissueRepair` 与渲染链路，**全部 PR 均按 ZHCR Tier B 执行**（L1 云端全量 CI + L2 五路并行对抗复核 + `tools/check_pr_risk.py --audit-packet` 交由用户外部红队审定，绝不自合并）。所有新建/修改源文件严格执行 **`<= 600` 行** 上限（除 `RATCHET_LARGE_FILES_600` 既有限额内受控文件外），严禁出现 `Manager/Helper/Util/Service/Impl` 命名。

| 阶段 / PR | 核心交付 | 拟新建 / 修改类（行数预算） | 关键验收门禁（Dedicated GameTest / 云端实拍） |
| --- | --- | --- | --- |
| **R3-1**<br>全身伤口账本与 `"scar1"` 流式同步 | 落实 P2 与 P3 后半：建立 1∶1 全身伤口账本 `BodyWounds` 与解剖优先级队列 `WoundQueue`（Tier 0–3）；上线 `"scar1"` 分区级 `StormEditsSnapshot` 流式通道；消除 `StormScarIndex` 64 分区清空悬崖；为 `StormExactRenderer` 增加 `OwnerPool` 扩容余量与脏区增量 `repack()`；修复 `TissueBook.reconcile()` 冷区块容器误报 | 新建：`docs/guides/r3-full-body-repair-plan.md`、`BodyWounds.java`（`<= 240L`）、`WoundQueue.java`（`<= 220L`）、`BodyWoundsTests.java`、`StormScarStreamingTests.java`<br>修改：`FlexEvents.java`、`StormScarPacket.java`、`StormScars.java`、`StormScarView.java`、`StormExactRenderer.java`（`<= 609L`）、`StormScarIndex.java`、`TissueBook.java` | GameTest：Tier 0 致盲眼核 > 锁定眼核 > Tier 1 核心/眼眶 > Tier 2 下颚 > Tier 3 躯干最近距离排序；冷区块 `Cell.UNKNOWN` fail-closed 且远场保留最后确认快照；>2,048 孔洞 / >64 分区零全量清空；`TissueBook.reconcile()` 冷区块容器零误报；篡改/过期 revision 强负例全拒 |
| **R3-2**<br>`StageSupply` 瘦身与 M6.3a 同化落格/玻璃衬里 | 化解 G2（`StageSupply.java` 596/600L 触顶）：外提 `ThroatRouter.java`（`~85L`）、`RingPalette.java`（`~45L`）、`StageSupplyRecord.java`（`~135L`），将 `StageSupply.java` 压缩至 `~445L`；接线 M6.3a 1∶1 `body_v1` 同化落格（ADR 0004）与玻璃衬里判定（ADR 0003） | 新建：`ThroatRouter.java`、`RingPalette.java`、`StageSupplyRecord.java`、M6.3a 同化/玻璃衬里 GameTest<br>修改：`StageSupply.java`（`596L → ~445L`）、`TissueRepair.java` | GameTest：`StageSupply` 瘦身后全量旧测试零回归；1∶1 `body_v1` 落格同化、精准采集取回原方块与 NBT；玻璃衬里 `0.5` 格防抖退避与拆玻璃后立即恢复 |
| **R3-3**<br>`"flow4"` 协议与 `RepairArc` / `FlowSparks` | 落实 P3 前半与视觉表现：协议由 `"flow3"` 升至 `"flow4"`（`flag bit 5` `hasTarget = 32`、修复/弹开态 6–10B、轨道态 0B、原地 `updated` 列表取代 `twoStepDelta`）；实现 `RepairArc.java`（C¹ 三次 Hermite + `16u²(1-u)² b â` 拱形轨迹 + `0.5` 格姿势法向退避）与 `FlowSparks.java`（512 槽零 GC 微体素火花，遵循 ADR 010） | 新建：`RepairArc.java`、`FlowSparks.java`、`"flow4"` 协议与轨迹 GameTest<br>修改：`FlexEvents.java`、`FlowPacket.java`、`FlowBroadcast.java`、`FlowReplica.java`、`FlowRenderer.java`、`RingCapacityBroadcastTests.java` | GameTest：`"flow4"` 轨道单位 0B 额外开销、`hasTarget` 6–10B 精确往返、`updated` 原地更新与 `256 vs 257` 边界断言、`RepairArc` 端点 C¹ 连续与 `0.5` 格法向退避、零 `setupNoFog()` |
| **R3-4**<br>`RepairDispatch` 派单闭环与节流守恒 | 落实 P1/P4/P5 与 G4/G6：新增 `RepairDispatch.java`（`MAX_ACTIVE_REPAIRS = 4`、1-flight-per-wound 租约并在 `current.nbt` 崩溃重启后重建、`StormReserve.takeLoose`/`rollbackTake` 守恒、四级选料与 `packed` 密封、双车道 `FeedThrottle` 20ms 仲裁器含 `DEBIT >= 20`/`REPAIR >= 8` 下界与总 IO 计量、`GrowthChunk.confirmBatch`）；`StageSupply` 升级 `Format = 2`（兼容 1/2，`intercept()` 拒绝 `fromReserve`）；`RingKnockdown` 排除 `PHASE_LINED_DEFLECT` 并触发 `70` 刻冷却 | 新建：`RepairDispatch.java`、`RepairDispatchTests.java`<br>修改：`StageSupply.java`、`StageSupplyRecord.java`、`StormReserve.java`、`StormWork.java`、`GrowthChunk.java`、`RingKnockdown.java` | GameTest：旧档 `Format = 1` 无损升 `Format = 2`；`intercept()` 拒 `fromReserve`；1–3 级白名单优先于 4 级 `cooledDebris` 且 `packed` 零触碰；击落品红修复单位立刻释放租约并进入 `70` 刻冷却；`PHASE_LINED_DEFLECT` 免疫击落；全链路物料守恒 `Δ == 0`；单刻同步 IO 严守 20ms 预算 |
| **R3-5**<br>1∶1 `EXACT` 云端实拍调优与收口 | 端到端 1∶1 `-Dwitherstorm.detail=EXACT` 云端无头实拍（零 `/ringv3 seed`），捕获真实画面（真爆坑 → 品红环块弧线自愈 → 玻璃衬里 0.5 格弹开 → 拆玻璃续补 → 微体素火花）并基于真实截图逐帧分析调优，完成后归档报告并回写 `ROADMAP.md` | 新建：`tools/recipes/ring-r3-repair-1to1.txt`、`tools/check_r3_repair.py`、实拍归档报告<br>修改：`ROADMAP.md`（仅局部更新 R3 状态与证据链接） | Cloud CI 全绿（Base + Flex Dedicated GameTests）+ 真实 1∶1 `EXACT` 截图视觉审定；零 `/ringv3 seed`、零 `setupNoFog()`、品红仅限修复/喷吐态、无底部龙卷风、全链路 `Δ == 0` |

## 4. 架构门禁、跨会话隔离与不可触碰红线

- **跨会话 PR 冲突隔离**：
  - 与 **Draft PR #66**（`StormBeam` / `BeamClaim` / `StormLift`）**零文件重叠**；R3 全阶段不修改上述三个类。
  - 与 **PR #49**（`tools/ci_config.json` / 走查探针）**零文件重叠**；R3 不触碰 `tools/ci_config.json`。
  - 仅在 **R3-5** 局部回写 `ROADMAP.md`，前置 PR 不制造无谓文档合并冲突。
- **不可触碰红线文件与视觉约束**：
  - 禁止修改 `StormTunnelTests.java`、`docs/decisions/0006-interception.md`、`docs/archive/snapshots/DECISIONS.md` 及 `models/storm-v1/data/` 原稿资产。
  - 维持 `FlowPacket.LIMIT == 8192` 不可扩大；`FlowRenderer` 保持零每单位 GC 分配、零 `setupNoFog()`、零矢量线框；高饱和品红严格限定 `DEBRIS_EJECT`、`REPAIR_DIRECT`、`REPAIR_RECALL`。
- **每阶段必跑本地与云端门禁（ZHCR Tier B）**：
  - `python3 -B tools/gen_repo_map.py --check`（新增 `src/flex` 类后先运行 `--write`）
  - `python3 -B tools/check_arch_fitness.py`
  - `python3 -B tools/check_repo_hygiene.py`
  - `python3 -B tools/check_pr_risk.py --base origin/main --audit-packet`（生成跨模型红队复核审计包交由用户审定）
