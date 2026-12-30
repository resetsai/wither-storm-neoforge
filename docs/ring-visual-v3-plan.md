# 凋零风暴 · 方块环流视觉升华 v3 分阶段执行规范与防跑偏契约

**状态**：已获用户批准（不等待 `main` 合入、云机 + Kaggle 4 核 30 GB / T4 闭环路线），**Phase A / B / C 已完成并推送，Phase D 执行中**
**工作分支**：`feat/ring-visual-v3`（干净分叉自 `main @ c9f0063`，绝不合入未审上游分支）
**不可变美术基线**：[`docs/ring-visual-baseline-v3.md`](ring-visual-baseline-v3.md)
**自动红线巡检工具**：[`tools/check_ring_visual_guardrails.py`](../tools/check_ring_visual_guardrails.py)

本文件固化 `feat/ring-visual-v3` 的分阶段开发路径、文件修改白名单、阶段闸门、4070 优化接口承接策略与纯云端视觉/视频验收标准，确保任何会话、任何代理在长周期开发或上下文压缩后都不会偏离不可变美术基线 v3 与 `AGENTS.md` 绝对红线。

---

## 1. 机械防跑偏五道护栏

1. **阶段闸门（Stop-and-Gate）**：每完成一个阶段（Phase A / Phase B / Phase C / Phase D），必须停下提交阶段证据与指标核对并等待用户明确放行，严禁擅自跨阶段修改后续模块。
2. **分阶段文件修改白名单**：每个阶段仅允许改动下方明确列出的白名单文件；越界改动一律视为跑偏，由 `tools/check_ring_visual_guardrails.py --phase <阶段>` 机械拦截。
3. **永久禁区文件**：本分支全程禁止修改 `StormTunnelTests`、`docs/decisions/0006-interception.md`、`docs/DECISIONS.md` 或任何与环流视觉无关的模块；禁止直推或误切 `main`。
4. **不可变美术红线机械校验**：每次代码改动前后必跑 `python3 -B tools/check_ring_visual_guardrails.py --phase <阶段>`，强制校验：
   - 当前分支必须为 `feat/ring-visual-v3`；
   - `FlowPacket.LIMIT == 8192` 守恒上限未被破坏；
   - `FlowRenderer.java` 零 `setupNoFog`、零 `RenderType.lines()` / `DEBUG_LINES` / `LINE_STRIP` 辅助环线；
   - Phase A 起 `FlowRenderer.java` 零硬编码满天光 `LightTexture.pack(4, 15)`。
5. **数值、实拍截图与动态视频三验收**：除执行 `AGENTS.md` 全套构建与 GameTest 门禁外，必须逐项对照 [`docs/ring-visual-baseline-v3.md`](ring-visual-baseline-v3.md) 核对硬指标（5 层阶梯、18°–20° 倾角、25°–40° 暗窗、2–4t / 8–12t 滞后、真实世界光照与 `StormShadow` 投影），并通过真实客户端实拍截图与序列帧动态视频审片调优至最佳。

---

## 2. 不等待 `main` 与云端闭环策略

经核查，上游三个待审分支（`m65b-hygiene`、`m65a`、`m65b-part2`）与本分支全部目标类**零文件交集**；且 `m65a` 的 GL 4.3 Compute Shader 管线服务于 4,471 万面的风暴本体，而星环稳态上限为 `8192` 单元，无需阻塞等待。

1. **接口预对齐（零改动自动承接 4070 红利）**：
   - 远景深度投影统一调用现有 `StormDepth.project(proj, v)`（`m65a` 升级了内部 50% C0 对数曲线但签名不变，日后合入 `main` 自动生效）。
   - Iris 开包与阴影分流统一通过 `main` 已就绪的 `StormPipeline` 与 `StormShadow.render(...)`，严格遵守 ADR 010，不注入自定义着色器。
   - `FlowRenderer` 热循环严格实行零 per-unit GC 分配（复用 `Matrix4f`/`Vector3f` 缓冲）、按层视锥保守剔除与远层体素合并 LOD，不依赖任何 NVIDIA 私有扩展。
2. **云端分工闭环（当前云机 + Kaggle 4 核 30 GB / T4）**：
   - 逻辑、守恒、360+ GameTest 与 8192 满载 CPU/GC 性能对照在当前云机快速闭环。
   - 完整凋零风暴客户端双尺度（1:1 远景 + 1:32 中近景）四路光影实拍、Iris + Sodium + MakeUp Ultra Fast 9.6b 开包日食投影与动态视频渲染优先在 **Kaggle（4 核 30 GB RAM / T4）** 批处理完成，当前云机作为即时兜底。
   - **安全隔离**：Kaggle Token 与临时拉取的 Sodium/Iris/光影包绝不写入 Git 仓库、绝不写入持久记忆。
3. **上游合入后收口（非阻塞）**：
   - 待上游 PR 合入 `main` 后，将 `feat/ring-visual-v3` 零冲突 rebase/merge 至最新 `main`；未来具备 RTX 4070 真机时仅补测绝对 GPU 帧率与 exact 本体同框，无需返工业务代码。

---

## 3. 四阶段递进切片与白名单

### Phase A · 纯客户端零协议视觉跃迁（已完成并推送 `595a95c3`）
- **允许修改白名单**：`FlowPath.java`、`FlowReplica.java`、`FlowRenderer.java`、`StormView.java`、`FlowFlightTests.java`。
- **交付与验收**：5 层 19.6° 倾斜阶梯环 + 3–5 潮汐弧段 + 25°–40° 暗窗 + 2×2/3×2 锁相块群 + ±1.5° 进动 + 翻滚惯性渐变；`FlowReplica` 12-tick 滞后队列；`FlowRenderer` 真实世界光照 + `StormDepth.project` + `StormShadow` + 零分配热循环。356/356 GameTests 全绿，已获批准。

### Phase B · 轻量视觉元数据扩展（已完成并推送 `77a90e9c`）
- **允许修改白名单**：Phase A 白名单 + `FlowPacket.java`、`FlowBroadcast.java`。
- **交付与验收**：2 字节轻量外观/状态位（零库存/零 NBT，`LIMIT = 8192`）；11 种原版地形/风暴材质 + 三段式反照率染蚀 + 品红战局独占 + `0.3x` 哑光暗灰入仓。357/357 GameTests 全绿，已获批准。

### Phase C · 服务端八态守恒闭环与玩法交互（已完成并推送 `46425db6`）
- **允许修改白名单**：`StageSupply.java`、`StormReserve.java`、`WoundFront.java`、`TissueRepair.java`、`StageHand.java`、`RingFlowLifecycleTests.java`。
- **交付与验收**：`N_max` 淘汰与双桶 `StormReserve` 守恒（`Δ == 0`）、ADR 003 玻璃 0.5 格防抖（`LINED_BLOCKED`）、咽喉白名单分流、ADR 012 `KNOCKDOWN_FALL`（100% 切向速度继承 + 60–100t 防秒吸）。360/360 GameTests 全绿。

### Phase D · 双尺度四路光影实拍、动态视频审片调优与性能闭环验收（进行中）
- **允许修改白名单**：
  - 视觉微调：`FlowPath.java`、`FlowReplica.java`、`FlowRenderer.java`、`StormView.java`
  - 增量测试与开发态展示（不进正式 jar）：`FlowFlightTests.java`、`RingFlowLifecycleTests.java`、`src/flexShowcase/java/io/github/resetsai/witherstorm/flex/RingShowcase.java`、`tools/recipes/ring-v3-phase-d.txt`
  - 护栏与验收文档：`tools/check_ring_visual_guardrails.py`、`docs/ring-visual-*.md`
- **5 项硬交付**：
  1. **双尺度四路光影实拍图集**：固定远景（`1:1`）+ 中近景（`1:32`），完整凋零风暴 + 五层星环同框实拍原版正午 / 原版暴风阴雨 / 原版深夜（稳态 vs 战局品红）/ Iris + Sodium + MakeUp Ultra Fast 9.6b 黄昏（含地面方解石参照坪 `StormShadow` 移动体素日食投影），外加 `main` 基线同机位 Before/After 对照。
  2. **动态视频录制与审片调优闭环**：按固定游戏刻抓取连续序列帧并编码 MP4 视频，重点审视五层开普勒差分转速、25°–40° 暗窗掠过节奏、翻滚惯性渐变与五层引力滞后；结合图片与视频对照 `docs/ring-visual-baseline-v3.md` 积极迭代调参重拍至最佳效果。
  3. **真实玩法链路端到端实拍**：执行真实 `/flex storm pull` 拔地入环并截屏验证。
  4. **8192 满载同条件 CPU/GC/带宽对照**：与 `main` 基线同条件量化对比。
  5. **最终门禁**：`python3 -B tools/check_ring_visual_guardrails.py --phase D` + `./gradlew -Pflex verifySableRelease build` + 360+ GameTests + 全部 Python 单测全绿，并实时同步至云端 `feat/ring-visual-v3`。

### Post-Merge 收口（上游合入 `main` 后，非阻塞）
- **动作**：将 `feat/ring-visual-v3` 零冲突对齐至包含 `hygiene → m65a → part2` 的最新 `main`，验证基线编译与全套测试全绿；未来有 RTX 4070 真机时按需补测真机 GPU 绝对帧率与 exact 本体同框。
