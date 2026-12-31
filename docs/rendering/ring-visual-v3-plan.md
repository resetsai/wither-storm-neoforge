# 凋零风暴 · 方块环流视觉升华 v3 分阶段执行规范与防跑偏契约

**状态**：已获用户批准（GitHub Actions 云端优先闭环路线），**Phase A / B / C 已完成并推送，Phase D 执行中**
**工作分支**：`feat/ring-visual-v3`（干净分叉自 `main @ c9f0063`，绝不合入未审上游分支）
**不可变美术基线**：[`docs/rendering/ring-visual-baseline-v3.md`](ring-visual-baseline-v3.md)
**自动红线巡检工具**：[`tools/check_ring_visual_guardrails.py`](../../tools/check_ring_visual_guardrails.py)

本文件固化 `feat/ring-visual-v3` 的分阶段开发路径、文件修改白名单、阶段闸门、美术参考位置索引、M6.5a 逐格基线与纯云端视觉/视频验收标准，确保任何会话、任何代理在长周期开发或上下文压缩后都不会偏离不可变美术基线 v3 与 `AGENTS.md` 绝对红线。

---

## 0. 美术参考与唯一真相源位置索引（防跑偏必读）

开工、审片或调参前必须直接核对下列仓库内路径（**仓库内定稿文档为最高优先级唯一真相源**，云端历史草稿仅作概念图与动态片辅助参照，严禁反向覆盖仓库定稿）：

1. **环流不可变美术基线与玩法决策（仓库内）**：
   - [`docs/rendering/ring-visual-baseline-v3.md`](ring-visual-baseline-v3.md)：不可变美术基线 v3（五大视觉支柱、八态生命周期、色彩语法与红线）
   - [`docs/decisions/0012-ring-knockdown-replaces-grab.md`](../decisions/0012-ring-knockdown-replaces-grab.md)：决策 012（环带击落/爆炸震落 `KNOCKDOWN_FALL` 替代空手抓取）
   - [`docs/decisions/0010-pack-lighting.md`](../decisions/0010-pack-lighting.md)：决策 010（光影包光照、阴影与雾气兼容红线，禁用 `setupNoFog()` 与硬编码暖金）
   - [`docs/decisions/0003-wound-lining.md`](../decisions/0003-wound-lining.md) / [`0004-assimilation.md`](../decisions/0004-assimilation.md) / [`0005-full-size-intake.md`](../decisions/0005-full-size-intake.md) / [`0011-storm-protection.md`](../decisions/0011-storm-protection.md)
2. **光影、轮廓与环流构图参考（仓库内）**：
   - [`docs/art-reference-1201.md`](art-reference-1201.md)：主世界四时天光、牵引光锥层次与实机画面验收口径
   - [`docs/flex-flow-study.md`](flex-flow-study.md) 与 `docs/media/flow-study/`（`flowA.jpg`、`flowB.jpg`、`flowC.jpg`、`flowD.jpg`、`flowBetween.jpg`、`flowBlind.jpg`、`flowGap.jpg`）：远景宽带与近景错层留空对照
   - [`docs/flex-storm-light.md`](flex-storm-light.md) 与 [`docs/flex-storm-shadow.md`](flex-storm-shadow.md)：牵引光锥与 `StormShadow` 移动体素日食投影口径
   - [`docs/flex-storm-exact.md`](flex-storm-exact.md)、[`docs/flex-exact-renderer.md`](flex-exact-renderer.md) 与 [`docs/flex-exact-atlas.md`](flex-exact-atlas.md)：M6.5a 全身原格渲染・逐格表面（`EXACT`）规范
   - [`models/storm-v1/README.md`](../../models/storm-v1/README.md) 与 `models/storm-v1/previews/`：3,000 格整模建筑原稿轮廓与预览
3. **辅助视觉概念图与动态参考片（Google Drive，只读参照）**：
   - 文件夹 `凋零风暴-方块环设计与美术参考-20261230`（存放概念氛围图、四幕动态参考片及早期设计底稿 `ring-mechanics-and-art.md` / `open-questions.md`）

---

## 1. 机械防跑偏五道护栏

1. **阶段闸门（Stop-and-Gate）**：每完成一个阶段（Phase A / Phase B / Phase C / Phase D），必须停下提交阶段证据与指标核对并等待用户明确放行，严禁擅自跨阶段修改后续模块。
2. **分阶段文件修改白名单**：每个阶段仅允许改动下方明确列出的白名单文件；越界改动一律视为跑偏，由 `tools/check_ring_visual_guardrails.py --phase <阶段>` 机械拦截。
3. **永久禁区文件**：本分支全程禁止修改 `StormTunnelTests`、`docs/decisions/0006-interception.md`、`docs/archive/snapshots/DECISIONS.md` 或任何与环流视觉无关的模块；禁止直推或误切 `main`。
4. **不可变美术红线机械校验**：每次代码改动前后必跑 `python3 -B tools/check_ring_visual_guardrails.py --phase <阶段>`，强制校验：
   - 当前分支必须为 `feat/ring-visual-v3`；
   - `FlowPacket.LIMIT == 8192` 守恒上限未被破坏；
   - `FlowRenderer.java` 零 `setupNoFog`、零 `RenderType.lines()` / `DEBUG_LINES` / `LINE_STRIP` 辅助环线；
   - Phase A 起 `FlowRenderer.java` 零硬编码满天光 `LightTexture.pack(4, 15)`。
5. **数值、实拍截图与动态视频三验收**：除执行 `AGENTS.md` 全套构建与 GameTest 门禁外，必须逐项对照 [`docs/rendering/ring-visual-baseline-v3.md`](ring-visual-baseline-v3.md) 核对硬指标（5 层阶梯、18°–20° 倾角、25°–40° 暗窗、2–4t / 8–12t 滞后、真实世界光照与 `StormShadow` 投影），并通过真实客户端实拍截图与序列帧动态视频审片调优至最佳。

---

## 2. 不等待 `main` 与云端闭环策略

经核查，上游三个待审分支（`m65b-hygiene`、`m65a`、`m65b-part2`）与本分支全部目标类**零文件交集**；且 `m65a` 的 GL 4.3 Compute Shader 管线服务于 4,471 万面的风暴本体，而星环稳态上限为 `8192` 单元，无需阻塞等待。

1. **接口预对齐（零改动自动承接 4070 红利）**：
   - 远景深度投影统一调用现有 `StormDepth.project(proj, v)`（`m65a` 升级了内部 50% C0 对数曲线但签名不变，日后合入 `main` 自动生效）。
   - Iris 开包与阴影分流统一通过 `main` 已就绪的 `StormPipeline` 与 `StormShadow.render(...)`，严格遵守 ADR 010，不注入自定义着色器。
   - `FlowRenderer` 热循环严格实行零 per-unit GC 分配（复用 `Matrix4f`/`Vector3f` 缓冲）、按层视锥保守剔除与远层体素合并 LOD，不依赖任何 NVIDIA 私有扩展。
2. **M6.5a 全身原格渲染 · 逐格表面硬基线（2026-12-30 锁定）**：
   - 后续所有视觉、渲染与 1:1 实拍开发一律以 **M6.5a 全身原格渲染、逐格表面**（`ROADMAP.md` #4、[`docs/flex-exact-renderer.md`](flex-exact-renderer.md)、[`docs/flex-exact-atlas.md`](flex-exact-atlas.md)）为准：运行期使用 `-Dwitherstorm.detail=EXACT`，不论距离以真实体素逐面确定轮廓、材料、空隙、共享角点与变形权重（覆盖原稿 44,712,048 个暴露单位面，`OVERVIEW`/`STANDARD`/`FINE` 仅作过渡与回退），1:1 + 光影包近景保持 1×1 原版方块图集逐格展开。
   - 离线几何与逐格不变量通过 `python3 tools/check_storm_exact.py` 与 `python3 tools/check_storm_stream.py` 校验；软件光栅（`llvmpipe`）仅验收几何正确性与相对开销，RTX 4070 Laptop 8GB 绝对帧率单独留作真机验收。
3. **GitHub Actions 云端优先闭环（2026-12-30 批准启用）**：
   - 本仓库为公开仓库，重算力编译、360+ 全量 GameTest、8192 满载性能采集、以及无头客户端双尺度（1:32 中近景 + 1:1 `EXACT` 全尺寸）四路光影实拍与动态视频渲染，全部优先卸载至 **GitHub Actions 4 核 16 GB 并行云机**（合并前临时并行工作流已收口回 `.github/workflows/build.yml`）。
   - 验证代码本身（`src/flexTests/`、`src/flexShowcase/`、`tools/recipes/*.txt`、`tools/check_*.py`、`.github/workflows/*.yml`）均可直接修改提交并 `git push` 触发云端自动编译与并行验证；当前云机仅负责代码编辑、秒级护栏/单测与 Artifact 审片。
   - **安全隔离**：GitHub/Kaggle Token、私有存档与临时拉取的第三方 JAR/光影包绝不写入 Git 仓库或持久记忆。
4. **上游合入后收口（非阻塞）**：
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
  - 增量测试与开发态展示（不进正式 jar）：`FlowFlightTests.java`、`RingFlowLifecycleTests.java`、`src/flexShowcase/java/io/github/resetsai/witherstorm/flex/RingShowcase.java`、`tools/recipes/ring-v3-*.txt`
  - 护栏、CI 与验收文档：`tools/check_ring_visual_guardrails.py`、`docs/rendering/ring-visual-*.md`、`docs/archive/reports/ring-visual-v3-phase-d-report.md`
- **5 项硬交付**：
  1. **双尺度四路光影实拍图集（活体风暴 `/flex storm idle` + `/flex storm pull`，禁用静态 `bind`）**：固定远景（`1:1 EXACT`）+ 中近景（`1:32`），完整动态凋零风暴 + 五层星环同框实拍原版正午 / 原版暴风阴雨 / 原版深夜（稳态 vs 战局品红）/ Iris + Sodium + MakeUp Ultra Fast 9.6b 黄昏（含地面方解石参照坪 `StormShadow` 移动体素日食投影），外加 `main` 基线同机位 Before/After 对照。
  2. **动态视频录制与审片调优闭环**：按固定游戏刻抓取连续序列帧并编码 MP4 视频，重点审视五层开普勒差分转速、25°–40° 暗窗掠过节奏、翻滚惯性渐变、五层引力滞后与活体触手穿环尾流；结合图片与视频对照 [`docs/rendering/ring-visual-baseline-v3.md`](ring-visual-baseline-v3.md) 积极迭代调参重拍至最佳效果。
  3. **真实玩法链路端到端实拍**：执行真实 `/flex storm pull` 拔地入环（三道斜向牵引光束）并截屏验证。
  4. **8192 满载同条件 CPU/GC/带宽对照**：与 `main` 基线同条件量化对比。
  5. **最终门禁**：`python3 -B tools/check_ring_visual_guardrails.py --phase D` + `./gradlew -Pflex verifySableRelease build` + 360+ GameTests + 全部 Python 单测全绿，并实时同步至云端 `feat/ring-visual-v3`。

### Post-Merge 收口（Phase D 结束且上游合入 `main` 后，本分支收尾阶段）
- **动作**：将 `feat/ring-visual-v3` 零冲突 rebase/merge 对齐至包含上游 `hygiene → m65a → part2` 的最新 `main`，复跑构建、护栏与全套 GameTests 全绿，发起 PR 合入 `main`（并按 `ROADMAP.md` 交接规则勾选/更新 M6.3 相关证据）；未来有 RTX 4070 Laptop 8GB 真机时按需补测绝对 GPU 帧率与 `EXACT` 本体同框，无需返工业务代码。
