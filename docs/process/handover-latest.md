# 最近一次交接

- 分支：`cursor/workshop-prefer-repair-2169`
- 基线：`main` 的 `93dc2d7`
- 路线图：M6.3。本次只接通工坊授权吞入后的优先修补，不勾选路线图。
- 标签：工坊玩法接线

## 本任务

在测试末地工坊夹具上，已授权的 `/flex swallow` 把天然材料送进该结构自己的 `StormReserve` 之后，若存在 `WoundFront.Reason.READY` 伤口，由同一名操作者调用一次现有 `healFromStock`。没有合格伤口时材料留在仓库。带 NBT 的容器继续留仓。操作者失去权限时停止继续修补，已入仓材料保持在仓库。无人值守只吸引入仓，伤口留着。未改选材、选伤口和扣账规则。未改 `StageSupply`，未改 `StormTunnelTests`，未恢复 `09a8e4f`。未改决策规则。

有登记伤口时，入仓不再要求外壳附着面完好。`/flex coat` 仍走原来的外壳冲突检查。

## 已完成

- 新增 `TissueSwallowRepairTests`：`swallowPreferRepair`、`swallowNoWoundStored`、`swallowNbtHeld`、`swallowPreferRejected`、`swallowDisconnectedStored`
- 槽位 496、497、498、499、501
- 接线前失败：有伤口吞入后伤口仍空、仓库加一，`Swallowed leftover did not fill the registered wound`
- 本地柔性全量：`All 373 required tests passed`
- 更新 `docs/flex-tissue-repair.md`、`docs/flex-stock.md`、GameTest 基线、接手清单

## 验证

离线：质量手册第 6 节离线命令通过，含 `git diff --check`、网格与房间检查、`unittest` 43 项、已入库日志校验。

构建：`./gradlew build` 与 `./gradlew -Pflex verifySableRelease build` 通过。`verify_flex.py --jar` 通过。

GameTest：`./gradlew -PsableLab runGameTestServer` 得到 `All 12 required tests passed`。`./gradlew -Pflex -PsableLab runGameTestServer` 得到 `All 373 required tests passed`。`verify_flex.py --gametest` 与 `check_gametest_baseline.py --gametest` 均为 373。标记见 `docs/flex-tissue-repair.md` 工坊吞入后优先修补一节。

客户端、专用服、双人：未跑。

## 未验证

- 真实客户端 `/flex swallow` 实录、专用服、双人
- 原体维稀疏伤口与 `StageSupply` 改投
- 需要完整客户端日志的 `check_storm_*` 脚本
- 本分支头提交的自托管 CI

## 回退

还原本分支相对 `93dc2d7` 的提交即可。

## 下一项

任务 06 仍等 open-questions 第 2 条。任务 08 仍等第 3、4、6 条；第 3 条已确认无人时只入仓、不自动修补。M6.3 整条验收尚未满足，保持空框。
