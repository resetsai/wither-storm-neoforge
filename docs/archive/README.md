# 历史归档与实验证据区（Tier 4 · 只读冻结）

本目录存放 `resetsai/wither-storm-neoforge` 的历史交接快照、早期 0.2.0/0.3.0 原型对照、阶段性实验报告与离线回归日志。

- **定位**：**仅作历史回归证据与 `ROADMAP.md` / 离线门禁脚本的溯源依据**，不作为当前主线开发规范或 AI 会话启动入口。
- **现行权威规范**：请直接阅读根目录 [`AGENTS.md`](../../AGENTS.md) 与 [`docs/INDEX.md`](../INDEX.md)（核心原语检索见 [`docs/REPO_MAP.md`](../REPO_MAP.md)）。

## 子目录说明

| 目录 | 内容 |
|---|---|
| [`snapshots/`](snapshots) | `ba06b9e` 时期冻结的历史决策汇编（`DECISIONS.md`）与交接快照（`HANDOFF.md`） |
| [`legacy/`](legacy) | 0.2.0 / 0.3.0 早期双 Plot 与独立触手原型对照文档 |
| [`reports/`](reports) | 历史里程碑阶段性验证与实验报告（`flex-*.md`） |
| [`logs/`](logs) | 离线审计脚本（`tools/ci_run.py`、`tools/verify_flex.py` 等）与历史报告引用的 `.txt` 原始记录 |
