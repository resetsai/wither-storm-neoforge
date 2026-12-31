# M6.2 眼部牵引光束整片拆取 → R2 真实地形供料：深度调研与分阶段规划

**基线锚点**：`main @ 74233f3`（PR #51 R1 环流击落与防复吸接线已合入，Cloud CI [Run #52987220506](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52987220506) Base `12/12` + Flex `383/383`）  
**开发分支**：`feat/m62-r2-beam-lift-ring-feed`  
**关联追踪**：[ROADMAP.md](../../ROADMAP.md)（M6.2 眼部牵引光束 / R2 真实地形供料）、[决策 005（完整体出场与吸附）](../decisions/0005-full-size-intake.md)、[决策 011（自身与配对玩家保护）](../decisions/0011-storm-protection.md)、[决策 012（敲落取代抓取）](../decisions/0012-ring-knockdown-replaces-grab.md)、[环流视觉基线 v3](../rendering/ring-visual-baseline-v3.md)

---

## 1. 现状代码全景与关键常量核实

### 1.1 M6.2 眼部牵引光束拆取链路

当前端到端调用路径：
1. **指令入口（`StormStage.java:574-612, 798-806`）**：`/flex storm lift <head|-1..2> <cell> <radius 1..3> [corner]` 经 `strike()` 校验 `divisor == 1`、`!w.beam.armed() && draft == null`、`w.permitted(world, pos)`、`durable(world)` 刷盘后，构造 `StormLift` 并调用 `w.beam.arm(...)`。
2. **每刻驱动（`StormStage.update` → `StormWork.tick`）**：`StormWork.java:177-225` 依次推进 `window.tick` → `recheckTargets` → `supply.recover` → `supply.tick` → `receive(world, beam.update(...))` → `receive(world, cut.tickPaths(...))` → `supply.sweepProjectiles` → `broadcast.publish`。
3. **射线命中与逐格扣款（`StormBeam.java:84-157`）**：仅当 `power >= 0.95`、`within(1e-4 * divisor)`、非中心格满足 `axis.dot(direction) >= 0.9988`（约 `2.8°`）且 `TendrilTrace.first` 命中目标格及暴露面时，使用 `group = 10 + head * 2`（`10/12/14`）向 `TendrilCut` 申请扣款，每刻最多 1 格。
4. **落盘两阶段提交（`TendrilCut.java:309-331` / `TendrilJournal.java:88-121` / `GrowthChunk.java:40-71`）**：`BlockCargo.capture` → `CommonHooks.fireBlockBreak` → `journal.prepare(.intent + force)` → `cargo.remove` → `GrowthChunk.confirm(ChunkSerializer.write + map.write + flushWorker + map.read 校验)` → `journal.commit(.intent -> .held)` → `StageSupply.receive` 落盘 `current.nbt` 并 `cut.ack`。

| 维度 | 现状实证约束 | 代码位置 |
| --- | --- | --- |
| 拆取范围 | `radius ∈ [1, 3]`，上限 `1 + 2*r*(r+1)`（`5 / 13 / 25` 格），严格 4 邻接共面 BFS（最多 1 次显式 `corner` 折角），不连对角 | `StormLift.java:19, 59-69, 76, 91-112` |
| 阻力预算 | `budget = 9 * size`；材重：泥土/草/黏土 `2`、橡木原木 `4`、深板岩 `7`、其余 `6`；侧连 `3`、背连 `8`（两层 3×3 石墙即拒拆） | `StormLift.java:35-41, 113-121` |
| 白名单与容器 | 仅允许 `BeamExcavation.natural`（15 种自然方块）+ `COBBLESTONE` + `OAK_LOG`；凡自身或 6 邻格存在 `BlockEntity` 一律拒绝 | `StormLift.java:31-33, 47, 147`；`TendrilCut.java:298, 301` |
| 眼伤失能 | `StormEyeLedger.sample(world, head).dark()`（含 `UNVERIFIED`）在 `arm/valid/update` 全程 fail-closed | `StormBeam.java:44, 57, 96`；`StormEyeMask.java:49` |
| 防重吸挂钩 | `StageSupply.isProtectedFromSuction(BlockPos)` 已接入 `StormWork.clearCell`（`:116`）与 `outsideMouth`（`:252`），但保护表仅驻内存未落盘 | `StageSupply.java:125-137, 181-196` |

### 1.2 R2 环流供料、动态环容与仓储链路

| 组件 | 现状实证与未接线入口 | 代码位置 |
| --- | --- | --- |
| `StageSupply` 守恒不变量 | `reserve.packed() == 0 && reserve.size() == ids.size() - flights.size() - hands.size() - placed`，`DEFAULT_N_MAX = FlowPacket.LIMIT = 8192`，`OVERCAP_SHRED_TICKS = 20` | `StageSupply.java:28-35, 175-179` |
| `setRingCapacity(int)` | **生产零调用**（仅 `RingFlowLifecycleTests` 调用）；当前 `ringCapacity` 恒为 `0`，始终走旧版 `ingress + 400` 固定排空路径，从未触发 `PHASE_OVERCAP_SHRED` 与 `StormReserve.addDebris` | `StageSupply.java:110-114, 363-394` |
| `transitionPhase(UUID, int)` | **生产零调用**；可切换 `PHASE_ORBIT(0)..PHASE_LINED_DEFLECT(5)`，但每次调用立即执行一次完整 `persist()` | `StageSupply.java:311-342` |
| `FlowPath` 上升轨迹 | 实际无独立 `PHASE_PULL` 常量，拔地与上升由 `PHASE_ORBIT` + `age < enter` 隐式表达；`tumble()` 已实现前 `60%` 严格零翻滚与 `[0.76, 0.92]` 喉口压缩 | `FlowPath.java:18-24, 254-265, 273-363` |
| `/ringv3 seed` | 仅开发展示用（`RingShowcase.java:54-72`），直接向客户端发送伪造 `FlowPacket`，完全绕过 `TendrilCut` / `StageSupply` | `RingShowcase.java:54-72` |

---

## 2. 深挖暴露的核心缺陷与工程瓶颈（必须在设计期前置解决）

1. **瓶颈 A · `FlowBroadcast` 阶段切换引发全量快照风暴（严重网络风险）**  
   `FlowBroadcast.java:69-74` 在检测到已有单位 `member.unit.equals(unit)` 为 `false`（例如 `PHASE_ORBIT` → `PHASE_OVERCAP_SHRED` 修改了 `visual` 字段）时，会置 `full = true`，强制向所有观察玩家重发**全量名册**（满载 `8,192` 格 ≈ `200+ KiB`/玩家/刻）。一旦 R2 开启持续供料并触发周期性超限碎屑淘汰，将演变为每刻百 KB 级广播风暴。**必须改为增量 `removed + added` 差量更新**。
2. **瓶颈 B · `StageSupply.accept()` 在 `LIMIT = 8192` 处的碎屑缓冲死锁**  
   `StageSupply.java:292-295` 仅在 `flights.size() >= FlowPacket.LIMIT` 时调用一次 `evictOldestOrbit()` 并直接返回 `false`。而被标记为 `PHASE_OVERCAP_SHRED` 的单位仍占用 `flights` 槽位 `20` 刻，导致高容状态下持续背压卡死收料。**动态 `ringCapacity` 必须保留低于 `FlowPacket.LIMIT` 的碎屑缓冲余量（如 `cap <= LIMIT - SHRED_HEADROOM`），并在 `activeNonShred >= ringCapacity` 时提前温和淘汰**。
3. **瓶颈 C · `StormBeam` 单指令与 `TendrilCut` / `TendrilJournal` 单刻串行瓶颈**  
   `StormWork` 仅持有单个 `StormBeam` 字段（`:30`），`StormBeam` 仅持有单个 `Order`（`:27`），`StormStage.strike()` 在 `w.beam.armed()` 时拒绝新束（`:579`）；同时 `TendrilCut.attempted`（`:77, 257`）限制全结构每刻最多扣 1 格，`TendrilJournal` 为单 `.intent`/`.held` 文件对。三眼并发拆取必须引入 **3 眼并发槽位 + 共享格位占用表（防重挖）+ 公平轮转扣款调度**，同时严守 `TendrilJournal` 单待确认收据的崩溃安全语义。
4. **瓶颈 D · `StormLift` 单刻断链永久中止与延迟漂移**  
   `StormLift.safe()`（`:143`）在 `gameTime - paidAt > 1` 时永久中止整片拆取；且已扣方块的 `Peel.delay` 乐观写成 `queue.size() - 1`（`:133`），若 25 格任务在第 3 格中断，已扣 3 格会在原地以不可见空气形态悬停 22 刻后才飞离。且当前 `StormLift` 仅支持 1 格厚表层，尚未支持浅层连通整片与崩解协同；重启时未扣部分也无恢复策略。
5. **瓶颈 E · 同步落盘开销（`GrowthChunk.confirm` + `StageSupplyFile.write`）**  
   每扣 1 格都会同步触发：`TendrilJournal.prepare(force)` → `GrowthChunk.confirm(全区块序列化 + flushWorker + 回读比对)` → `TendrilJournal.commit` → `StageSupplyFile.write(全账本编码 + 双次校验 + 文件/目录 fsync + 回读比对)`。持续供料必须严格控制每刻最大扣款数（配合动态节流与区块局部性），避免触发 M5.2 服务端刻耗时 P95 超标。
6. **瓶颈 F · 配对玩家保护与架构行数红线**  
   - `StormStage.nearBond`（`:129-135`）目前只保护配对玩家及其载具/乘客，尚未校验站立在待拆方块上的配对玩家独立宠物（`OwnableEntity`）。
   - `tools/check_arch_fitness.py` 硬上限为 **600 行/文件**；`StormStage.java`（`809` 行）已锁死在历史棘轮中，`StageSupply.java` 已达 **`460 / 600`** 行（仅余 `140` 行）。新逻辑必须前置拆分为独立领域名词类（禁止 `Manager/Helper/Util` 后缀），严禁继续向 `StageSupply` 或 `StormStage` 堆代码。

---

## 3. 分阶段开发与单 PR 拆分规划（ZHCR Tier B 合规）

严格遵守“单 PR 单议题、依赖自底向上”原则，拆分为 **4 个独立可验收 PR**（涉及 `StageSupply` / `StormReserve` / `FlowBroadcast` / `FlowPacket` / `ROADMAP.md` 均触发 **Tier B**，每阶段合入前须通过 L1 云端全量 CI + L2 对抗复核 + 跨模型红队审计包审查）：

### 阶段 M6.2-A（PR-1）：整片脱离、弹性续拆与崩解原语
- **目标**：升级单束 `StormLift` 为受控整片剥离与升空崩解，修复 1-tick 断链与延迟漂移，补齐保护边界。
- **核心改动**：
  - 新建领域类 `BeamSlab.java`（承载浅层连通片体规划、材质/阻力分层预算与崩解批次元数据），保持 `StormLift.java` 精简。
  - 放宽 `StormLift.safe` 的单刻抖动容忍（引入有限宽限窗口而非 `> 1` 刻即永久废止），并在中途取消/受阻时按实际已扣格数修正残留 `Peel` 退耦延迟。
  - 在 `StormLift.safe` / `StormWork.clearCell` 补齐配对玩家独立宠物（`OwnableEntity`）站立支撑保护校验（与决策 011 对齐）。
  - 保持未加载区块、容器/方块实体、`isProtectedFromSuction` 与 `BreakEvent` 篡改的严格 fail-closed。
- **验收门禁**：新增多格整片剥离至 `done() == true`、中途遮挡弹性恢复、崩解阶段守恒、配对宠物站立保护的 Dedicated GameTest；`StormLiftTests` 全绿且 `StageSupply` / `StormStage` 行数不增反稳。

### 阶段 M6.2-B（PR-2）：三眼多束并发与跨束防重挖仲裁
- **目标**：解除 `StormBeam` 单指令限制，支持三颗头独立或重叠区域并发牵引拆取，保证零双扣、零吞料与重启账本一致。
- **核心改动**：
  - 扩展 `StormBeam` 支持 3 眼并发槽位（`Order[3]`，对应 `head = 0, 1, 2` 与 `group = 10, 12, 14`），并解除 `StormStage.strike()` 对他眼已武装光束的互斥阻塞。
  - 新建 `BeamClaim.java`（格位级占用租约表，跨 3 眼与触手共享，防止重叠光束对同一方块重复排队或并发扣款）。
  - 在 `StormWork.tick` 对三眼待扣队列执行确定性轮转调度（遵循 `TendrilCut` 单刻/单待确认收据的崩溃安全约束），并补齐在途整片任务重载后的确定性清理与已扣物料零丢块对账测试。
- **验收门禁**：新增三眼同时拆取相邻/重叠地形、单眼受损独立熄灭不影响其余两眼、跨束争抢零双扣、重载后已扣/未扣账本零误差的 Dedicated GameTest。

### 阶段 R2-A（PR-3）：动态环容驱动、8192 碎屑缓冲与 `FlowBroadcast` 增量修补
- **目标**：打通 R2 环容驱动核心与网络/缓冲区前置缺陷，让 `StageSupply` 正式脱离 `ringCapacity == 0` 的旧排空模式。
- **核心改动**：
  - 修复 `FlowBroadcast.java:69-74`：当单位 `UUID` 不变而 `visual` 等属性变化时，改为发送精确的 `removed + added` 增量包，仅在超出阈值或心跳周期时退回全量快照。
  - 新建 `RingCapacity.java`：按风暴尺幅（`divisor`）与阶段计算目标 `ringCapacity`（严格约束在 `[1, FlowPacket.LIMIT - SHRED_HEADROOM]`，且仅在目标值变化时调用 `StageSupply.setRingCapacity` 避免冗余 fsync）。
  - 在 `StageSupply` 完善高容背压与 `PHASE_OVERCAP_SHRED`（20 刻哑光暗灰缩放）→ `StormReserve` 原生/碎屑双桶入仓闭环；在 `StageSupply.save/read` 评估并明确 `knockdownProtection` 跨重启策略（或显式记录其非持久化边界）。
- **验收门禁**：新增动态扩容/缩容、满载不死锁、超限碎屑双桶守恒 `Δ == 0`、`FlowBroadcast` 阶段切换零全量风暴（字节数与帧包计数断言）的 Dedicated GameTest。

### 阶段 R2-B（PR-4）：零 `/ringv3 seed` 真实地形持续喂料与 1∶1 实流实拍验收
- **目标**：将 `StormLift` / `StormBeam`（M6.2）与 `TendrilCut` 持续喂料全面接入运行中的 `StageSupply` + `RingCapacity`，脱离 `/ringv3 seed` 跑通真实 1∶1 环流闭环。
- **核心改动**：
  - 打通 `StormWork` 持续供料节流策略（绑定 M5.2 每刻落盘/CPU 预算），确保真实地形块经 `TendrilCut` → `StageSupply.receive` → `FlowPath` 前 60% 零翻滚拔地入环 → 超限退场入 `StormReserve` 全程自动运转。
  - 编写端到端 GameTest（全链路真拆取 → 真入环 → 真敲落防重吸 → 真超限入仓 → 冷重载守恒）与 1∶1 `EXACT` 无 `/ringv3 seed` 云端实流实拍脚本。
  - 回写 `ROADMAP.md` 中 M6.2 眼部牵引光束与 R2 验收证据。
- **验收门禁**：Cloud CI 全绿（`build` + `Dedicated GameTests` + 1∶1 `EXACT` 实流归档），确认零 `/ringv3 seed` 形成自然环流、全链路对账 `Δ == 0`、服务端/客户端刻耗时满足 M5.2 预算、视觉严守基线 v3 红线。

---

## 4. 架构门禁、风险分层与并行协作约束

- **与开放中 PR 的冲突隔离**：
  - PR #49（`PerfM65b1Walkthrough.java` / `ci_config.json`）、PR #54（`motion/ArmPath.java` 等）与本规划零文件重叠。
  - PR #52 修改 `ROADMAP.md` 与 `docs/INDEX.md`；本规划文档置于 `docs/guides/` 下无需修改 `docs/INDEX.md`，`ROADMAP.md` 仅做局部精准更新以将合并冲突降至最低。
- **不可触碰红线文件**：`StormTunnelTests.java`、`docs/decisions/0006-interception.md`、`docs/archive/snapshots/DECISIONS.md`；`FlowPacket.LIMIT == 8192` 不可扩大；`FlowRenderer` 保持零每单位 GC 分配、零 `setupNoFog()`、零矢量线框。
- **每阶段必跑本地门禁**：
  - `python3 -B tools/check_arch_fitness.py`
  - `python3 -B tools/check_repo_hygiene.py`
  - `python3 -B tools/gen_repo_map.py --check`
  - `python3 -B tools/check_pr_risk.py --base origin/main`（Tier B 阶段输出 `--audit-packet` 完成异构红队复核）
