# 凋零风暴 · 本体动作、光束与材质质感演进计划（V1a–V4，弹性阶段制）

**状态**：`V1a–V4` 代码实现与云端 `EXACT` 6 机位（5 主机位 + 1 灰烬近景机位）回归已闭合（本地 RTX 4070 L3 硬件帧率与 `exactVerify=true` 21/21 回读终审暂缓，待本地 GPU 恢复后补测）
**基线锚点**：`main @ 19234f6`（已合入 #53、#54、#55、#56、#58、#61；M6.5a 全身原格 `EXACT` 渲染基线已闭环）
**核心约束**：[`docs/decisions/0007-authored-model.md`](../decisions/0007-authored-model.md) · [`docs/decisions/0008-motion-and-reach.md`](../decisions/0008-motion-and-reach.md) · [`docs/decisions/0010-pack-lighting.md`](../decisions/0010-pack-lighting.md)

本文件作为凋零风暴**本体视觉与动作优化（M6.4a）**的正式演进计划，聚焦四件事：**中颌蒙皮平滑、腹部触手解冻与巨臂消折、牵引光束故事模式化、以及黑曜石暗黑材质与洋红眼色重塑**。所有阶段均采用“目标 + 量化与实拍门禁 + 动态调整触发器”的弹性机制，不写死参数；每阶段完成后根据真实 `EXACT` 画面与数值审计结果决定微调、触发弹性子项或进入下一阶段。

## 1. 不可变红线与范围边界

1. **原版模型本体 100% 锁定（ADR 007）**：`models/storm-v1/data/blocks.svol.gz` 与 `models/storm-v1/data/volume.json` 绝对不改；禁止章鱼式有机流线 S 型重塑，所有动态必须保持《Minecraft: Story Mode》体素黑曜石巨物的方块棱角与重量感。
2. **严格遵守 ADR 010（绝不接管天空、雾或天气）**：任何阶段都不修改主世界天空、不接管原版雾效、不改天气、不写世界光照值、不做第三方光影包专属魔改。压迫感全部靠**本体动作重量、光束戏剧节奏、黑曜石明暗反差与暗紫边缘光**立起来。
3. **核心底层架构零推翻**：不更换双站点 `nlerp` 蒙皮公式（`StormFrame.deform` / `storm_body.vsh` / `storm_unpack.glsl`），不改 GPU 3-Pass 剔除管线、SSBO 布局、`witherstorm:body_v1` 存档维度与网络协议；只对已查证的精准切口动刀。
4. **严格业务与文件隔离**：**完全不触碰环流（`Flow*`、`StageSupply*` 等，归属独立 R0–R4 路线图）**、**不管测试用方解石平台**，并严格遵守保护文件禁区（`StormTunnelTests`、`docs/decisions/0006-interception.md`、`docs/archive/snapshots/DECISIONS.md`）。
5. **单 PR 单议题与真机口径**：严格按 [`docs/industrial-standards.md`](../industrial-standards.md) 分短命分支、单 PR 单议题推进，合入前统一对接最新 `main`；常驻视觉基线为 **M6.5a 全身原格（`-Dwitherstorm.detail=EXACT`）** 活体动画；在本地 RTX 4070 暂不可用期间，几何/动作/光束/色彩与昼夜可读性验收全面由 **GitHub Actions 云端无头客户端（`Xvfb + Mesa llvmpipe`，`-Pdetail=EXACT`）** 执行（配方 `tools/recipes/storm-m64a-5cam-exact.txt` + 探针 `tools/m64a_visual_probe.py`），硬件帧率与 Iris+MakeUp 9.6b 四路终审延后至本地 GPU 可用时补测。

## 2. 视觉优化核心标杆（对齐《故事模式》观感）

本套视觉优化不是零散调参，而是围绕四个可观测、可对比的视觉支柱协同推进：

| 视觉支柱 | 当前实测痛点（基线） | 目标视觉效果（《故事模式》标杆） |
| --- | --- | --- |
| **1. 体素触手重量感与鞭浪** | `G4–G9` 腹臂四层死区 + `ArmRoam` 83% 覆盖 + `ArmLanes` 100% 锁死，首自由站 1200t 仅动 8–11 格，根到梢相移 `<60°` 甚至倒挂；巨臂 `arm_w` 第 3 段 `w/L=2.812` 内弯出 V 型折痕 | 保留方块阶梯轮廓，由根到梢形成 `90°–150°` 正向鞭浪滞后与非对称错拍；巨臂 `SWEEP`/`HURT` 峰值圆顺过渡、零尖锐折痕；躯干与三头恢复低频呼吸与独立张望 |
| **2. 牵引光束戏剧节奏** | 待机 `eye >= 0.068` 打满 `0.064` 阈值，3 条 5,200 格激光柱常亮；`BITE` 时 `eye` 反而 `+0.34`，光束与咬合打架 | 四段式生命周期：**待机潜伏**（眼部暗紫微光、无常亮粗柱）→ **蓄力前摇**（眼面率先飙亮预警）→ **`PULL`/`SWEEP` 锁束爆发**（白粉亮芯 + 紫红宽锥）→ **`BITE`/`HURT` 瞬间切光**（突出白牙咬合与受击反馈） |
| **3. 黑曜石暗黑层次与眼色** | `storm_body.fsh` 高环境光底色 `(0.88, 0.86, 1.13)` 把黑曜石洗成灰紫塑料；`rim` 仅 `0.048`；眼充能加 `(+0.17, +0.48, +0.28)` 偏青绿 | 压暗基调但不死黑，靠面朝向 + AO 保留每格黑曜石棱角；拉高暗紫边缘光（`rim`）让巨物在晴天/阴天/黑夜均立出立体压迫剪影；眼色回归纯正洋红/紫红，紫纹缝隙与白牙清晰分层，原生 `pass=0` 与 Iris `pass=1` 色彩统一 |
| **4. 轻量本体灰烬点缀（可选）** | 本体周边空气静止，缺少“正在吞噬与崩落”的颗粒感 | 仅在玩家近距且风暴活跃时，于本体周边生成低密度飘落黑曜石灰烬/暗紫微粒；**零天空/零雾/零天气干预** |

## 3. Gemini 4 Neon 多代理弹性协作机制

针对 **Gemini 4 Neon** 主控 + 并行只读子代理的特性，采用 **Hub-and-Spoke（单写主控 + 2–3 路只读并行审计）** 模式，杜绝多代理并发改同一文件导致的冲突与漂移：

| 角色 | 职责与权限 | 典型产物 |
| --- | --- | --- |
| **主控代理（Self）** | 独占代码修改、短命分支 / `git worktree` 隔离、编译、离线/GameTest/实拍调度与阶段裁决 | 最小切口补丁、单 PR 证据包、同机位对比 |
| **子代理 A · 数学与不变量审计**（只读） | 动手前与改后并行核查 `StormArmAudit`、`StormSpatialAudit`、`StormHeadTests`、`StormAimTests` 与 Java 21 遥测 | 量化指标表、边界反例、参数敏感度 |
| **子代理 B · 视觉与故事模式对照**（只读） | 对活体 `EXACT` 实拍抽帧、`tools/m64a_visual_probe.py` 运动热力图分析，按下方 5 主机位 + 1 灰烬近景机位（共 6 机位）标准剧本对照《故事模式》挑刺 | 逐帧视觉缺陷清单、动态调参建议 |
| **子代理 C · 回归与兼容护栏**（只读） | 核验 `exactVerify` CPU/GPU 21/21 一致性、Iris/Sodium 双路径对齐、`check_repo_hygiene` / `check_arch_fitness` 与禁区零触碰 | 兼容风险报告、放行/拦截结论 |

**每阶段标准弹性节拍（Probe → Patch → Gate → Review → Adapt）**：
1. **Probe（前置探针）**：先由只读子代理测出基线硬数据（如 `StormArmAudit.dock()` 余量、当前 5 机位 `EXACT` 基准帧），再定具体改法。
2. **Patch（最小切口）**：主控代理在独立分支做最小范围改动，确保可随时无痛微调或回滚。
3. **Gate（双轨门禁）**：离线数学审计 + 活体 `EXACT` 6 机位（5 主机位 + 1 灰烬近景机位）实拍 + `tools/m64a_visual_probe.py` 运动热力图与人工目视审片全部通过。
4. **Review & Adapt（复盘并动态调整）**：向项目方展示同机位 Before/After 实拍和量化对照，由项目方拍板**合入 / 微调一轮 / 触发弹性子项 / 调整下一阶段重点**；在审片等待窗口，可提前派只读子代理预检下一阶段依赖链。

### 标准 6 机位视觉回归剧本（5 主机位 + 1 灰烬近景机位，共 17 帧）

1. **机位 1 · 全身正面远景（`IDLE` / `PULL`）**：核对整体暗黑轮廓、`rim` 剪影、三眼与光束开关层次。
2. **机位 2 · 3/4 侧面低仰角（`IDLE` 连续帧 + MHI 热力图）**：核对腹部 6 条触手根到梢的鞭浪幅度、错拍与非僵硬感。
3. **机位 3 · 巨臂高曲率特写（`SWEEP` / `HURT` 峰值）**：核对 `arm_w`/`arm_e` 内弯连续锥度与零 V 型尖折。
4. **机位 4 · 中头近颌特写（`BITE` 张口 → `t=65..74` 咬合峰值）**：核对 `CentralJaw` 无台阶、白牙清晰、咬合期零光束穿帮。
5. **机位 5 · 蓄力切束时序对照（`IDLE` → `PULL` 蓄力 → `PULL` 锁束 → `HURT`）**：核对眼部前摇亮起、光束爆发、受击熄灭的完整节奏与纯正洋红眼色。
6. **机位 6 · 近景仰视灰烬检查（`M64a_Cam6_AshNear`）**：核对全尺寸（`divisor=1`）下 `StormAshView` 飘落黑曜石灰烬与暗紫微尘可见性及 ADR 010 零天空/雾侵入。

## 4. 弹性阶段计划（V1a–V4）

### V1a · 中颌蒙皮台阶修复（已合入 `#53` / `2055d90`）

- **为什么单独拆出**：与触手运动学完全零耦合、仅改 1 个文件、回归面仅限 `StormHeadTests` 与 `StormSpatialAudit`，先独立合入可立刻消除中颌 `y=-152, z=-126` 处 `-0.060819`（`-2.12°/格`）硬跳变，不因后续触手多轮调参被拖住。
- **实际触碰面**：`CentralJaw.java`（`#53` / `2055d90`，`main @ 19234f6` 位于 L45–57 添加 `BLEND=4` 三次 smoothstep 过渡，`y < LOW` 分支位于 L79+；不动 `storm-v1-jaw.json`）。
- **退出门禁**：`StormHeadTests`、`tools/check_storm_heads.py`、`tools/check_storm_spatial.py` 与 `tools/check_repo_hygiene.py` 全绿，机位 4 近颌 `EXACT` 实拍平滑无台阶。

### V1b · 腹部 6 触手解冻与触手避让/平行传输校准（已合入 `#54` / `9d646d1` + `#61` / `19234f6`）

- **实际落地范围**：在 `#54` 中压低 `ArmRoam.java` 静态方位覆盖并提升 `StormScore.java` 腹部触手（`G4–G9`）摆幅增益、缩短 `StormFrame.java:68` 中 `G4–G9` 根部过渡除数（`.15 → .07`）；在 `#61` 中移除 `#54` 残留的 `StormFrame.java:119` `previous.slerp(rotation, .50)` 以恢复 `group >= 4` 未约束平行传输参考，收紧 `ArmLanes.java:19` `case 5` 避让平面消除 `SWEEP/24@88` 5/6 号触手重叠，并同步 `tools/StormArmAudit.java:354` 过渡除数。`ArmPath.java` 与 `StormBody.java` 经审计确认现有根段保护、躯干呼吸与三头独立周期已满足约束，本阶段零改动。
- **实际触碰面**：`ArmRoam.java`、`StormFrame.java`、`StormScore.java`（`#54`）；`ArmLanes.java`、`StormFrame.java`、`tools/StormArmAudit.java`（`#61`）。
- **退出门禁**：
  - `tools/check_storm_arms.py --strict --lanes` 零躯干接缝撕裂、零自交穿模（`folded=0 narrow=0 witnesses=0`）；
  - `StormHeadTests`、`tools/check_storm_heads.py`、`tools/check_storm_spatial.py`、`tools/check_storm_body.py --quick`、`tools/check_storm_roam.py` 与 `tools/check_repo_hygiene.py` 全绿；
  - Java 21 遥测显示 `G4–G9` 首自由站位移大幅提升、根到梢呈正向相移；
  - 机位 2 & 3 活体 `EXACT` 实拍 + MHI 热力图确认无僵硬直棍与尖锐 V 型折痕。
- **弹性调整触发器（不写死）**：
  - **触发器 1A（`G5`/`G8` 接缝余量回收）**：改前先跑 `StormArmAudit.dock()` 测实测余量；有安全余量才回收 `ArmPath` 向上取整多冻的约 3.5%，无余量则绝不动 `storm-v1.json`。
  - **触发器 1B（站点数温和加密）**：先以现有 26–30 站实拍；仅当腹臂仍有折线分段感时，才在 `<=48` 站（`StormRig.CAPACITY` 内，零 SSBO/6-bit 打包改动）做温和加密；若已流畅则直接跳过。

### V2 · 牵引光束与 `BITE` 生命周期对齐《故事模式》（已合入 `#55` / `2774762`）

- **目标**：在客户端将眼部自发光（`charge` 蓄力前摇）与牵引光束锥体（`power` 爆发锁束）解耦，实现“待机暗眼/微光 → 蓄力亮眼预警 → `PULL`/`SWEEP` 全功率锁束 → `BITE`/`HURT` 彻底熄灭”，不动 `StormBeam` 服务端权威与网络协议。
- **实际触碰面**：门控完全收口于客户端 `StormLightView.java:238-246`（`#55` / `2774762`）；`StormLightShape.java`、`StormHeads.java`、`StormHeart.java` 与 `StormDraft.java` 零改动。
- **退出门禁**：`StormAimTests`、`StormBarrierTests` 零回归；机位 1、4、5 实拍覆盖 `IDLE` / `PULL` 蓄力 / `PULL` 锁束 / `BITE` 峰值（`t=65..74`）/ `HURT`，咬合与受击期零光束穿帮。
- **弹性调整触发器（不写死）**：
  - **触发器 2A（待机辨识度滑杆）**：默认方案 A（待机无粗光束、仅留眼部微光）；若远景实拍需要更强视线提示，可无痛调成极低透明度间歇短锥，不影响服务端。
  - **触发器 2B（`StormDraft` 隔离保护，已生效）**：预检确认 `StormDraft.java:224` 直接调用 `StormLightShape.sample(..., true)` 计算服务端牵引，因此光束显隐门控完全收口于客户端 `StormLightView.java:238-246`。

### V3 · 暗黑黑曜石材质光影与洋红眼色双路径统一（已合入 `#56` / `9a37a9b` + `#61` / `19234f6`）

- **目标**：压低 `(0.88, 0.86, 1.13)` 灰紫塑料底色、强化黑曜石块面明暗对比与暗紫边缘光（`rim`）、消除眼部充能 `(+0.17, +0.48, +0.28)` 青绿偏色并回归纯正故事模式洋红/紫光；同步更新原生 GL（`pass=0`）与 Iris 光影包兼容路径（`pass=1`，768 项烘焙顶点色查表）。
- **实际触碰面**：`storm_body.fsh`、`StormBodyCompat.java`、`StormExactRenderer.java`、`storm_unpack.glsl`（`#56` / `9a37a9b`）；`storm_body.fsh:41` 近景图集主光统一（`#61` / `19234f6`）。
- **退出门禁**：机位 1、4、5 云端 `EXACT` 实拍无死黑、无青绿眼色、白牙与紫缝清晰、零 GL 错误；`exactVerify=true` 21/21 组实机回读与硬件帧率验收列为本地 L3 延后项。
- **弹性调整触发器（不写死）**：
  - **触发器 3A（昼夜动态受光评估）**：首轮以零性能成本静态双路径调色验收；仅在晴天/黄昏/黑夜三时辰实拍出现违和时，再评估是否给 `storm_body.fsh` 引入轻量世界光 uniform（并权衡与 Iris `pass=1` 的对称性）。

### V4 · 本体周边灰烬/暗紫微粒点缀（已合入 `#58` / `c71db58` + `#61` / `19234f6`，100% 遵守 ADR 010）

- **目标**：在 V1a–V3 全部实拍定型后评估——若仍希望增强风暴本体的崩落/吞噬微粒氛围，仅新增轻量客户端粒子发射器（在风暴活跃且玩家近距时，于本体周边生成有上限的飘落灰烬/暗紫微粒），**绝不接管天空、雾、天气或光照值**；若 V1a–V3 压迫感已达标可直接跳过。
- **架构约束说明（V3 `pass=1`）**：`StormBodyCompat.color()` 属于构建期烘焙的 768 项顶点色查表（传入原版 `POSITION_COLOR` 着色器），无视角方向输入，因此视角相关暗紫边缘光仅存在于 `pass=0` 原生 `storm_body.fsh`，`pass=1` 同步基础黑曜石明暗、白牙与洋红眼色，不做失真静态抬亮。
- **云端 `EXACT` 闭环验收记录**：
  - 离线严苛审计（`#61` / `19234f6`）：`tools/check_storm_arms.py --strict --lanes` 修复 `SWEEP/24@88` 5/6 号触手重叠（`NEAR 5/6 ratio: 0.6175 → 0.8845`），达成 `poses=352 cells=11096940 folded=0 narrow=0 witnesses=0 maxLengthError=1.09e-12`；`check_storm_roam` / `check_storm_body` / `check_storm_heads` / `check_storm_spatial` 与云端 `Dedicated GameTests`（Run `53021113551` 跑于字节等价 `952fb62`；Run `53022423984` / `53024535754` 跑于 PR #52，Base 12/12 + Flex 388/388）全绿。
  - 云端无头 `EXACT` 6 机位（5 主机位 + 1 灰烬近景机位）实拍（Run `53019892861`，采自 rebase 前字节等价提交 `18dce17`，7 个 M6.4a 文件与 `19234f6` SHA-256 逐字节一致；产出 17/17 PNG，配方 `tools/recipes/storm-m64a-5cam-exact.txt`）：
    - 机位 1 昼夜三时段（Noon/Sunset/Night）：人工目视确认暗黑黑曜石块面与暗紫 `rim` 剪影在黑夜星空下依然清晰可读，**触发器 3A 判定不触发**。
    - 机位 2 腹部触手 MHI 热力图：`tools/m64a_visual_probe.py` 实测 `total_active_pct=13.58%`（相邻帧对 `6.13%–11.22%`），人工目视确认 6 条触手根到梢摆动自然无折线，**触发器 1B 判定不触发**。
    - 机位 3 巨臂 `SWEEP`/`HURT` 峰值：人工目视审片确认弧度平滑无 V 型折痕。
    - 机位 4 `BITE`（`t=65..74`）与机位 5 蓄力/锁束/受击时序：全帧 `1280×720` 洋红像素掩码（包含本体紫边，故不单独量化眼眶蓄力亮度）实测 `Idle=1,674`、`Pull_Charge=1,582` → `Pull_Lock=111,990`（`12.15%` 光束爆发）→ `Hurt_Dim=1,688` / `BiteClose=2,582`，结合逐帧人工目视审片确认蓄力期无光束、锁束期全功率爆发、咬合与受击期零穿帮、中颌平滑无台阶，**触发器 2A 判定不触发**（眼部 ROI 独立定量与断言强化另由工具链小 PR 补齐）。
    - 机位 6 近景（`M64a_Cam6_AshNear`）与机位 4：人工目视审片确认全尺寸（`divisor=1`）下 `StormAshView` 飘落灰烬/暗紫微尘清晰可见，且主世界天空/雾/天气 100% 零侵入。
  - **延后项（L3 硬件补测）**：本地 RTX 4070 Laptop 8GB 四路光影帧率终审（原生 / Sodium / Iris 关包 / Iris + MakeUp 9.6b）与 `exactVerify=true` 21/21 实机回读，待本地 GPU 恢复后按 M6.5a 同口径补测闭合。
