# 凋零风暴 · 短会话入口

Minecraft Java 1.21.1 / NeoForge 21.1.269 / Sable 2.0.7 的创造模式纯方块完全体，目标是在同一座 3,000 格原稿上统一动作、战损、真实交互与材料收支。

**干净代码基线** `ba06b9e17b5780c673945f62cb4ce14939eb1cbd`（简称 `ba06b9e`）。勿为对齐基线重置别人的工作。中文交接，保留原始 API、指令与路径。

## 首轮只读，按任务展开

1. 在 `resetsai/wither-storm-neoforge` 执行 `git status --short --branch`、`git rev-parse --short HEAD`、`git log -5 --oneline`、`git remote -v`。确认工作树、授权分支与远端，保护已有改动。
2. 查看 `git diff --stat ba06b9e..HEAD`。基线事实用 `git show ba06b9e:相对路径` 核对，新变动查实际分支。旧说明里的分支、PR 和 JAR 版本不能证明当前进度。
3. 先读 [HANDOFF](docs/HANDOFF.md) 的状态表和一个任务。无指定任务时从 H01 开始。每轮保留可复现的失败条件，只做一个可回退的改动。

| 任务 | 首读 | 需要证据时再读 |
|---|---|---|
| 能力、范围、优先级 | [交接](docs/HANDOFF.md)、[试玩](README.md) | [M6](ROADMAP.md)、[创造模式](docs/creative-body.md) |
| 数据归属、调用链、常量与交叉检查 | [基线架构](docs/architecture.md#基线实现与不变量) | [长期设计](docs/architecture.md#长期设计与验收)、[实验](docs/architecture-probes.md) |
| 选型、否决方案、基线反例 | [决策索引](docs/DECISIONS.md) | [原始 ADR](docs/decisions/)、[故事设定](docs/story-storm.md) |
| 第二臂失足、切片、原格操作与 AI | [最后失败场次](docs/flex-storm-lease-handoff.md) | [邻片](docs/flex-storm-nearby.md)、[容器](docs/flex-native-cell.md)、[居民与访客](docs/flex-mobile-authority.md) |
| 身体损伤、环流与工坊修补 | [战损](docs/flex-storm-scars.md)、[整模账本](docs/flex-stage-supply.md) | [拦截](docs/flex-stage-hand.md)、[组织修补](docs/flex-tissue-repair.md) |
| 原稿、表皮、动作、渲染 | [原稿](models/storm-v1/README.md)、[绑定](docs/flex-storm-volume.md) | [动作](docs/flex-storm-score.md)、[逐格](docs/flex-exact-renderer.md)、[光影约定](docs/decisions/0010-pack-lighting.md) |
| 管理、眼、口、臂、攻击 | [授权](docs/storm-management.md)、[能力](docs/storm-abilities.md) | [巡视](docs/flex-patrol.md)、[眼损](docs/flex-eye.md)、[咬合](docs/flex-bite.md)、[弹头](docs/flex-shot-face.md) |
| 构建、实机、存档 | [贡献](CONTRIBUTING.md)、[CI](.github/workflows/build.yml)、[CI 配置](tools/ci_config.json)、[CI 执行器](tools/ci_run.py) | [柔性试验](docs/flex.md)、[备份](docs/flex-backup.md)、[专用服](docs/flex-server.md)、[工程指南](docs/agent-engineering-guide.md#34-云端声明式构建与无-workflow-权限-mcp-协作机制) |

## 绝对红线

1. **NEVER** 用控制实体、总血条、每格实体或第二份可操作库存代替本体。运动不改原格地址、邻接、机器内部空气，不按玩家或机器类型锁直。
2. **MUST** 保留原稿状态、分组、接面与根到尖路径。全部触手从根部带动，待机错开，允许攻击可达域重叠。换稿先独立审计，禁止原地覆盖原稿。
3. **MUST** 分清整模 `witherstorm:body_v1`、工程臂 `witherstorm:workshop`、旧双 Plot。已生成区块含玩家改动，未知、卸载、过期一律拒绝依赖它的交互，不能回填蓝图或把未知当空气。
4. **NEVER** 以全局放宽碰撞、菜单距离、移动校验、强制换维、复制替身、无限强载或按生物 ID 特判解决局部接触。画面、射线、承托、操作必须可追溯到同一原格和有效姿态。
5. **MUST** 由服务端复核权限、会话、遮挡、射程、载入、占用与事件后的现场。挥剑、命中、客户端预测均不等于成功破坏，遵守模式、`canAttackBlock` 和原版方块事件。
6. **NEVER** 锁定或伤害风暴自身和当前受托人。主动名单默认怪物，硬排除创造、旁观、受托人及其宠物。实际作用前重新检查换绑、共乘和遮挡，不给任何玩家全局免疫。
7. **MUST** 一份实材只有一个所有者，远景亦然。收据先持久化再确认，歧义就停账。普通掉落物不补身体。只修已登记、受损、可连根的组织，尊重普通玻璃逐面衬里、预留、设备与原生空气。
8. **MUST** 区分同化外观与原 ID、状态和允许的 NBT。仅同化后区分精准取回和普通采集，后者不得另掉内容物。未验的任意容器不能放行。
9. **NEVER** 改天空、雾、天气、用户配置或原版世界光照掩饰效果。光影包单验投影、受光、遮挡、重载和回退。缩比、夹具、软件渲染不得冒充 1∶1 物理或目标显卡实测。
10. **NEVER** 强推、清理他人现场、提交私有存档、凭据、缓存、第三方 JAR 或整份私人日志。只在一次性测试世界用自动脚本。未获授权不合并主线。

## 提交前验收

JDK 21，Python 3.12，仓库 Wrapper。默认构建为 0.3.0 双 Plot，柔性开发必须带 `-Pflex`。每次提交前按下列顺序验收。用户明确限制为只读或文档轻检时服从当轮范围，仅核对文档、路径、符号与 Git 差异，明确哪些项未重跑。

```bash
set -eo pipefail
git diff --check
git diff --cached --check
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

- 全部退出 0，差异检查无输出，绑定打印 `SVOL_BIND_OK` 且末尾为 `13 3`，单测 `OK`，构建 `BUILD SUCCESSFUL`，两个 GameTest 各自出现 `All N required tests passed`。核对用例未被筛掉，记录各自 N。专项、历史日志与全量分开。
- 再核对 [CI 执行器](tools/ci_run.py)、[声明式配置](tools/ci_config.json)与 [CI 工作流](.github/workflows/build.yml)的完整脚本参数，按改动跑对应场景及反例。检查已有记录只能证明旧记录可解析。涉及画面需留同机位实机对照，涉及状态需验拒绝、重开和守恒。
- 交接写明任务号、提交、场次、未通过项、回退和下一步。可玩范围变更更新 README，达到整项验收才勾路线图。改变产品约束另写编号 ADR。`[待新会话核实]` 不作通过依据。
