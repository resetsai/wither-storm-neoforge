# 仓库规范与文档权威索引（Single Source of Truth）

本文件是 `resetsai/wither-storm-neoforge` 的**唯一文档总索引与权威层级裁决表**。所有人类贡献者与 AI 协作会话在接手、改码、审阅或新增文档前，须按本索引定位权威规范，避免误用历史快照或实验日志。

## 1. 权威层级与冲突裁决顺序

当不同文档之间出现口径差异时，严格按以下顺序裁决（编号越小优先级越高）：

1. **现行主线通过 CI 的代码、GameTest 与离线门禁脚本**（事实基线：`src/`、`tools/ci_run.py`、`tools/bind_storm.py`、`tools/check_*.py`、`tools/gen_repo_map.py`）。
2. **`docs/decisions/` 中最新 `Accepted` ADR**（不可变架构决策；若新决策取代旧决策，必须以新编号 ADR 显式声明取代范围，不得静默篡改旧 ADR）。
3. **活跃工程治理与 CI 契约**（[`AGENTS.md`](../AGENTS.md)、[`docs/REPO_MAP.md`](REPO_MAP.md)、[`docs/agent-engineering-guide.md`](agent-engineering-guide.md)、[`CONTRIBUTING.md`](../CONTRIBUTING.md)、[`tools/ci_config.json`](../tools/ci_config.json)、[`.github/workflows/build.yml`](../.github/workflows/build.yml)）。
4. **仓库内活跃领域规范（Tier 3）**（本索引第 4 节登记的架构、美术、渲染与玩法规范；仓库内定稿文档为最高优先级，**禁止**对外部网盘/草稿形成强制规范依赖）。
5. **历史快照与一次性实验证据（Tier 4）**（`ba06b9e` 冻结快照与 `docs/flex-*.md` / `docs/*.txt` 日志，**仅作历史证据与回归对照，不作为当前任务起点或最新基线**）。

## 2. 分层治理入口（Tier 0 & Tier 1）

| 层级 | 文件路径 | 定位与职责 | 维护状态 |
|---|---|---|---|
| Tier 0 | [`AGENTS.md`](../AGENTS.md) | AI 会话首读入口、十条绝对红线、提交前验收命令 | 活跃维护 |
| Tier 0 | [`README.md`](../README.md) | 面向用户的试玩指南、能力现状与构建入口 | 活跃维护 |
| Tier 0 | [`ROADMAP.md`](../ROADMAP.md) | M0–M6 里程碑验收总表（整项验收通过才可勾选） | 活跃维护 |
| Tier 0 | [`CONTRIBUTING.md`](../CONTRIBUTING.md) | 贡献流程、分支规范、检查矩阵与薄壳 CI 权限说明 | 活跃维护 |
| Tier 0 | [`.github/copilot-instructions.md`](../.github/copilot-instructions.md) | GitHub Copilot / 平台侧仓库精简约定入口 | 活跃维护 |
| Tier 0 | [`.github/pull_request_template.md`](../.github/pull_request_template.md) | 标准化 PR 验收模板（含 CI、渲染边界与审阅门禁） | 活跃维护 |
| Tier 1 | [`docs/INDEX.md`](INDEX.md) | 本文件：全库文档权威层级、ADR 总表与分类索引 | 活跃维护 |
| Tier 1 | [`docs/REPO_MAP.md`](REPO_MAP.md) | `src/flex` 核心可复用原语地图与完整类索引（自动生成，CI 强校验防过期） | 自动生成 |
| Tier 1 | [`docs/agent-engineering-guide.md`](agent-engineering-guide.md) | 三原则开发规范、代码风格、实机/云端验证流水线与实战避坑表 | 活跃维护 |
| Tier 1 | [`tools/ci_config.json`](../tools/ci_config.json) | 声明式云端 CI 配置（离线脚本、GameTest 开关、无头客户端剧本） | 活跃维护 |
| Tier 1 | [`tools/ci_run.py`](../tools/ci_run.py) | 薄壳 CI 执行器与离线门禁编排（含 `check_repo_hygiene.py`） | 活跃维护 |
| Tier 1 | [`tools/check_repo_hygiene.py`](../tools/check_repo_hygiene.py) | 仓库文档卫生、相对链接、死分支、幽灵工作流与 ADR 完整性机械门禁 | 活跃维护 |
| Tier 1 | [`tools/check_arch_fitness.py`](../tools/check_arch_fitness.py) | 架构适应度与反熵增静态门禁（零例外红线、风格纪律与自动收缩棘轮白名单） | 活跃维护 |
| Tier 1 | [`tools/gen_repo_map.py`](../tools/gen_repo_map.py) | `docs/REPO_MAP.md` 静态扫描生成器与 CI 漂移检查门禁（`--write` / `--check`） | 活跃维护 |
| Tier 1 | [`tools/check_pr_risk.py`](../tools/check_pr_risk.py) | 无状态 PR 风险分级（Tier A/B）与跨模型红队单轮审计包生成器 | 活跃维护 |
| Tier 1 | [`docs/industrial-standards.md`](industrial-standards.md) | 架构与反熵增门禁、协议/存档兼容契约、三层发布矩阵与 `main` 分支保护规范 | 活跃维护 |
| Tier 1 | [`CHANGELOG.md`](../CHANGELOG.md) | 里程碑级语义化变更日志与版本台账 | 活跃维护 |
| Tier 1 | [`.github/CODEOWNERS`](../.github/CODEOWNERS) | 核心资产、ADR、CI 与门禁脚本的代码所有权声明 | 活跃维护 |
| Tier 1 | [`.github/workflows/build.yml`](../.github/workflows/build.yml) | GitHub Actions 薄壳工作流（`build` / `gametests` / `cloud-client`） | 稳定薄壳 |

## 3. 架构决策总表（Tier 2 · `docs/decisions/`）

**ADR 编号与不可变规则**：
- 已采纳 ADR 文件保持历史不可变；如需调整产品或架构约束，新增下一顺序编号文件并写明被取代条款，同时在本表登记。
- 当前 `main` 最大编号为 `0013`；下一可用主线编号为 **`0014`**（历史上曾出现于已回滚/废弃 PR 的临时编号不占主线号段）。
- [`docs/DECISIONS.md`](archive/snapshots/DECISIONS.md) 保留为 `ba06b9e` 历史决策与踩坑反例汇编快照，不再作为新增 ADR 的唯一目录；新旧 ADR 统一以本表为准。

| 编号 | 文件 | 主题 | 状态 |
|---|---|---|---|
| 0001 | [`0001-superseded.md`](decisions/0001-superseded.md) | 玩家施工自动形成刚性区域（编号存根） | 已取代（由 0002 取代） |
| 0002 | [`0002-unified-volume.md`](decisions/0002-unified-volume.md) | 玩家建筑与内腔默认一起弯曲（连续体积） | Accepted |
| 0003 | [`0003-wound-lining.md`](decisions/0003-wound-lining.md) | 普通玻璃逐面衬里与组织自愈边界 | Accepted |
| 0004 | [`0004-assimilation.md`](decisions/0004-assimilation.md) | 原物、同化外观与精准/普通采集互斥 | Accepted |
| 0005 | [`0005-full-size-intake.md`](decisions/0005-full-size-intake.md) | 完全体出场、持续吸料与私密仓储守恒 | Accepted |
| 0006 | [`0006-interception.md`](decisions/0006-interception.md) | 飞行方块拦截与服务端独占托管交还 | Accepted |
| 0007 | [`0007-authored-model.md`](decisions/0007-authored-model.md) | 保留 3,000 格建筑原稿与弧长坐标绑定 | Accepted |
| 0008 | [`0008-motion-and-reach.md`](decisions/0008-motion-and-reach.md) | 根部驱动、错峰待机与重叠攻击可达域 | Accepted |
| 0009 | [`0009-local-damage.md`](decisions/0009-local-damage.md) | 方块级局部战损与原版破坏语义 | Accepted |
| 0010 | [`0010-pack-lighting.md`](decisions/0010-pack-lighting.md) | 仅在启用光影包时接入光照/阴影，不劫持原版天空与雾 | Accepted |
| 0011 | [`0011-storm-protection.md`](decisions/0011-storm-protection.md) | 风暴自身、受托管理玩家与宠物的双重保护 | Accepted |
| 0012 | [`0012-ring-knockdown-replaces-grab.md`](decisions/0012-ring-knockdown-replaces-grab.md) | 环带击落抛落替代空手抓取（`KNOCKDOWN_FALL`） | Accepted |
| 0013 | [`0013-arm-kinematics-and-c1-skinning.md`](decisions/0013-arm-kinematics-and-c1-skinning.md) | 触手耦合曲率求解与 C¹ 蒙皮连续性 | Accepted |

## 4. 活跃领域规范与核心参考（Tier 3）

### 4.1 系统架构与玩法规范
| 文件 | 覆盖范围 | 说明 |
|---|---|---|
| [`docs/architecture.md`](architecture.md) | 整体架构与长期设计 | §1 为 `ba06b9e` 基线不变量，§2 为长期连续体积设计 |
| [`docs/creative-body.md`](guides/creative-body.md) | 创造模式自主本体定位 | 产品范围与优先级 |
| [`docs/storm-abilities.md`](guides/storm-abilities.md) | 完全体六类能力与四类实际攻击 | 口射方弹、牵引光、咬合、触手行为约定 |
| [`docs/storm-management.md`](guides/storm-management.md) | 受托管理玩家与攻击名单命令 | 授权边界与配置权/执行权分离 |
| [`docs/storm-targeting.md`](guides/storm-targeting.md) | 主动索敌与排他规则 | 与 ADR 0011 联动 |
| [`docs/feature-plan.md`](guides/feature-plan.md) | 原作特性到纯方块系统的落地方案 | 玩法映射参考 |
| [`docs/story-storm.md`](guides/story-storm.md) | 凋零风暴原作设定参考 | 纯设定参考，不直接覆盖 ADR |
| [`docs/flex.md`](guides/flex.md) | `-Pflex` 柔性构建与复现手册 | 开发构建与验证入口 |

### 4.2 常驻渲染基线（M6.5a 全身原格）与美术/模型参考
所有后续视觉与渲染开发均以 **M6.5a 全身原格渲染・逐格表面（`-Dwitherstorm.detail=EXACT`）** 为常驻几何与视觉基线（`OVERVIEW` / `STANDARD` / `FINE` 仅作过渡降级）；软件光栅（`Xvfb + Mesa llvmpipe`）仅作功能与日志契约验证，绝不冒充 RTX 4070 硬件帧率验收。

| 文件 | 覆盖范围 |
|---|---|
| [`models/storm-v1/README.md`](../models/storm-v1/README.md) | 3,000 格不可变权威原稿资产与预览说明（由 `tools/bind_storm.py` 强校验） |
| [`docs/flex-storm-exact.md`](rendering/flex-storm-exact.md) | M6.5a 全身原格页构建器与 44,712,048 暴露单位面不变量 |
| [`docs/flex-exact-renderer.md`](rendering/flex-exact-renderer.md) | 逐格渲染管线、深度/子像素防闪烁与 RTX 4070 实机基准 |
| [`docs/flex-exact-atlas.md`](rendering/flex-exact-atlas.md) | 1:1 近场逐格原版图集融合（`d <= 13` 纯图集，`13–30` 平滑过渡，`>= 30` 材质色） |
| [`docs/flex-storm-light.md`](rendering/flex-storm-light.md) | 三眼牵引光束锥体分层、标准着色回退与地物遮挡 |
| [`docs/flex-storm-shadow.md`](rendering/flex-storm-shadow.md) | `StormShadow` 运动体素阴影、Iris 深度状态与远场切片修正 |
| [`docs/art-reference-1201.md`](rendering/art-reference-1201.md) | 视觉构图参考与自研实机验收四项标准（零第三方代码/资产） |
| [`docs/flex-flow-study.md`](rendering/flex-flow-study.md) | 方块环视觉原型对照（仅作构图研究，非实材实现） |
| [`docs/rendering/ring-visual-baseline-v3.md`](rendering/ring-visual-baseline-v3.md) | 方块环流视觉升华 v3 不可变美术基线（5 层阶梯环、8 态守恒与色彩语法） |
| [`docs/rendering/ring-visual-v3-plan.md`](rendering/ring-visual-v3-plan.md) | 方块环流视觉 v3 分阶段执行规范、白名单与云端验收契约 |
| [`docs/guides/r4-tentacle-wake-and-stress-plan.md`](guides/r4-tentacle-wake-and-stress-plan.md) | R4 触手穿环扰流与多人专用服 8,192 满载压测深度规划与分阶段 PR 方案 |
| [`docs/rendering/storm-motion-visual-plan.md`](rendering/storm-motion-visual-plan.md) | 本体动作、光束与材质质感弹性演进计划（V1a–V4）与 Gemini 4 Neon 多代理协作规范 |

## 5. 历史快照、早期对照与实验证据（Tier 4）

历史快照、早期原型与阶段性实验证据已统一归档至 [`docs/archive/`](archive/README.md)（受 [`tools/check_repo_hygiene.py`](../tools/check_repo_hygiene.py) 根目录白名单机械守护，禁止向 `docs/` 根目录回潮平铺文件），全部归类为 **Tier 4 历史证据**（不可作为当前主线行为规范覆盖 Tier 0–3）：

- **冻结交接与决策快照**：[`docs/DECISIONS.md`](archive/snapshots/DECISIONS.md)（`ba06b9e` 基线决策与反例库）、[`docs/HANDOFF.md`](archive/snapshots/HANDOFF.md)（`ba06b9e` 时期交接快照；当前活跃交接请看 [`ROADMAP.md`](../ROADMAP.md)、[`docs/agent-engineering-guide.md`](agent-engineering-guide.md) 与开放 GitHub Issues）。
- **早期原型对照（0.2.0 / 0.3.0）**：[`docs/legacy-0.2.md`](archive/legacy/legacy-0.2.md)、[`docs/block-rig.md`](archive/legacy/block-rig.md)、[`docs/sable-lab.md`](archive/legacy/sable-lab.md)、[`docs/tendril.md`](archive/legacy/tendril.md)、[`docs/architecture-probes.md`](archive/legacy/architecture-probes.md)、[`docs/hollow-machine.md`](archive/legacy/hollow-machine.md)、[`docs/joint-pattern.md`](archive/legacy/joint-pattern.md)。
- **阶段性验证报告与原始日志**：[`docs/archive/reports/`](archive/README.md) 下的历史 `flex-*.md`与 [`docs/archive/logs/`](archive/README.md) 下的 `.txt`（离线审计脚本直接消费的回归记录与反例样本）。

## 6. 仓库协作与门禁红线速览

1. **分支模型**：`main` 为唯一稳定主线；所有功能、修复与文档治理均从 `main` 切短命分支并以 PR 提交，**绝不直接推送 `main`**。
2. **防重复造轮子与风格一致**：新建类或辅助逻辑前先查 [`docs/REPO_MAP.md`](REPO_MAP.md)，改码严格匹配相邻文件风格，不做无故全文件重排。
3. **无状态风险分级合并契约**：任何 AI 会话接手均须运行 `python3 -B tools/check_pr_risk.py --base origin/main`，严格按 [`docs/industrial-standards.md`](industrial-standards.md) §5 的 Tier A / Tier B 门禁与授权规则执行，绝不依赖单一聊天会话记忆。
4. **机械门禁**：提交前必跑 `python3 -B tools/check_repo_hygiene.py`、`python3 -B tools/check_arch_fitness.py`、`python3 -B tools/gen_repo_map.py --check` 与 `python3 -B tools/ci_run.py validate`，确保零断链、零死分支引用、零幽灵工作流引用、原语地图同步与 ADR 编号完整。
