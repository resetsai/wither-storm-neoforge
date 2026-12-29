# 最近一次交接

- 分支：`cursor/disconnect-reroot-1f06`
- 提交：rebase 后 `0d01a0f`、`f3618d0`、`d629b9c`、`e741542`、`75815c8`、`938b567`（测试与证据，未改玩法代码）、`7463b9a`、`57ceb23`、`ef1d034`（rebase 后基线与全量 368）
- 基线：`main` 的 `932d690`
- 路线图：M6.3。本次只补工坊断开/接回的余料修补证据，不勾选路线图。
- 标签：测试与证据，未改玩法代码

## 本任务

在测试末地工坊长臂上证明：承重断开后，未连根远端伤口为 `DISCONNECTED`，`healFromStock` 拒绝且不扣账；真实石头接回并连根后，该伤口才能被余料补上。两侧箱子库存保持 3+5。不改选伤口逻辑，不改 `StormTunnelTests`，不改 `ConnectivityTests.severAndRepair`。未改修补实现，未改决策规则。

审查后只改测试和文档：`refresh()` 改为纯 `ledger.read`，余料写回 `rig.growth` 后再往返核对；拆开合并断言；连根对照伤口改到更远的 `(12,1,4)`。槽位仍是 482、483。本分支已 rebase 到 `932d690`。

## 已完成

- 新增 `TissueDisconnectRepairTests.severedStockRejected`、`rerootedStockRepaired`
- 审查对照：去掉写回后两条断开修补测试都失败，`Leftover did not survive ledger roundtrip: 0`
- rebase 前本地柔性全量：`All 360 required tests passed`。连根修补目标为 `12, 1, 4`
- rebase 到 `932d690` 后，GameTest 基线改为 368
- rebase 后本地 `./gradlew -Pflex -PsableLab runGameTestServer` 得到 `All 368 required tests passed`
- `verify_flex.py --gametest` 与 `check_gametest_baseline.py --gametest` 均为 368
- 更新 `docs/flex-tissue-repair.md`、`docs/flex-connectivity.md`
- rebase 前 GitHub CI 记录仍见 `docs/flex-tissue-repair.md`。那些提交号是 rebase 前的哈希

## 验证

离线：rebase 后 `git diff --check` 通过；`check_gametest_baseline.py` 为 368。

构建：rebase 后未重跑默认构建与柔性构建。柔性 GameTest 启动时已重新编译测试源。

GameTest：rebase 后 `./gradlew -Pflex -PsableLab runGameTestServer` 得到 `All 368 required tests passed`。标记：`FLEX_DISCONNECT_REPAIR severed=DISCONNECTED stock=1 wound=empty inventory=3+5`；`FLEX_DISCONNECT_REPAIR rerooted=INTACT stock=0 wound=filled assimilated=1 inventory=3+5 shell=Block{witherstorm:storm_block}`。

客户端、专用服、双人：未跑。

## 未验证

- 真实客户端断开实录、专用服、双人、原体维断开
- 需要完整客户端日志的 `check_storm_*` 脚本
- `check_storm_solar.py` 捕获目录
- rebase 后新头提交的自托管 CI

## 回退

还原本分支相对 `932d690` 的提交即可。

## 下一项

任务 05 依赖 01。任务 01、02 已由 PR #16、#14 合入 `main`。`openTunnel` 已由 PR #17 合入 `main`。原体维修补仍等 open-questions 第 2 条。open-questions 第 11 条仍未拍板，本次维持现有余料修补做法。
