# R4 触手穿环扰流与多人专用服压测：深度规划与单 PR 拆分方案

**基线锚点**：`main @ 236a970`（PR #83 R3 全身修复闭环 + PR #84 `StormTunnelTests` 区块就绪加固，501/501 Dedicated GameTests 全绿）
**开发分支**：按 PR 拆分独立短分支（`feat/r4-1-tentacle-wake`、`feat/r4-2-flow4-sync-replay`、`feat/r4-3-stress-closure`），依序合入 `main`
**关联追踪**：[路线图](../../ROADMAP.md)（R4 触手穿环扰流与多人专用服压测）、[R3 全身修复方案](r3-full-body-repair-plan.md)、[视觉基线 v3](../rendering/ring-visual-baseline-v3.md)、[决策 003（玻璃衬里）](../decisions/0003-wound-lining.md)、[决策 010（原版光影与雾效）](../decisions/0010-pack-lighting.md)、[决策 012（敲落取代抓取）](../decisions/0012-ring-knockdown-replaces-grab.md)、[决策 013（触手耦合曲率与 C¹ 蒙皮）](../decisions/0013-arm-kinematics-and-c1-skinning.md)

## 1. `main` 现状核实与 6 项核心工程缺口

基于 `main @ 236a970` 六路源码静态审计，R4 无需等待外部前置，但存在以下 6 项必须先化解的结构性缺口与已实锤缺陷：

| 编号 | 核实缺口 / 实锤缺陷 | 现状代码证据与精确数字 | R4 化解方向 |
| --- | --- | --- | --- |
| G1 | **`FlowPath` 无触手扰流，且双端渲染/命中易失同步** | `FlowPath.java`（`503` 行）仅有 5 层阶梯环、滞后 `LAG_TICKS = {2, 4, 6, 9, 12}` 与 `RepairArc`；`FlowReplica.java:212-226` 与 `RingKnockdown.java:115, 164, 234` 均未消费触手骨架；`StageSupply.pick`（`StageSupply.java:553`）仍用未滞后 `center` | 抽离纯无状态 + 4 刻胶囊快照环缓存内核（`TentacleCapsules` + `TentacleWake`），服务端与客户端同刻同帧采样，零 `flow4` 新增字节，`FlowPath.Unit` 保持 100% 不可变 |
| G2 | **`StageSupply.java` 行数触顶（`596 / 600` 行）** | `tools/check_arch_fitness.py:35` 硬上限 **600 行/文件**；`StageSupply.java` 仅余 4 行、`FlowPath.java` `503` 行、`StormExactRenderer.java` 已棘轮锁定 `608` 行 | 严禁在 `StageSupply` / `FlowPath` 内联重逻辑或触碰 `StormExactRenderer`；新增独立领域类（禁用 `Manager/Helper/Util/Service/Impl` 后缀） |
| G3 | **`flow4` 无客户端重同步通道，单次丢包黑屏长达 `100` 刻（`5.0 s`）** | `FlowReplica.java:97-101, 119-130` 遇 `base != revision` 或 UUID 冲突即调用 `forget()`，且无上行重同步包，只能干等 `BASELINE_INTERVAL = 100` 刻（`FlowBroadcast.java:19`） | 新增限流上行 `FlowResync` 包（参照 `StormScarPacket.Resync`），客户端异常时 1 RTT 自愈 |
| G4 | **100 刻全员惊群快照 + `256` 阈值 30× 放大 + 同刻多发 / 跳刻全员断连** | `FlowBroadcast.java:57, 120-123` 每 5 秒给全员同刻发 8,192 单位快照（`221–492 KiB`/人，10 人单刻 `2.2–4.9 MiB`，击穿 M5.2 `32 KiB/s`）；`DELTA_REPLACE_THRESHOLD = 256`（`:20, 107`）导致 `257` 单位变动（`3.1%`）退化全量；`StormWork.java:84, 92, 100, 361` 同刻多发；`StormWork.java:218` 单跳刻触发全局 `broadcast.reset()` | 取消 100 刻全员惊群基线改按需/错峰分页下发（每页 512–1,024 单位）；阈值改为 `max(256, roster / 4)`（保留 `roster=600` 边界测试）；同刻合并为单次 `publish`；单跳刻不清空 `FlowBroadcast` 观察者 |
| G5 | **高延迟（`150–400 ms` RTT）近战敲落必丢命中且误烧冷却** | `RingKnockdown.tryMeleeKnockdown`（`RingKnockdown.java:155`）仅回溯 `lag = 0..2` 刻（`0–100 ms`），而环块 `0.24–0.42` 格/刻在 3–8 刻内移动 `0.48–2.52` 格；`StormStage.java:217-223` 在校验命中前就写入 `RING_KD_SEQ` 与 `3` 刻冷却 | 扩展回溯上限至 `MAX_REWIND_TICKS = 8`（`400 ms`），同步将 `CENTER_HISTORY` 由 `16` 扩至 `24` 刻（`12 + 8 = 20 < 24`）；`RingKnockdownPacket` 携带经校验的 `sampleTick` 与 `aimRay`（`|eye - serverEye| <= 2.5`）；保持 `immuneToKnockdown` 按服务端当前刻判定；冷却仅在有效尝试后消耗 |
| G6 | **缺少针对 `flow4` 8,192 满载的双客户端专用服压测门禁** | `tools/check_flex_perf.py` 面向 `FramePacket` 房间/机械臂（硬编码 `chunks in (2, 4)`），未覆盖 `flow4` 带宽、远近切换、高延迟重放注入与 13 触手穿环零穿模 | 复用 `gradle/flex-server.gradle`（`127.0.0.1:39144`、禁 Sable UDP）与 `-PshowcaseGuest` 隔离双客户端，新建仅驻留 `src/flexShowcase/` 的 `R4StressHarness` 与两套机械门禁脚本（`check_r4_clearance.py` / `check_r4_stress.py`） |

## 2. 触手穿环几何与 `flow4` 带宽定量基线

### 2.1 13 条活动触手与 5 层环流的空间相交（缩放不变，1∶1 模型口径 `R = 3000`）
- **5 层环流带**（`FlowPath.java:50-64, 172, 459-464`）：`L1 = 3060`、`L2 = 3270`、`L3 = 3510`、`L4 = 3750`、`L5 = 3990`，倾角 `19.6°`（`TILT_SIN = 0.33545`），有效高度带 `Y ∈ [-596, 2092]`。
- **物理可达范围**（含 `StormBody` 最大水平平移 `dz <= 215`）：
  - `G02 arm_w`：最大伸展 `3983.2`（含摆动 `~4198`）→ **可穿入 L1–L4 及 L5 边缘**（静止 `maxR_xz = 2122.9`，仅活动摆动时穿环）。
  - `G03 arm_e`：最大伸展 `5048.1`（含摆动 `~5263`）→ **可穿入全部 L1–L5**（静止 `maxR_xz = 2630.4`）。
  - `G04–G09 whip_1..6`：最大伸展 `1063–1718`（含摆动 `~1933`）→ 距 `L1` 差 `> 1,100` 格，当前姿态下不触环。
  - `G16–G20 inner_01..05`：最大伸展 `465–754`（含摆动 `~969`）→ 距 `L1` 差 `> 2,000` 格，不触环。
- **采样与预算**：`TentacleCapsules` 统一读取 `StormFrame` 全部 13 条触手，先做 `minRadiusRatio = 0.90` 球壳粗剔除，再将相交臂降采样为每臂 `6–8` 根胶囊（共 `12–16` 根，半径 `max(r[i-1], r[i]) * 1.58 / divisor`）。经 AABB 粗剔除后，8,192 单位逐刻开销 **`~0.10–0.35 ms/tick`**（硬上限 `<= 0.50 ms/tick` 服务端、`<= 0.25 ms/frame` 客户端，热路径 **`0 B/tick`** 堆分配）。

### 2.2 `"flow4"` 线协议字节预算（`FlowPacket.LIMIT = 8192` vs. 1 MiB 载荷上限）
- 单包头部 `62 B` 典型（最大 `95 B`），`KIND_HIDE` `19–37 B`，`removed` 每项 `16 B`。
- 8,192 满载全量快照：常规 1∶1 轨道体素（`27 B/unit`）= **`221,246 B`（216.1 KiB，占 1 MiB 载荷上限 21.1%）**；含独立 `origin` + `target`（`60 B/unit`）= **`491,582 B`（46.9%）**；理论极端最坏（`101 B/unit`）= **`827,454 B`（78.9%）**。**单包绝不溢出 1 MiB**，主要瓶颈是多人同刻惊群与 256 阈值放大，由 G3/G4 化解。

## 3. 五项硬锁定架构契约（R4-D1 ~ R4-D5）

- **R4-D1 · 扰流纯函数与相位硬隔离**：`TentacleWake` 为纯无状态几何函数 + 4 刻胶囊环缓存（零客户端类依赖），**仅**在 `FlowPath.positionOrbit` 且 `unit.target() == null && phase == PHASE_ORBIT` 时生效；对 `PHASE_REPAIR_DIRECT`、`PHASE_REPAIR_RECALL`、`PHASE_LINED_DEFLECT`（ADR 0003 `0.5` 格玻璃面）和 `PHASE_OVERCAP_SHRED` 强制输出零偏移。扰流最大位移严格锁定 `2–3` 格、`~4` 刻单调衰减归零；遇 `null` 帧或非有限浮点必须返回零偏移、绝不抛异常（防止熔断 `StormShadow.java:46`）。
- **R4-D2 · 端到端确定性与时钟对齐**：服务端与客户端必须使用同一 `StormFrame` 胶囊快照与同一 `flowTick` 评估扰流（客户端不采用 `StormFootPhase` 最多 6 刻的本地脚相位偏移）；`FlowPath.Unit` 保持 100% 不可变，绝不将扰流偏移塞进 `flow4` 线协议，维持 `FlowPacket.LIMIT == 8192`。
- **R4-D3 · 敲落总量守恒 `Δ == 0` 铁律**：保持 128-bit `UUID` 键控与主线程原子移除 + `StageSupplyFile.commit`（`ATOMIC_MOVE` + `PreCommitException` 回滚），绝不引入可复用整数槽位 ID；高延迟回溯（`<= 8` 刻）仅放宽几何命中判定，`immuneToKnockdown` 始终按服务端**当前刻**判定。
- **R4-D4 · 专用服 M5.2 硬性能预算**：稳态样本 `>= 600` 刻且 `>= 29.99 s`；服务端平均 `TPS >= 19.0`，服务端 `tickMs` **P95 `< 40.0 ms`**、P99 `<= 50.0 ms`；宿主 JVM 堆峰值 `< 80%` `heapLimitMiB`；单玩家稳态下行 `<= 32,768 B/s`（`32 KiB/s`，冷进服分页突发单列报告）；客户端 `frameMs` P95 `<= 50.0 ms`（硬件 GPU 强门禁，云端 Mesa `llvmpipe` 单独标注软件光栅报告，绝不冒充 RTX 4070 实机帧率）。
- **R4-D5 · 云端双 Job 物理隔离**：将 **1∶1 `EXACT` 触手穿环实拍**与 **3 JVM（1 专用服 + 2 客户端）压力测试**拆为独立并行云端任务，避免两套 `llvmpipe` 软件光栅抢占 CPU 拖垮专用服 TPS。

## 4. 分阶段 PR 拆分规划（`R4-1` → `R4-2` → `R4-3`）

严格执行“单 PR 单议题、依赖自底向上”与 ZHCR Tier A/B 风险分级（Tier B PR 必须通过 `tools/check_pr_risk.py --base origin/main --audit-packet` 交由用户外部跨模型红队审定，绝不自认证合并）：

| 阶段 / PR | 核心交付 | 文件白名单 | ZHCR 分级 | 关键退出门禁 |
| --- | --- | --- | --- | --- |
| **R4-1**<br>13 触手穿环扰流内核 | 落实 G1/G2 与 R4-D1/D2：新建 `TentacleCapsules`（13 臂统一采样 + `0.90` 球壳粗剔除 + 每臂 6–8 胶囊）与 `TentacleWake`（4 刻有界 SoA 环缓存，0 GC，2–3 格斥力，~4 刻衰减）；接线 `FlowPath.positionOrbit`、`FlowReplica`、`RingKnockdown`、`StormWork` 只读透传；顺手对齐 `StageSupply.pick` 滞后中心（如不影响既有单测） | 新建：`TentacleCapsules.java`、`TentacleWake.java`、`TentacleWakeTests.java`、`tools/recipes/r4-1-tentacle-wake-exact.txt`<br>修改：`FlowPath.java`（`< 560L`）、`FlowReplica.java`、`FlowRenderer.java`（仅透传 `wakePose`）、`StormView.java`、`RingKnockdown.java`、`StormWork.java`、`docs/REPO_MAP.md` | **Tier B**（触及 `FlowRenderer.java` 渲染管线红区，需走 `--audit-packet` 外部红队审计） | `check_arch_fitness.py`、`gen_repo_map.py --check`、全量 Base + Flex Dedicated GameTests；`TentacleWakeTests` 断言：1) R3 保护态偏移 `== 0`；2) 位移 `<= 3.0` 格且 4 刻单调归零；3) 服务端-客户端坐标差 `<= 1e-6` 且命中一致；4) `null`/NaN 帧零异常；5) 热路径零 GC、`LIMIT == 8192` |
| **R4-2**<br>`flow4` 多人同步加固与高延迟敲落防重放 | 落实 G3/G4/G5 与 R4-D3：新增限流 `FlowResync` 上行包；取消 100 刻全员惊群基线，改为冷进服/重同步分页限流下发；动态替换阈值 `max(256, roster / 4)`；同刻合并单次 `publish`；单跳刻不触发全局 `broadcast.reset()`；`RingKnockdown` 扩回溯至 `8` 刻（`CENTER_HISTORY = 24`）+ `sampleTick`/`aimRay` 校验 + 冷却不误烧 | 新建：`R4SyncReplayTests.java`<br>修改：`FlowBroadcast.java`、`FlowPacket.java`、`FlexEvents.java`、`FlowReplica.java`、`StormWork.java`、`StormStage.java`、`RingKnockdown.java`、`StageSupply.java`（仅常量/极简接线，`<= 600L`） | **Tier B**（触及 `FlowBroadcast` / `*Packet` / `StageSupply`） | 全量 GameTests + `R4SyncReplayTests` 覆盖：8,192 满载、`256 vs 257`（`roster=600` 兼容）、远近 `96/112` 格滞回与跨维度、丢包 1 RTT 自愈、150–400 ms 高延迟有效命中、`Long.MAX_VALUE`/乱序/重复包 100% 拒绝且全程 `Δ == 0` |
| **R4-3**<br>专用服双客户端压测、1∶1 `EXACT` 实拍与 R4 闭合 | 落实 G6 与 R4-D4/D5：在 `src/flexShowcase/` 落地 `R4StressHarness`（绝不进发布 JAR）；新增 1∶1 `EXACT` 穿环实拍剧本与 4 阶段双客户端压测剧本（`R4_FULL_8192` → `R4_FAR_NEAR` → `R4_KNOCKDOWN_REPLAY` → `R4_SOAK_DRAIN`）；新增 `tools/check_r4_clearance.py`、`tools/check_r4_stress.py` 及 `--negatives` 负例单测；归档实拍/压测报告并回写 `ROADMAP.md` R4 | 新建：`R4StressHarness.java`（`flexShowcase`）、`tools/recipes/r4-tentacle-ring-exact.txt`、`tools/recipes/r4-stress-client-{a,b}.txt`、`tools/check_r4_clearance.py`、`tools/check_r4_stress.py`、`tools/test_check_r4_*.py`、`docs/archive/reports/ring-r4-closure-report.md`<br>修改：`tools/ci_config.json`（或独立压测 workflow）、`ROADMAP.md`（仅 R4 条目） | **Tier B**（触及 `ROADMAP.md` / CI 配置） | Cloud CI 全绿 + `check_r4_clearance.py`（`EXACT` `divisor=1`、`armsActive=13`、`hardClipCount=0`、`displacedUnits>0`、`fallback=false`）+ `check_r4_stress.py`（M5.2 预算全绿、`badPackets=0`、`lostBlocks=0`、`delta=0`、进程退出码全 0） |

## 5. 不可触碰红线与范围隔离

- **禁止修改保护文件**：`StormTunnelTests.java`、`docs/decisions/0006-interception.md`、`docs/archive/snapshots/DECISIONS.md`、`models/storm-v1/data/`、`StormExactRenderer.java`、`StormShadow.java`。
- **禁止范围蔓延**：R4 绝不修改 M6.4 触手 AI/运动求解（`ArmRoam`、`ArmLanes`、`CoupledCurvatureSolver`、`StormScore`、`StormFrame`）、绝不触碰 PR #49 / M6.5b 走查代码（`StormLandingLease`、`StormFloor`、`PerfM65b1Walkthrough`）、绝不阻断在本地 RTX 4070 **R0** 光影终审。
- **每个 PR 提交前必跑门禁**：
  - `git diff --check`
  - `python3 -B tools/ci_run.py validate`
  - `python3 -B tools/check_repo_hygiene.py`
  - `python3 -B tools/check_arch_fitness.py`
  - `python3 -B tools/gen_repo_map.py --check`（新增 `src/flex` 类后先跑 `--write`）
  - `python3 -B tools/check_pr_risk.py --base origin/main`（Tier B 附加 `--audit-packet`）
