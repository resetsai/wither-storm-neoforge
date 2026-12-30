# 主线接手与环流回归

范围为 `ba06b9e..b17db74`，共 37 个提交，含合并节点。用 `git log --reverse --topo-order --format='%h %p %s' ba06b9e..b17db74` 复核顺序。原树在 JDK 21、NeoForge 21.1.269、Sable 2.0.7 下通过了 468 项柔性 GameTest。以下数字均对应各自的验证阶段。

## 材料扣账和伤口边界

在主线保留七项会失败的对照，分别放在 `TissueRepairReceiptTests` 和 `BodyWoundBoundaryTests` 中。

| 原树反例 | 修补后的验证 |
|---|---|
| 修补现场的区块保存事件删去坐标，仓库先扣料 | 在确认区块后扣料。拒写后原伤口、库存及区块回读复原，再试只扣一份 |
| 仓库或环流修补的账本检查点拒绝，现场和落盘内容不一致 | 检查世界仍由本次操作写入，再撤销并回读空气，恢复组织、历史附着和仓库的同一份快照 |
| 放置事件中撤销管理或创造权限 | 拒绝写入，库存不变 |
| 已修补的内侧支撑挡住下一次余料投送 | 仅允许账本确认属于本体的支撑，外槽占用、未加载、机器和权限检查保留 |
| 空 NBT 清空已验证的伤口 | 拒绝读入，保留原记录和版本 |
| 洞穴空气或虚空空气被当作明确的缺口 | 只认普通空气，其他未知占用不自动修补 |

复现时分组得到 5 项和 2 项失败。改后专项 71 项通过，全量柔性 475 项通过，普通 Sable 12 项通过。普通构建、柔性构建、发行包检查、离线几何和 44 项 Python 测试通过。GameTest 中故意破坏一次区块快照，原日志保留错误及堆栈。验收器只接受一次匹配注入调用链且随后有落盘回读和成功重试的预期拒绝。缺少回读、重复错误或换成其他调用者仍失败。

这组修复覆盖工坊和伤口识别。没有把工坊库存接入整模，没有模拟断电或声称区块文件和账本跨文件原子提交。第三方已经更换目标或阻止撤销时保留异常，不覆盖其现场。此步无存档格式变化，回退可对这次提交单独执行 `git revert`，会重新暴露表内风险。

复查使用 `./gradlew -Pflex verifySableRelease build`、`./gradlew -Pflex -PsableLab runGameTestServer`、`python3 -B tools/check_gametest_baseline.py --gametest 日志` 和 `python3 -B tools/verify_flex.py --gametest 日志 --jar build/flex/libs/witherstorm-*.jar`。本次用隔离目录及已缓存的游戏资源，运行任务另加 `--offline -x downloadAssets`。
