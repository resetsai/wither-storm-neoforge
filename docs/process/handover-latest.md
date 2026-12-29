# 最近一次交接

- 分支：`cursor/disconnect-reroot-1f06`
- 提交：`feea632`（玩法与证据）、`24ac022`（交接补号）
- 基线：`main` 的 `24d652d`
- 路线图：M6.3。本次只补工坊断开/接回的余料修补证据，不勾选路线图。

## 本任务

在测试末地工坊长臂上证明：承重断开后，未连根远端伤口为 `DISCONNECTED`，`healFromStock` 拒绝且不扣账；真实石头接回并连根后，该伤口才能被余料补上。两侧箱子库存保持 3+5。不改选伤口逻辑，不改 `StormTunnelTests`，不改 `ConnectivityTests.severAndRepair`。未改修补实现，未改决策规则。

## 已完成

- 新增 `TissueDisconnectRepairTests.severedStockRejected`、`rerootedStockRepaired`
- GameTest 基线 360
- 第一场：`severedStockRejected` 通过；`rerootedStockRepaired` 因测试重读台账丢掉余料失败
- 第二场：连根伤口已补上；失败是对空气伤口调用 `rooted`
- 第三场及提交前全量柔性 GameTest：`All 360 required tests passed`。未改修补实现
- 更新 `docs/flex-tissue-repair.md`、`docs/flex-connectivity.md`
- GitHub CI：`7e5fd70` 的 PR 场次 [52531626421](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52531626421) 得到 `All 360 required tests passed`；同提交 push 场次 [52531602932](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52531602932) 失败 `opentunnel`（`Occupied tunnel`）和 `survivalremainder`（`等待工作区区块更新超时`）。同场次断开修补标记都出现。`49339dd` 的 push [52533705462](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52533705462) 与 PR [52533717643](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52533717643) 都得到 `All 360 required tests passed`。本次不改这两处测试

## 验证

离线：`git diff --check`；`check_flex_grid.py`、`check_flexible_room.py`；`unittest` 43 项；第 6 节入库日志与几何检查通过。`check_flex_gate.py` 负对照打印 `GATE_NO_WAIT FAIL`，脚本退出 0。

构建：`./gradlew build` 成功；`./gradlew -Pflex verifySableRelease build` 成功；`verify_flex.py --jar` 通过。

GameTest：`./gradlew -PsableLab runGameTestServer` 得到 `All 12 required tests passed`。`./gradlew -Pflex -PsableLab runGameTestServer` 得到 `All 360 required tests passed`。`verify_flex.py --gametest` 与 `check_gametest_baseline.py --gametest` 均为 360。

其余 `tools/check_*.py`：能离线跑的原稿/几何检查通过；`check_storm_projectiles.py` 得到 `All 1 required tests passed`。需要完整客户端或集成服日志的脚本，仓库里只有回放脚本或摘录，本次没有新开客户端，记未验证。`check_storm_solar.py` 需要捕获目录，本次没有。

客户端、专用服、双人：未跑。

## 未验证

- 真实客户端断开实录、专用服、双人、原体维断开
- 需要完整客户端日志的 `check_storm_*` 脚本
- `check_storm_solar.py` 捕获目录
- push 场次失败的 `opentunnel`、`survivalremainder` 另开任务，本次不改

## 回退

还原本分支相对 `24d652d` 的提交即可。

## 下一项

任务 05 依赖 01。01–04 可并行。原体维修补仍等 open-questions 第 2 条。`openTunnel` 另开任务。open-questions 第 11 条仍未拍板，本次维持现有余料修补做法。
