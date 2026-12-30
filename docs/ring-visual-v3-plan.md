# 凋零风暴 · 方块环流视觉升华 v3 分阶段执行规范与防跑偏契约

**状态**：已获用户批准（不等待 `main` 合入、纯云机闭环路线），已正式开工（Phase A 进行中）
**工作分支**：`feat/ring-visual-v3`（干净分叉自 `main @ c9f0063`，绝不合入未审上游分支）
**不可变美术基线**：[`docs/ring-visual-baseline-v3.md`](ring-visual-baseline-v3.md)
**自动红线巡检工具**：[`tools/check_ring_visual_guardrails.py`](../tools/check_ring_visual_guardrails.py)

本文件固化 `feat/ring-visual-v3` 的分阶段开发路径、文件修改白名单、阶段闸门、4070 优化接口承接策略与纯云机验收标准，确保任何会话、任何代理在长周期开发或上下文压缩后都不会偏离不可变美术基线 v3 与 `AGENTS.md` 绝对红线。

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
5. **数值与云机实渲染双验收**：除执行 `AGENTS.md` 全套构建与 GameTest 门禁外，必须逐项对照 [`docs/ring-visual-baseline-v3.md`](ring-visual-baseline-v3.md) 核对硬指标（5 层阶梯、18°–20° 倾角、25°–40° 暗窗、2–4t / 8–12t 滞后、真实世界光照与 `StormShadow` 投影）。

---

## 2. 不等待 `main` 与纯云机闭环策略

经核查，上游三个待审分支（`m65b-hygiene`、`m65a`、`m65b-part2`）与本分支全部目标类**零文件交集**；且 `m65a` 的 GL 4.3 Compute Shader 管线服务于 4,471 万面的风暴本体，而星环稳态上限为 `8192` 单元，无需阻塞等待。

1. **接口预对齐（零改动自动承接 4070 红利）**：
   - 远景深度投影统一调用现有 `StormDepth.project(proj, v)`（`m65a` 升级了内部 50% C0 对数曲线但签名不变，日后合入 `main` 自动生效）。
   - Iris 开包与阴影分流统一通过 `main` 已就绪的 `StormPipeline` 与 `StormShadow.render(...)`，严格遵守 ADR 010，不注入自定义着色器。
   - `FlowRenderer` 热循环严格实行零 per-unit GC 分配（复用 `Matrix4f`/`Vector3f` 缓冲）、按层视锥保守剔除与远层体素合并 LOD，不依赖任何 NVIDIA 私有扩展。
2. **纯云机全流程闭环**：
   - 逻辑、守恒与相对性能通过云机编译、单测、GameTest 与 8192 单元微基准闭环验收。
   - 四路光影与视觉基线通过云机 `xvfb-run` + Mesa `llvmpipe` 无头实渲染闭环验收（与 `docs/flex-exact-renderer.md` 规定的云端正确性验收口径一致）。
3. **上游合入后收口（非阻塞）**：
   - 待上游 PR 合入 `main` 后，将 `feat/ring-visual-v3` 零冲突 rebase/merge 至最新 `main`；未来具备 RTX 4070 真机时仅补测绝对 GPU 帧率与 exact 本体同框，无需返工业务代码。

---

## 3. 四阶段递进切片与白名单

### Phase A · 纯客户端零协议视觉跃迁
- **允许修改白名单**：
  - `src/flex/java/io/github/resetsai/witherstorm/flex/FlowPath.java`
  - `src/flex/java/io/github/resetsai/witherstorm/flex/FlowReplica.java`
  - `src/flex/java/io/github/resetsai/witherstorm/flex/FlowRenderer.java`
  - `src/flex/java/io/github/resetsai/witherstorm/flex/StormView.java`（仅接入 `StormShadow` 阴影回调）
  - `src/flexTests/java/io/github/resetsai/witherstorm/flex/FlowFlightTests.java`
- **禁止触碰**：`FlowPacket.java`、`StageSupply.java`、存档格式、`StormTunnelTests`。
- **交付内容**：5 层 19° 倾斜阶梯环 + 3–5 潮汐弧段 + 25°–40° 暗窗 + 2×2/3×2 锁相块群 + ±1.5° 层间进动 + 翻滚惯性渐变；`FlowReplica` 本地 12-tick 中心队列零带宽实现五层引力滞后；`FlowRenderer` 移除 `LightTexture.pack(4, 15)` 改用真实世界光照，接入 `StormDepth.project` 与 `StormShadow` 移动体素日食，并落位零分配热循环与视锥/LOD 裁剪。
- **门禁**：`python3 -B tools/check_ring_visual_guardrails.py --phase A` + `AGENTS.md` 必跑门禁。

### Phase B · 轻量视觉元数据扩展（三段式反照率染蚀）
- **允许修改白名单**：Phase A 白名单 + `FlowPacket.java`、`FlowBroadcast.java`。
- **交付内容**：在 `FlowPath.Unit` / `FlowPacket` 中增加 2 字节轻量外观/状态位（零库存、零 NBT，严守 `LIMIT = 8192`）；`FlowRenderer` 实装外环 35%–50% 原地形斑驳 → 深黑曜紫渐染 → 品红战局独占 → `0.3x` 哑光暗灰入仓。
- **门禁**：`python3 -B tools/check_ring_visual_guardrails.py --phase B` + `AGENTS.md` 必跑门禁。

### Phase C · 服务端八态守恒闭环与玩法交互
- **允许修改白名单**：`StageSupply.java`、`StormReserve.java`、`WoundFront.java`、`TissueRepair.java`、`StageHand.java` / 击落相关类 + 新增独立增量 GameTest（严禁修改 `StormTunnelTests`）。
- **交付内容**：取消 `CIRCULATE = 400`，改为 `N_max` 淘汰与双桶 `StormReserve`；打通咽喉 ~0.3s 顿挫分流、决策 003 玻璃防抖（`LINED_BLOCKED` + 0.5 格微体素火花弹回）、决策 012 `KNOCKDOWN_FALL`（继承切向速度 + 3–5s 防秒吸）。
- **门禁**：`python3 -B tools/check_ring_visual_guardrails.py --phase C` + 全套 `AGENTS.md` 门禁与 GameTest。

### Phase D · 云机四路光影与性能闭环验收
- **动作**：在云机使用 `xvfb-run` + Mesa `llvmpipe` 完成原版（正午/阴天/深夜）与 Iris 开包（黄昏 + 移动体素日食）四路同机位视觉验收、8192 单元同条件 CPU/GC 性能对照与全套 `AGENTS.md` 门禁。

### Post-Merge 收口（上游合入 `main` 后，非阻塞）
- **动作**：将 `feat/ring-visual-v3` 零冲突对齐至包含 `hygiene → m65a → part2` 的最新 `main`，验证基线编译与全套测试全绿；未来有 RTX 4070 真机时按需补测真机 GPU 绝对帧率与 exact 本体同框。
