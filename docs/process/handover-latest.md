# 最近一次交接

- 分支：`cursor/stock-glass-write-aa56`
- 提交：rebase 后 `3feaee0` 补工坊余料修补的玻璃落格对照 (#3)；`345e6ab` 按第二审补强工坊玻璃余料对照 (#3)；`576de42` 补上玻璃余料对照交接中的提交号 (#3)；`2ed3f53` 记下玻璃对照提交的 CI 失败场次 (#3)；`9dc9ff3` 记下复跑后仍失败的 openTunnel 场次 (#3)；`bc36b0c` 把玻璃对照交接基线改到 `2ce6f0f` (#3)；本交接补提交号
- 基线：`main` 的 `2ce6f0f`
- 路线图：M6.3，Issue #3。本次不勾选路线图。

## 本任务

在测试末地工坊夹具上，证明余料修补的真实落格遵守玻璃衬里。半包覆只从仍裸露的组织面补；完全包覆不补；拆掉一格玻璃后只从该开口向内补；`FlexRig.save` / `FlexRig.read` 往返后玻璃仍阻断。第二审后只改测试和文档，未改修补实现。PR #17 与 PR #18 合入后，本分支已 rebase 到 `2ce6f0f`。

用户尚未拍板 open-questions 第 11、13 条。本次按推荐方案：维持现有余料修补做法；M6.3 先保证余料修补不穿过玻璃。未改决策 003。

## 已完成

- 新增并按第二审加强 `TissueStockGlassTests`：`stockGlassSealed`、`stockGlassHalf`、`stockGlassBreach`、`stockGlassReload`、`stockGlassDiagonal`
- GameTest 基线保持 363（`main` 的 `2ce6f0f` 为 358，本分支加 5 条）
- 半包覆只留东面并断言 `source==EAST`；对角封住东、下后仍能从紧挨对角玻璃的面补
- 重载用例补了拆面后的正例，并写明这是 `FlexRig.save` / `read` 往返
- 临时破坏半包覆和对角断言后，全量得到 `2 required tests failed`；恢复后重跑
- rebase 到 `2ce6f0f` 后，质量手册第 6 节重跑：离线检查、默认构建、柔性构建、Sable GameTest `All 12 required tests passed`、柔性 GameTest `All 363 required tests passed`
- rebase 前 GitHub CI 失败场次已写入 `docs/flex-tissue-repair.md`。那些场次的提交号是 rebase 前的哈希
- 未改修补写入路径，未改 `StormTunnelTests`，未改公共选伤口逻辑
- 槽位 490–494 未与并行 PR #15 / #16 的 482–484 冲突

## 未验证

- 弯曲中的真实余料落格
- 原体维玻璃、运输途中新放玻璃
- 区块卸载或存档重载后的玻璃阻断
- 真实客户端、专用服、双人
- 需要现场客户端日志的 `tools/check_storm_*.py` 未用新实录重跑
- rebase 后新头提交的自托管 push 与 pull_request CI 尚未回报

## 回退

还原本分支相对 `2ce6f0f` 的提交即可。

## 下一项

任务 17 依赖本任务的玻璃写入对照。任务 09 还依赖 03 与 07。`openTunnel` 已由 PR #17 合入 `main`。
