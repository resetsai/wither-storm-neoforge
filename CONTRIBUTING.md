# 参与开发

先从 [README](README.md) 确认现版能做什么，再用[路线图](ROADMAP.md)选取可独立复现的一项。全库规范索引见[文档权威索引](docs/INDEX.md)，可复用底层原语见[核心原语地图](docs/REPO_MAP.md)，架构依据见[当前决策](docs/architecture.md)与 [ADR 目录](docs/decisions)。自动化助手另读 [AGENTS.md](AGENTS.md) 与[工程指南](docs/agent-engineering-guide.md)。

## 准备环境

使用 JDK 21、Git 和仓库内的 Gradle Wrapper。静态几何与仓库卫生验证使用 Python 3.10 或更高版本（CI 使用 3.12），无第三方依赖。首次构建需要联网下载 Minecraft、NeoForge 和 Sable 等依赖。具体版本见 [gradle.properties](gradle.properties) 及 [Sable 锁定脚本](gradle/sable-lab.gradle)。Windows 将 `./gradlew` 换为 `.\gradlew.bat`。

当前主线在 `main`（柔性开发构建通过 `-Pflex` 启用）。从[整模快速试玩](README.md#快速试玩)开始，使用 `./gradlew -Pflex build` 和 `./gradlew -Pflex runClient`。产物在 `build/flex/libs/`。无 `-Pflex` 的常规构建保留 0.3.0 双 Plot 试验台，产物在 `build/blocks/libs/`。不要把实验版或开发存档当作常规发行包。

## 从 Issue 到 Pull Request

1. 查看现有 Issue 和 PR，确定复现步骤、受影响的版本、路线图编号以及验收范围。使用[故障表单](.github/ISSUE_TEMPLATE/bug_report.yml)或[提案表单](.github/ISSUE_TEMPLATE/feature.yml)。尚未立项的建议可以先说明场景。
2. 从当前 `main` 创建短命主题分支，例如 `git switch -c feat/m1-1-grid-lifecycle`。新建类或工具前先查[核心原语地图](docs/REPO_MAP.md)复用既有原语，改码严格匹配相邻文件风格，不做无故全文件重排。一次处理一个可验证问题。保留修复前的失败例和修复后应继续被拒绝的反例。
3. 按下表运行相关检查。先在独立世界复现。涉及存档格式时给出迁移步骤、备份和回退方法。
4. 使用[PR 模板](.github/pull_request_template.md)列出关联项、改动、证据与剩余风险。仅在满足整个条目的验收条件时勾选路线图。改变长期设计时在 [docs/decisions](docs/decisions) 按序新增编号 ADR 并同步登记到[文档权威索引](docs/INDEX.md)。合并前运行 `python3 -B tools/check_pr_risk.py --base origin/main`，并严格遵守[工业化工程标准 §5](docs/industrial-standards.md#5-无状态-ai-会话接手与风险分级合并契约session-agnostic-zhcr) 的 Tier A / Tier B 门禁与授权规则。

## 应运行的检查

| 改动 | 命令或场景 | 报告内容 |
| --- | --- | --- |
| 文档、规范与配置 | `git diff --check`、`python3 -B tools/check_repo_hygiene.py`、`python3 -B tools/check_arch_fitness.py`、`python3 -B tools/gen_repo_map.py --check`、`python3 -B tools/ci_run.py validate` | 相对链接有效、无死分支或幽灵工作流引用、原语地图同步、ADR 索引完整、CI 配置合规 |
| 原稿与柔性主线 | `python3 -B tools/bind_storm.py`、`./gradlew -Pflex build` 和 `./gradlew -Pflex -PsableLab runGameTestServer` | 模型来源、绑定、实际构建、用例和未通过项。使用独立测试世界 |
| 主世界与本体往返 | 按 [M6.5b](ROADMAP.md#m6--创造模式的自主本体) 交叉验证服务器与客户端 | 部位、原格、比例、姿态、世界身份、落脚或操作结果、库存、票据及释放。单机与独立服分开 |
| 全体积几何 | `python3 tools/check_flex_grid.py` 和 `python3 tools/check_flexible_room.py` | 直线、双向弯曲、伸长预算、翻转、双向遮挡、开孔与复原 |
| 常规代码、依赖和构建 | `./gradlew build` | 构建结果及普通 JAR 的内容。确认未混入实验入口或测试维度 |
| 服务器、交互和运动 | `./gradlew -PsableLab runGameTestServer` | 用例名、通过数、失败日志和反例。测试使用 `run/gametest-blocks`，勿放个人存档 |
| 自定义维度 | 按[实验 B](docs/archive/legacy/architecture-probes.md)运行专用脚本 | 区块在更新、灯亮灭、物品计数和卸载情况 |
| 玩家可见行为 | `./gradlew runClient` 或记录实际开发参数 | 提供可复现路线和画面。多人功能需独立服务器与多客户端对照 |

下列命令仅用于自定义维度的隔离试验。先检查 [director.txt 脚本源文件](docs/archive/logs/grid-probe-director.txt)，保留本机已有的自定义脚本。脚本会在单人测试世界里执行方块操作。

```sh
mkdir -p run/grid-probe
cp -i docs/grid-probe-director.txt run/grid-probe/director.txt
./gradlew -PsableLab -Pshowcase -PgridProbe runClient
```

[柔性构建](docs/guides/flex.md)的实机证据要区分 1∶1、缩比预览和工程臂。注明版本、是否启用全身逐格（`-Dwitherstorm.detail=EXACT`）、光影包、游戏刻速、录像帧率和授权范围。开火、改地形和恢复命令仅在明确可改动的测试区域验证。

[GitHub Actions](.github/workflows/build.yml) 在 `main` 推送和所有 PR 时自动执行离线校验、常规/柔性构建与专用 GameTest，并由 [`tools/ci_config.json`](tools/ci_config.json) 与 [`tools/ci_run.py`](tools/ci_run.py) 驱动可调测试项、按需无头客户端走查（`Xvfb` + Mesa `llvmpipe`）及原地 PR 摘要回写。客户端和多人路线需要另附证据。尚未跑过的场景请明确标为未验证。日志摘录应去掉个人路径、服务器地址、令牌等无关信息。

### 云端 CI 仓库文件结构

| 路径 | 职责 | 修改权限 |
| --- | --- | --- |
| `.github/workflows/build.yml` | 薄壳触发与安全边界（`push(main)` / `pull_request` / `workflow_dispatch`，最小权限 `contents: read`、`persist-credentials: false`、零 shell 表达式插值、并发去重） | 需 `workflow` scope（常规开发无需改动） |
| `tools/ci_config.json` | 声明式测试配置（追加离线脚本、GameTest 开关与抓词、无头客户端剧本/细节级别/后置校验） | 普通 `repo` 写权限（纯 GitHub MCP 可直接改） |
| `tools/ci_run.py` | 纯标准库执行器与校验器（参数校验、离线门禁、`LEAK_COUNT=0`、失败中段堆栈与编译错误抽取、60k 截断保护、原地 Sticky PR 摘要回写） | 普通 `repo` 写权限 |
| `tools/check_repo_hygiene.py` | 仓库文档卫生门禁（必需治理文件、相对链接、死分支、幽灵工作流与 ADR 索引校验，随离线门禁自动执行） | 普通 `repo` 写权限 |
| `tools/check_arch_fitness.py` | 架构适应度与反熵增静态门禁（零例外代码/风格红线与自动收缩棘轮白名单，随离线门禁自动执行） | 普通 `repo` 写权限 |
| `tools/gen_repo_map.py` | `docs/REPO_MAP.md` 静态原语地图生成器与漂移校验门禁（`--write` / `--check`，随离线门禁自动执行） | 普通 `repo` 写权限 |
| `tools/check_pr_risk.py` | 无状态 PR 风险分级（Tier A/B）与跨模型红队审计包生成器 | 普通 `repo` 写权限 |
| `tools/test_ci_run.py` | `tools/ci_run.py` 正负例单元测试（随 `tools/test_*.py` 自动运行） | 普通 `repo` 写权限 |
| `tools/recipes/*.txt` | 无头客户端 `ShowcaseDirector` 剧本源文件 | 普通 `repo` 写权限 |
