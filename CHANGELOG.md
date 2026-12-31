# 变更日志（Changelog）

本文件记录 `resetsai/wither-storm-neoforge` 的里程碑级工程与玩法变更，遵循语义化分段与可追溯提交原则。

## [Unreleased]

### Governance & Industrialization
- 建立全库唯一文档权威索引 [`docs/INDEX.md`](docs/INDEX.md)（五层 `Tier 0–4` SSOT 层级、5 级冲突裁决顺序、ADR `0001`–`0011` 总表）。
- 新增 [`docs/decisions/0001-superseded.md`](docs/decisions/0001-superseded.md) 存根补齐 ADR 编号谱系。
- 新增仓库文档卫生门禁 [`tools/check_repo_hygiene.py`](tools/check_repo_hygiene.py)、架构适应度与反熵增静态门禁 [`tools/check_arch_fitness.py`](tools/check_arch_fitness.py)（单遍词法扫描、零债务风格与泛化命名禁令、600 行大文件自动收缩棘轮白名单与正负例单测），以及防重复造轮子原语地图 [`docs/REPO_MAP.md`](docs/REPO_MAP.md) 与生成器 [`tools/gen_repo_map.py`](tools/gen_repo_map.py)（`--check` 接入 [`tools/ci_config.json`](tools/ci_config.json) 自动防过期）。
- 新增 [`docs/industrial-standards.md`](docs/industrial-standards.md)（协议版本契约、持久化 Golden Fixture 规范、三层验收发布矩阵、单人仓库 `main` 分支保护配置与无状态 AI 会话风险分级合并契约）、[`tools/check_pr_risk.py`](tools/check_pr_risk.py)（Tier A/B 机械判定与跨模型单轮审计包生成器）及 [`.github/CODEOWNERS`](.github/CODEOWNERS)。
- 统一 `AGENTS.md`、`CONTRIBUTING.md`、`README.md`、`.github/copilot-instructions.md`、`docs/HANDOFF.md` 与 `docs/agent-engineering-guide.md`，清除死分支引用 `feat/flexible-volume` 与基线数字矛盾。

### Mainline Since `m65a-rtx4070-verified` (PR #35 / #39 / #41 / #42)
- **M6.5b 第 2 条闭环**（PR #35，`a094f6f`）：完成独立离线专用服双客户端联机、弯折双箱/容器共开取物与冷重开持久化验收（基础 `12/12` + 柔性 `372/372` GameTest 全绿）。
- **云端薄壳声明式 CI**（PR #39 `a9d0c64`、PR #41 `e592946`、PR #42 `c6fc8bb`）：`.github/workflows/build.yml` 收敛为最小权限薄壳入口，测试策略与无头 `Xvfb + Mesa llvmpipe` 走查下沉至 `tools/ci_config.json` 与 `tools/ci_run.py`。

## [m65a-rtx4070-verified] - 2026-12-30

### Verified Hardware Baseline (`9a926ff`, PR #34)
- **M6.5a 全身原格渲染・逐格表面**：锁定 `-Dwitherstorm.detail=EXACT`（44,712,048 暴露单位面）与近场 1×1 原版图集混合、RTX 4070 Laptop 8GB 实机与 Iris/MakeUp 9.6b 阴影基准。

## [0.3.0] - 早期基线
- 纯方块双 Plot 运动试验台（默认无 `-Pflex` 构建产物 `build/blocks/libs/witherstorm-0.3.0.jar`）。

## [0.2.0] - 历史对照
- 独立体素触手原型（通过 `-PlegacyTendril` 隔离保留，详见 [`docs/legacy-0.2.md`](docs/archive/legacy/legacy-0.2.md)）。
