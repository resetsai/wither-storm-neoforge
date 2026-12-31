# 凋零风暴 · AI 与短会话权威入口

Minecraft Java 1.21.1 / NeoForge 21.1.269 / Sable 2.0.7 的创造模式纯方块完全体，目标是在同一座 3,000 格原稿上统一动作、战损、真实交互与材料收支。

- **活跃主线**：`main`（以当前 `HEAD` 与云端 CI 全绿状态为准）；历史归档锚点 `ba06b9e` 仅用于追溯 [`docs/DECISIONS.md`](docs/archive/snapshots/DECISIONS.md)、[`docs/HANDOFF.md`](docs/archive/snapshots/HANDOFF.md) 与 [`docs/architecture.md#基线实现与不变量`](docs/architecture.md#基线实现与不变量)。
- **文档唯一总索引（SSOT）**：所有规范层级、冲突裁决顺序、ADR 总表与活跃/历史文档分类均以 [**`docs/INDEX.md`**](docs/INDEX.md) 为准。中文交接，保留原始 API、指令与路径。

## 首轮只读，按任务展开

1. 在 `resetsai/wither-storm-neoforge` 执行 `git status --short --branch`、`git rev-parse --short HEAD`、`git log -5 --oneline`、`git remote -v`。确认工作树、短命主题分支与远端，保护他人已有改动。
2. 先读 [**文档权威索引**](docs/INDEX.md)、[**核心原语地图**](docs/REPO_MAP.md)、[**工程指南**](docs/agent-engineering-guide.md) 与 [**路线图**](ROADMAP.md)，并查看对应开放 GitHub Issue（如 `#7`）确认最新交接状态。旧说明或历史日志里的分支、PR、JAR 版本不能证明当前进度。
3. **防重复造轮子与风格一致**：新建类或抽取底层辅助前，**必须先检索 [`docs/REPO_MAP.md`](docs/REPO_MAP.md)** 复用既有原语（坐标投影、非强载区块访问、租约/身份、M6.5a 渲染、守恒账本与运动学）；新增/改名/删除 `src/flex` 类后须运行 `python3 -B tools/gen_repo_map.py --write` 同步索引。改码严格对齐相邻文件风格（LF、4 空格、无泛化 `Manager/Helper/Util(s)/Service/Impl` 后缀、无非 `static` 通配符导入），**禁止无故全文件重排格式**。
4. 从 `main` 切出短命主题分支开展改动；每轮保留可复现的失败条件与强负例，只做可独立回退的改动。

| 任务 | 首读 | 需要证据时再读 |
|---|---|---|
| 权威层级、ADR 总表与文档分类 | [文档权威索引](docs/INDEX.md)、[工程指南](docs/agent-engineering-guide.md) | [历史决策快照](docs/archive/snapshots/DECISIONS.md)、[原始 ADR](docs/decisions) |
| 底层原语复用、类分布与防重造轮子 | [核心原语地图](docs/REPO_MAP.md)、[架构与反熵增门禁](tools/check_arch_fitness.py) | [REPO_MAP 生成器](tools/gen_repo_map.py)、[工业化标准](docs/industrial-standards.md) |
| 能力、范围、当前里程碑与交接 | [路线图](ROADMAP.md)、[试玩](README.md) | [创造模式](docs/guides/creative-body.md)、[历史交接快照](docs/archive/snapshots/HANDOFF.md) |
| 数据归属、调用链、常量与交叉检查 | [基线架构](docs/architecture.md#基线实现与不变量) | [长期设计](docs/architecture.md#长期设计与验收)、[实验](docs/archive/legacy/architecture-probes.md) |
| 触手、切片、原格操作与访客 AI | [工程指南 §4](docs/agent-engineering-guide.md#4-当前基线速览main-合入-hygiene--m65a--m65b-part2)、[最后失败场次](docs/archive/reports/flex-storm-lease-handoff.md) | [邻片](docs/archive/reports/flex-storm-nearby.md)、[容器](docs/archive/reports/flex-native-cell.md)、[居民与访客](docs/archive/reports/flex-mobile-authority.md) |
| 身体损伤、环流与工坊修补 | [战损](docs/archive/reports/flex-storm-scars.md)、[整模账本](docs/archive/reports/flex-stage-supply.md) | [拦截](docs/archive/reports/flex-stage-hand.md)、[组织修补](docs/archive/reports/flex-tissue-repair.md) |
| 原稿、M6.5a 逐格渲染、光影与动作 | [原稿](models/storm-v1/README.md)、[全身原格](docs/rendering/flex-storm-exact.md)、[逐格渲染](docs/rendering/flex-exact-renderer.md) | [近场图集](docs/rendering/flex-exact-atlas.md)、[投影](docs/rendering/flex-storm-shadow.md)、[光影约定](docs/decisions/0010-pack-lighting.md) |
| 管理、眼、口、臂、攻击 | [授权](docs/guides/storm-management.md)、[能力](docs/guides/storm-abilities.md) | [巡视](docs/archive/reports/flex-patrol.md)、[眼损](docs/archive/reports/flex-eye.md)、[咬合](docs/archive/reports/flex-bite.md)、[弹头](docs/archive/reports/flex-shot-face.md) |
| 构建、云端 CI、风险分级与实机 | [贡献](CONTRIBUTING.md)、[工业化标准](docs/industrial-standards.md)、[CI 配置](tools/ci_config.json)、[CI 执行器](tools/ci_run.py) | [文档卫生门禁](tools/check_repo_hygiene.py)、[架构门禁](tools/check_arch_fitness.py)、[PR 风险分级](tools/check_pr_risk.py)、[柔性试验](docs/guides/flex.md) |

## 绝对红线

1. **NEVER** 用控制实体、总血条、每格实体或第二份可操作库存代替本体。运动不改原格地址、邻接、机器内部空气，不按玩家或机器类型锁直。
2. **MUST** 保留原稿状态、分组、接面与根到尖路径。全部触手从根部带动，待机错开，允许攻击可达域重叠。换稿先独立审计，禁止原地覆盖原稿。
3. **MUST** 分清整模 `witherstorm:body_v1`、工程臂 `witherstorm:workshop`、旧双 Plot。已生成区块含玩家改动，未知、卸载、过期一律拒绝依赖它的交互，不能回填蓝图或把未知当空气。
4. **NEVER** 以全局放宽碰撞、菜单距离、移动校验、强制换维、复制替身、无限强载或按生物 ID 特判解决局部接触。画面、射线、承托、操作必须可追溯到同一原格和有效姿态。
5. **MUST** 由服务端复核权限、会话、遮挡、射程、载入、占用与事件后的现场。挥剑、命中、客户端预测均不等于成功破坏，遵守模式、`canAttackBlock` 和原版方块事件。
6. **NEVER** 锁定或伤害风暴自身和当前受托人。主动名单默认怪物，硬排除创造、旁观、受托人及其宠物。实际作用前重新检查换绑、共乘和遮挡，不给任何玩家全局免疫。
7. **MUST** 一份实材只有一个所有者，远景亦然。收据先持久化再确认，歧义就停账。普通掉落物不补身体。只修已登记、受损、可连根的组织，尊重普通玻璃逐面衬里、预留、设备与原生空气。
8. **MUST** 区分同化外观与原 ID、状态和允许的 NBT。仅同化后区分精准取回和普通采集，后者不得另掉内容物。未验的任意容器不能放行。
9. **MUST / NEVER（M6.5a 全身原格与光影红线）** 后续视觉与渲染开发一律以 **M6.5a 全身原格渲染・逐格表面（`-Dwitherstorm.detail=EXACT`）** 为权威标准（`OVERVIEW`/`STANDARD`/`FINE` 仅作过渡降级）。**NEVER** 改天空、雾、天气、用户配置或原版世界光照掩饰效果；光影包单验投影、受光、遮挡、重载和回退；云端软件光栅（`Xvfb + Mesa llvmpipe`）、缩比或夹具结果必须单列边界，绝不冒充 RTX 4070 实机帧率验收。
10. **NEVER / MUST（Git、安全与无状态分级合并红线）** 严禁强推、直推 `main`、清理他人现场或提交私有存档/凭据/缓存/第三方 JAR；任何新 AI 会话接手后均须通过 `python3 -B tools/check_pr_risk.py --base origin/main` 机械判定 PR 风险等级，并严格按 [`docs/industrial-standards.md#5-无状态-ai-会话接手与风险分级合并契约session-agnostic-zhcr`](docs/industrial-standards.md#5-无状态-ai-会话接手与风险分级合并契约session-agnostic-zhcr) 执行（Tier A 须 L1 CI 全绿 + L2 独立对抗审查零 P0/P1；Tier B 须额外完成 `--audit-packet` 跨模型红队终审；未经当轮用户或仓库策略放行禁止擅自合并）。

## 提交前验收

JDK 21，Python 3.10+（CI 使用 3.12），仓库 Wrapper。默认构建为 0.3.0 双 Plot，柔性开发必须带 `-Pflex`。每次提交前按下列顺序验收。用户明确限制为只读或文档/治理轻检时服从当轮范围，必跑空白检查、文档卫生门禁与相关单测，并明确说明哪些重型项交由云端 CI 或未重跑。

```bash
set -eo pipefail
git diff --check
git diff --cached --check
python3 -B tools/ci_run.py validate
python3 -B tools/check_repo_hygiene.py
python3 -B tools/check_arch_fitness.py
python3 -B tools/gen_repo_map.py --check
python3 -B tools/bind_storm.py
python3 -B tools/check_flex_grid.py
python3 -B tools/check_flexible_room.py
python3 -B -m unittest discover -s tools -p 'test_*.py'
python3 -B tools/verify_flex.py --pair
./gradlew build
./gradlew -PsableLab runGameTestServer
./gradlew -Pflex verifySableRelease build
python3 -B tools/verify_flex.py --jar build/flex/libs/witherstorm-*.jar
python3 -B tools/check_storm_light.py
python3 -B tools/check_storm_aim.py
log=$(mktemp)
./gradlew -Pflex -PsableLab runGameTestServer | tee "$log"
python3 -B tools/verify_flex.py --gametest "$log"
git status --short
```

- 全部退出 0，差异检查无输出，`ci_run.py validate` 输出 `CI_CONFIG_OK`，`check_repo_hygiene.py` 输出 `REPO_HYGIENE_OK`，`check_arch_fitness.py` 输出 `ARCH_FITNESS_OK`，`gen_repo_map.py --check` 输出 `REPO_MAP_OK`，绑定打印 `SVOL_BIND_OK` 且末尾为 `13 3`，单测 `OK`，构建 `BUILD SUCCESSFUL`，两个 GameTest 各自出现 `All N required tests passed`。核对用例未被筛掉，记录各自 N。专项、历史日志与全量分开。
- 再核对 [CI 执行器](tools/ci_run.py)、[声明式配置](tools/ci_config.json)与 [CI 工作流](.github/workflows/build.yml)的完整脚本参数，按改动跑对应场景及反例。检查已有记录只能证明旧记录可解析。涉及画面需留同机位实机对照，涉及状态需验拒绝、重开和守恒。
- 交接写明任务号、提交、场次、未通过项、回退和下一步。可玩范围变更更新 README，达到整项验收才勾路线图。改变产品约束另写编号 ADR 并在 [文档权威索引](docs/INDEX.md) 登记。`[待新会话核实]` 不作通过依据。
