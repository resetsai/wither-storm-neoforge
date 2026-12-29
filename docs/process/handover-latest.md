# 最近一次交接

- 分支：`gemini/body-sparse-wounds`
- 基线：`main` 的 `a85fba4`（PR #20 合入后 371 项基线；PR #19 已将工作流切回 GitHub 官方托管并发 `ubuntu-latest` 运行器）
- 路线图：M6.3（Task 06 / #3）。不勾选 `ROADMAP.md`。
- 决策记录：[决策 012](../decisions/0012-sparse-wound-ledger.md)（用户拍板 `open-questions.md` 第 2 条 Q1 = A）。

## 本任务

交付 `BodyWoundBook` 稀疏伤口账本与 6 项 `BodyWoundBookTests` GameTest，并根据 PR #22 交叉代码审查完成 4 项修复：

1. 修复 `BodyWoundBook.read()` 的 NBT 列表元素类型校验漏洞：直接检查 `tag.get("Sections") instanceof ListTag` 及其元素类型（`list.isEmpty() || list.getElementType() == Tag.TAG_COMPOUND`），逐项校验 `CompoundTag`，且仅在全量解析校验通过后原子替换账本状态。
2. 新增正式架构决策记录 `docs/decisions/0012-sparse-wound-ledger.md`，并在 `docs/process/open-questions.md` 第 2 条和 `docs/process/takeover-inventory.md` 指向该 ADR。
3. 新增直接结合 `StormEdits` 的权威入口 `observe(StormEdits, x, y, z, authoritative)` 与 `reconcileVerified(StormEdits, Section, boolean)`；补强 `BodyWoundBookTests`，在 `saveAndReloadRoundTrip` 中增加错误列表元素类型、畸形节、乱序槽位反例，且每次拒绝后显式断言原有 2 个伤口完好保留。
4. Rebase 到最新 `origin/main`（`a85fba4`），同步 `docs/process/gametest-baseline.txt` 至 377 项（主线 371 + 新增 6）。

## 验证

- 离线守卫：`git diff --check`、`check_takeover.py`、`check_commit_messages.py`、`check_gametest_baseline.py`（377）通过。
- 全量 GameTest：由 GitHub 官方 `ubuntu-latest` 并发 CI 运行全量 377 项验证。
