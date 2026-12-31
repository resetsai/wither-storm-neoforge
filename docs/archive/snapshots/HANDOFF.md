> **历史归档快照（`ba06b9e`）**：本文件保留为 `ba06b9e` 时期历史交接记录（Tier 4 历史证据），`M6.5a` 全身原格与 `M6.5b` 第 2 条等后续里程碑已在 `main` 闭环。新会话请从 [`AGENTS.md`](../../../AGENTS.md)、[**文档权威索引**](../../INDEX.md)、[`docs/agent-engineering-guide.md`](../../agent-engineering-guide.md)、[`ROADMAP.md`](../../../ROADMAP.md) 与开放 GitHub Issues 获取当前主线任务。

# 从 ba06b9e 接力

**首先复验第二臂松键上升（H01，#7）。** 基线 `ba06b9e17b5780c673945f62cb4ce14939eb1cbd`。只引用该提交及以前的证据。任务表是未来计划。路径缩写见 [架构](../../architecture.md#基线实现与不变量)，取舍见 [决策](DECISIONS.md)。

## 能力边界

| 轨道 | 已有证据 | 未完成 |
|---|---|---|
| M6.5b 运动与访客 | [第十二档](../reports/flex-storm-handoff.md) 跨两次片，松键后抬升 41.02656 格，石料保持 5 件。[原格容器](../reports/flex-native-cell.md) 有 17 圆石重取对照 | 上升臂合帧仍有失足或纠正。跨臂根、动态菜单、通用访客 AI 与独立服多人未验 |
| M6.1/2/4 动作与攻击 | 3,000 格原稿、三头十三臂、[巡视](../reports/flex-patrol.md)、[眼损](../reports/flex-eye.md)、[方弹](../reports/flex-shot-flight.md)、[夹咬](../reports/flex-bite.md) 有分场证据 | 无人常驻自主协攻、复杂建筑撕扯、全身任意运动下的避碰尚未验收 |
| M6.2a/3 材料 | [原格受损](../reports/flex-storm-scars.md)、[整模扣格入仓](../reports/flex-stage-supply.md)、[服务端托管交还](../reports/flex-stage-hand.md)；[到货修补](../reports/flex-tissue-repair.md) 属工程臂 | 整模缺损到真实修补、同化、采集、重开的闭环，双端真实拦截 |
| M6.5 图形 | [逐格实验](../../rendering/flex-exact-renderer.md)、[投影](../../rendering/flex-storm-shadow.md)、[弹体实拍](../reports/flex-shot-face.md) | 默认仍为 STANDARD。动态影子全覆盖、目标笔记本性能待实测 |
| M5 兼容 | [工程臂](../../guides/flex.md) 机器与双人库存、[原格居民](../reports/flex-mobile-authority.md) 农田对照 | 不代表主世界访客能原生操作异地农田，未证明整模任意机器兼容 |

## H01 的直接复现

[第二十一档](../reports/flex-storm-lease-handoff.md) 运行的是 `29e07e8`。2476/2477 有材料交接，2482 踩上黑曜石，2495 纠正，未见 STORM_RECHECK。接地 63/88，100 次物品采样每次五件。`ba06b9e` 的 `T/StormJoinTests::StormJoinTests.twoInputsNearRelease` 复算 2490→2493 再补余段，2495 上升约 1.973 格。49 项通过仅为 11 类专项，不能代替修后实机。

在仓库根执行。第一条应通过，第二条应因位置校正退出 1。两份日志不能拼接。

```bash
python3 -B tools/check_storm_handoff.py --stopped --negatives docs/flex-storm-handoff-rise-results.txt
python3 -B tools/check_storm_handoff.py --timing --stone --stopped --centres --negatives docs/flex-storm-two-steps.txt
```

新场次仅用隔离副本和新建世界。确认没有既有 director 脚本。保留完整运行日志，不能把镜头坐标当脚位。

```bash
set -eo pipefail
mkdir -p run/flex-showcase
test ! -e run/flex-showcase/director.txt
cp tools/recipes/storm-bridge-rising.txt run/flex-showcase/director.txt
log=$(mktemp)
echo "$log"
./gradlew -Pflex -Pshowcase runClient | tee "$log"
python3 -B tools/check_storm_handoff.py --timing --stone --stopped --centres --negatives "$log"
```

## 短循环任务

每轮仅选依赖已满足的一行。每次代码提交均跑 [AGENTS 的标准验收](../../../AGENTS.md)，表中追加专项。T 指柔性 GameTest 源，列出的方法须在实际运行中执行，脚本用 Python 3。证据不足保持未完成。

| 编号 / 依赖 | 目标和止步点 | 核心入口与可复用经验 | 必验 / 完成标准 |
|---|---|---|---|
| H01 / 无 | 按上方配方复跑，不调参数 | `S/PerfFloorLanding::PerfFloorLanding.afterServer`、`F/StormSupport::StormSupport.confirmedStep`。分开记玩家逻辑刻、收到姿态和服务器刻 | 跑上述三次核对。新场无纠正、跨两种石面、中心移交、松键承托、五件守恒、按时退票才算通行。失败则留首个分歧输入 |
| H02 / H01 有失败 | 将第一处偏差写成一项重放，不改生产路径 | `T/StormJoinTests::StormJoinTests.twoInputsNearRelease` 与 `T/StormRideTests::StormRideTests.delayedArmBurst`。固定旧片、实际脚点与已收链 | 重现原失败，缺一帧、足点加高 0.001 和旧代次均拒绝 |
| H03 / H02 | 只修已定位的一个移交分支，不改九格界或全局速度 | `F/StormSupport::StormSupport.latestReachable`、`F/StormLandingLease::Watch.next`。接触证明与观察资格分算 | H02 转绿，H01 新档完整通过，原负例仍拒绝，不能增列或延期 |
| H04 / H01 通过或 H03 | 验移动中单桶一次开关，不加双箱 | `F/StormNativeAction::StormNativeAction.open`、`F/StormStorage::StormStorage.matches`。追同一实例 | 复用 [原格脚本](../logs/flex-native-cell.txt)，17 件总量含光标不变，撤票和换实例旧菜单均失效，重开可取回 |
| H05 / H04 | 只验证主世界普通访客跨邻片，不迁移 AI | `F/StormFloor::StormFloor.transfer`、`F/StormJoin::StormJoin.paired`。复用 [访客对照](../reports/flex-mobile-authority.md) | 跑 `T/StormJoinTests::StormJoinTests.recreatedActor`，真实访客 UUID、维度不变，缺片不能沿用旧支撑 |
| M01 / 无 | 核对单格战损来源，不自动修 | `F/StormScars::StormScars.observe`、`sample`。对照真实列、原始空气、玩家替换 | 跑 `tools/check_storm_scars.py` 和 [爆炸对照](../reports/flex-explosion-test.md)。原格 TNT 缺口重开保留，主世界旁爆不凭空扣格 |
| M02 / M01 | 仅验证单个原格的修补资格，不改库存 | `F/WoundFront::WoundFront.inspect`、`F/TissueBook::TissueBook.owns`。先复用工程臂逐面规则 | 跑 `T/WoundFrontTests::WoundFrontTests.independentFaces`、`linerBreach`。补原格对照，衬满、失根、预留、占用或未知均拒绝 |
| M03 / M02 | 一份已授权天然材料补一格，不做自动调度 | `F/StageSupply::StageSupply.balance`、`F/GrowthChunk::GrowthChunk.confirm`。先写所有权转移方案，确认前不重复发货 | 新增成功、事件否决、重开用例，实格和账本回读一致，重试不双扣。未明确新守恒式前只交测试设计 |
| M04 / M03 | 单格同化后两种工具分别验，不推广任意 NBT | `F/TissueHarvest::TissueHarvest.destroy`、`F/BlockCargo::BlockCargo.silk`。区分玩家建筑 | 跑 `T/TissueIdentityTests::TissueIdentityTests.sameStateForeignChest`。精准原物、普通一块且无内容物、非组织不受影响 |
| M05 / 无 | 两个真实客户端争一份材料，不改拦截手势 | `F/StageSupply::StageSupply.intercept`、`place`。以服务器最近可见 ID 仲裁 | 跑 `T/StageSupplyTests::StageSupplyTests.stageNearestOnly`、`stageUncertainPlacement`。一人成功、断线重开可交还、另一人无副本 |
| A01 / 无 | 复验侧头半闭与后牙，不改原稿 | `F/motion/StormHeads::StormHeads.coordinate`、`F/motion/StormRig::StormRig.jawMix`。区分共面与共棱 | 跑 `tools/check_storm_hinge.py --mouth`、`tools/check_storm_teeth.py models/storm-v1/data --surfaces`。同机位侧面和正面无拉丝、白牙扭曲或穿插 |
| A02 / 无 | 单条外臂待机转下探再收势，不做多臂分配 | `F/motion/ArmDirector::ArmDirector.update`、`F/StormContact::StormContact.paths`。观察根切线与余摆 | 跑 `tools/check_storm_arms.py models/storm-v1/data --reject-fold` 和 `T/StormContactTests::StormContactTests.fastTipCrossing`。实录根部先动，记录交叠与实际首碰 |
| A03 / 无 | 复验一次出膛途中换绑，不加新攻击 | `F/StormStage::StormStage.revokeUnsafe`、`F/StormShotWard::StormShotWard.live`。按实际执行刻撤权 | 用 [配对回放](../logs/flex-bond-replay.txt) 和 `tools/check_storm_bond.py 本场日志`。当前受托人及自身不受作用，普通第三方来源仍生效 |
| G01 / 无 | 固定一处洞口对比两档，不设新默认值 | `F/StormExactRenderer::StormExactRenderer.draw`、`F/StormScarView::StormScarView.render`。删面与补面一起查 | 跑 `tools/check_storm_exact.py`，STANDARD/EXACT 同位拍开孔、补回与重载，记录可见面和耗时，不留旧孔 |
| G02 / G01 | 单太阳方向核对投影，不动天空、用户设置 | `F/StormShadow::StormShadow.render`、`F/StormPipeline::StormPipeline.shadowCasting`。核对深度状态 | 按 [阴影实验](../../rendering/flex-storm-shadow.md) 跑 `tools/check_storm_solar.py run/flex-showcase/storm-solar --slice`。验包内轮廓、关包回退、重载无状态泄漏 |

**每轮交棒**　写基线与新提交、实际复现命令、单场正负样本、计数及运行环境、未验边界、下一项依赖。代码按独立提交回退，涉及存档先备份整档。不要用撤销代码替代数据恢复。
