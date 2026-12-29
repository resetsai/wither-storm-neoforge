# 由到口实物或仓库余料修补已登记伤口

适用于 `-Pflex` 的服务端接入，依赖同化身份、光束拆取和结构物料仓。工坊夹具上已证明：一块真实余料能补进已登记伤口；两块余料能依次补上两处已登记伤口。每成功一块仓库少一份，落格外观符合决策 004。承重断开后，未连根的远端伤口得到 `WoundFront.Reason.DISCONNECTED`，`healFromStock` 拒绝且不扣账；用真实石头接回并连根后，该远端伤口才能被余料补上。玩家用普通石头填上的已登记伤口不会被余料覆盖，也不会变成同化组织；再挖开后伤口重新可修。仓库无天然余料、或现场没有可修补伤口时，重复尝试修补不能自愈。已授权的工坊 `/flex swallow` 在材料进入该结构自己的仓库后，由同一名操作者调用一次 `healFromStock`；没有合格伤口时材料留在仓库。全身自动修补、无人值守修补、客户端演出和 3,000 格原体维写入不在本次范围。

## 到口实物

在服务端收到 `BeamExcavation.tick(world,mouth,hit)` 首次返回的物品后，以同一名授权创造操作者构造 `VolumeAccess`。

```java
for (var item : excavation.tick(world, mouth, hit)) {
    if (growth.heal(ctx,item)) continue;
    // The original entity remains available to the delivery controller.
}
```

成功时内部已消费该件物品。失败时不要补发，不要丢弃原物品。只有当前光束由同一操作者拆取、已实到口部且仍处于控制期内的一件天然材料有效。相同物品、玩家掉落物、已释放物品以及伪造客户端坐标均不能触发修补。

## 仓库余料

`GrowthLedger.healFromStock(ctx)` 从该结构自己的 `StormReserve` 取出一块天然实心余料，不另建可操作库存，也不经过 `StormScars`。选伤口、玻璃衬里、预留和同化仍走 `WoundFront`、组织账本和决策 003、004。

```java
if (growth.healFromStock(ctx)) {
    // The warehouse has already lost the same unit that now occupies the wound.
}
```

- 当前网格快照必须有效。按操作者眼睛至伤口中心的距离选择最近的有效修复面，平局按局部坐标排序。显式预留、普通玻璃、玩家占位、未登记空气、没有连通组织面的伤口不会生长。
- 选中后检查主世界和逻辑坐标权限、占用、实体、活塞行程和越界形状。沿用既有 `GrowthRules.clear` 对管理员视距和活动区块的限制。许可被拒时不自动换一个目标。
- `VolumeActionEvent` 的 ABSORB 和 PLACE 都须通过。只在工坊真实空气上尝试一次临时放置，经过原版可取消放置事件后，复核操作者、位置、各格材料与来源连通。拒绝时仅回滚自己未被第三方替换的临时格。成功写入并复查后才从仓库扣一份，通知原版邻居，核实区块写入，最后记录同化、成长历史并保存台账。
- 同一份余料只能成功一次。空仓库、写入失败或回滚后，仓库与世界不能同时持有该材料。新修复位置在下一张有效网格快照中才能继续向相邻伤口生长。方块区块文件和台账没有跨文件原子提交。进程硬中断和恶意模组主动改写世界不在此处的一致性保证内。

到口实物路径仍按物品至伤口中心选面。显式预留、普通玻璃、玩家占位规则与余料路径相同。成功时消费同一实体。

## 失败对照与实测

动手前当前树没有覆盖“成功把一块余料补进已登记伤口并扣账”的 GameTest。先加入 `TissueStockRepairTests`，当时 `healFromStock` 固定拒绝。本地 `./gradlew -Pflex -PsableLab runGameTestServer` 得到：

```text
stockwoundrepaired failed ... Leftover did not fill the registered wound once
stockrepairrejected failed ... Glass consumed leftover
2 required tests failed
```

第二条失败是测试在写入玻璃的同一刻读取了尚未刷新的投影快照，不是实现已经放行玻璃。随后实现余料修补，并在玻璃写入后等待下一张快照再断言拒绝。

修复后同命令：`All 358 required tests passed`。日志标记：

```text
FLEX_STOCK_REPAIR leftover=1 consumed=1 wound=filled assimilated=1 shell=storm_block replay=0 reload=ok stock=0
FLEX_STOCK_REPAIR empty=blocked nativeAir=blocked glass=blocked reserved=blocked placeVeto=rollback stock=1 world=0
FLEX_STOCK_REPAIR rig=... target=19, 1, 1 block=Block{minecraft:calcite} stock=0
```

成功路径：伤口被真实方解石填上，仓库从 1 变为 0，投影表面为 `witherstorm:storm_block`，NBT 往返后不复制。拒绝路径：空仓库、未登记空气、玻璃覆盖、预留格、放置事件否决后回滚，仓库仍持有余料且世界保持空气或玻璃。

## 两处伤口依次修补

任务 01 要求在测试末地工坊夹具上，用仓库余料依次补上两处已登记伤口。一次 `healFromStock` 只提交一块。第二块必须等第一块进入下一张有效网格快照后才能成为修复源。选材仍走 `peekNatural` 字典序，选伤口仍走操作者眼睛最近、平局按局部坐标。未改决策 003、004、005，也未改公共选面。open-questions 第 11 条仍待用户拍板，本次沿用现有做法。

动手前当前树没有覆盖“两块余料依次补上两处已登记伤口”的 GameTest。先加入 `TissueStockMultiWoundTests`。夹具号现为 485、486、487：`main` 上 `TissueStockRepairTests` 用 480/481，`TissueStockGlassTests` 用 490–494；并行草稿 PR #15 的 `TissueDisconnectRepairTests` 用 482/483。实现未改。第一次本地 `./gradlew -Pflex -PsableLab runGameTestServer` 得到：

```text
stockchainedlayerwaitssnapshot failed ... Second leftover did not fill the next layer
stocktwowoundsrepaired failed ... Second leftover did not fill the remaining wound
stockmultiwoundrejected failed ... 仓库缺少可用的修复材料
3 required tests failed
```

这三处失败来自测试夹具，不是实现连补两格或复制余料。成功路径的辅助断言在第二块落格后仍要求第一处保持空气；拒绝路径在写入余料后用 `ledger.read(rig.growth.save())` 把尚未同步的空仓库读了回来。改正测试后，同一实现、同一命令得到对照通过。没有为了制造失败去改选面。

第一轮改正测试后的同命令：`All 361 required tests passed`。当时日志标记为：

```text
FLEX_STOCK_MULTI first=19,1,1 second=26,1,1 leftover=2 consumed=2 stock=0 assimilated=2 shell=storm_block sameTick=blocked replay=0 reload=ok
FLEX_STOCK_MULTI chain=19,1,1->20,1,1 waitSnapshot=blocked nextFace=west leftover=2 consumed=2 stock=0 assimilated=2 reload=ok
FLEX_STOCK_MULTI empty=blocked nativeAir=blocked oneCall=one sameTick=blocked glass=blocked reserved=blocked playerFill=blocked placeVeto=rollback stock=1 worldFilled=1
```

成功路径：两处互不相邻伤口 `(19,1,1)` 与 `(26,1,1)` 先后被真实方解石填上，仓库从 2 变为 0，投影表面为 `witherstorm:storm_block`，NBT 往返后不复制。同一刻第二次调用不能在新快照前再补一格。相邻第二层 `(20,1,1)` 在第一块进入新快照前保持无修复源；快照更新后从西面继续生长。拒绝路径：空仓库、未登记空气、一次调用只补一格、玻璃、预留、玩家填上的伤口、放置事件否决后回滚。中途拒绝时已补上的第一处保持原样，仓库仍持有剩余余料。既有 `TissueStockRepairTests`、`TissueRepairTests`、`TissueIdentityTests.deliveredGrassStartsNextLayer`、`WoundFrontTests` 继续作为守护。

第二审后只改测试和文档。成功路径先放入 1 份余料，两处伤口都是 `READY`；第一块进入新快照后核对 `snapshotFilled(chosen)`、另一处仍 `READY`、外壳为风暴方块，并且不能再补第二格，然后再放入第二份余料。拒绝路径在已补 1、拒 1、仓库仍为 1 时做 `GrowthLedger.save` / `read` 往返，覆盖 `StormReserve`。夹具槽位改为 485、486、487。当前源码第 43 行（审查时第 42 行）的 `ledger.read(rig.growth.save(),rig)` 把结构台账拷进测试台账；`StormIntakeTests.Test` 新建的 `ledger` 是空的，删掉后拒绝路径没有组织账本，所以保留。

为证明新断言会失败，临时把快照核对改成查尚未填上的另一处，并把往返后的仓库数改成 0，未提交该破坏。本地 `./gradlew -Pflex -PsableLab runGameTestServer`：

```text
stocktwowoundsrepaired failed ... First fill missing from the next snapshot
stockmultiwoundrejected failed ... Reload copied leftover or lost the remaining wound
2 required tests failed
```

恢复正确断言后，同一实现、同一命令得到 `All 361 required tests passed`（rebase 前基线）。rebase 到 `main` 的 `300e0fb` 后，同命令得到 `All 366 required tests passed`。当前树日志标记：

```text
FLEX_STOCK_MULTI first=19, 1, 1 second=26, 1, 1 leftover=2 consumed=2 stock=0 assimilated=2 shell=storm_block sameTick=blocked oneStock=blocked replay=0 reload=ok
FLEX_STOCK_MULTI chain=19,1,1->20,1,1 waitSnapshot=blocked nextFace=west leftover=2 consumed=2 stock=0 assimilated=2 reload=ok
FLEX_STOCK_MULTI empty=blocked nativeAir=blocked oneCall=one sameTick=blocked glass=blocked reserved=blocked playerFill=blocked placeVeto=rollback stock=1 worldFilled=1 reload=ok chosen=19, 1, 1
```

到口实物仍看 `TissueRepairTests`。用真实主世界方解石、光束移动实体和测试末地工坊验证。授权管理员由测试构造。未验证真实客户端、完整进程重启、专用服、双人，以及 3,000 格原体维上的余料修补。

## 玻璃衬里上的余料落格

任务 02 在同一测试末地工坊夹具上补真实落格对照。伤口仍是 `(19,1,1)`。四面组织邻居换成真实 `minecraft:glass` 后，空腔内部保持空气；半包覆只留枚举顺序最后的东面，精确断言修复源是东面；拆掉西面玻璃后先补开口，再向内补；对角玻璃旁只留西、上两面，封住东、下后仍能补；`FlexRig.save` / `FlexRig.read` 往返后玻璃仍阻断，拆开一面后同一 `access(player)` 能落格。写入玻璃后都等到下一张有效网格快照再调用 `healFromStock`。未改 `WoundFront`、`TissueRepair`、决策 003，也未削弱 `TissueStockRepairTests.stockRepairRejected` 里“玻璃覆盖伤口则拒绝”的断言。

先加入 `TissueStockGlassTests`，当时修补实现未改。本地第一次 `./gradlew -Pflex -PsableLab runGameTestServer`：

```text
stockglassbreach failed ... Breach veto left material in both places
1 required tests failed
FLEX_STOCK_GLASS sealed=blocked glass=4 nativeAir=empty stock=1 world=0 reload=ledger
FLEX_STOCK_GLASS half=filled source=exposed glass=west stock=0 assimilated=1
FLEX_STOCK_GLASS reload=blocked glass=4 stock=1 world=0
FLEX_STOCK_GLASS diagonal=ignored nativeAir=empty stock=0
```

`sealed`、`half`、`reload`、`diagonal` 在实现前已经通过，记为对照。`stockglassbreach` 失败是测试在写入仓库余料后又用 `rig.growth` 覆盖了测试台账，否决前仓库已被清空，不是余料穿过玻璃。把余料写回结构台账后再跑同命令：`All 363 required tests passed`。日志标记：

```text
FLEX_STOCK_GLASS sealed=blocked glass=4 nativeAir=empty stock=1 world=0 reload=ledger
FLEX_STOCK_GLASS half=filled source=exposed glass=west stock=0 assimilated=1
FLEX_STOCK_GLASS breach=west opening=filled interior=filled glass=3 stock=0 veto=rollback
FLEX_STOCK_GLASS reload=blocked glass=4 stock=1 world=0
FLEX_STOCK_GLASS diagonal=ignored nativeAir=empty stock=0
```

拒绝时仓库余料仍在，伤口保持空气，玻璃不被余料替换。成功时只消耗与落格相同的一份，外观仍走同化。弯曲中的真实余料落格、原体维玻璃、运输途中新放玻璃、客户端和专用服未验证。这里的“重载”是 `FlexRig.save` / `FlexRig.read` 往返，不是区块卸载或存档重载；后两项未验证。

第二审后只改测试和文档。半包覆改为盖住下、上、西，只留东面，并断言 `source==EAST`。对角改为封住东、下，只留紧挨对角玻璃的西、上，并断言仍能补、已同化、表面为风暴方块。夹具槽位仍是 490–494：`main` 上 `TissueStockRepairTests` 用 480/481；并行草稿 PR #16 现用 485–487，PR #15 用 482/483，都不占用 490–494。`run(465)` 与 `timeoutTicks = 500` 沿用同类修补测试；本轮加长后的重载用例仍在时限内结束。

为证明新断言会失败，临时把半包覆改成断言西面、把对角改成断言拒绝，未提交该破坏。本地 `./gradlew -Pflex -PsableLab runGameTestServer`：

```text
stockglasshalf failed ... Half lining blocked the exposed face
stockglassdiagonal failed ... Diagonal glass blocked repair or native air was filled
2 required tests failed
FLEX_STOCK_GLASS sealed=blocked glass=4 nativeAir=empty south=empty stock=1 world=0 reload=ledger
FLEX_STOCK_GLASS breach=west opening=filled interior=filled glass=3 stock=0 veto=rollback source=west
FLEX_STOCK_GLASS reload=flexrig-save-read blocked=1 opening=filled interior=filled glass=3 stock=0 source=west
```

恢复正确断言后，同命令得到 `All 363 required tests passed`。日志标记：

```text
FLEX_STOCK_GLASS sealed=blocked glass=4 nativeAir=empty south=empty stock=1 world=0 reload=ledger
FLEX_STOCK_GLASS half=filled source=east glass=down,up,west stock=0 assimilated=1
FLEX_STOCK_GLASS breach=west opening=filled interior=filled glass=3 stock=0 veto=rollback source=west
FLEX_STOCK_GLASS reload=flexrig-save-read blocked=1 opening=filled interior=filled glass=3 stock=0 source=west
FLEX_STOCK_GLASS diagonal=ignored source=up nativeAir=empty south=empty stock=0 assimilated=1
```

## 断开与接回

动手前当前树没有 GameTest 把 `healFromStock` 和长臂断开/接回放在同一场景。`ConnectivityTests.severAndRepair` 只验证机房质量、支撑、库存和驾驶恢复，接回用测试放入的石头，没有余料修补。先加入 `TissueDisconnectRepairTests`。夹具在测试末地 44 格长臂 X=21 挖开整截面，预留断面伤口以免余料先补断面，再在远端 `(23,1,4)` 登记伤口。两侧箱子分别放入 3、5 颗钻石。

第一场本地 `./gradlew -Pflex -PsableLab runGameTestServer`：

```text
rerootedstockrepaired failed ... Rooted repair filled the disconnected distal wound
1 required tests failed
FLEX_DISCONNECT_REPAIR severed=DISCONNECTED stock=1 wound=empty inventory=3+5
```

`severedStockRejected` 当场通过，说明未连根远端已被 `DISCONNECTED` 拒绝。`rerootedStockRepaired` 失败是测试在拒绝后用 `rig.growth` 存档重读台账，把尚未写回的余料清掉，连根一侧的合格伤口因此没拿到材料。这不是实现把远端填上。

第二场同命令：

```text
FLEX_STOCK_REPAIR rig=... target=19, 1, 1 block=Block{minecraft:calcite} stock=0
rerootedstockrepaired failed ... Stone reroot did not restore the distal half
1 required tests failed
```

连根一侧伤口已被余料补上，远端仍空。失败是测试对空气伤口格调用 `Connectivity.rooted`；空格没有归属标签。石头接回后日志已出现该结构的 `FLEX_REWEIGH` 与 `FLEX_CLEAR`。

第三场同命令：`All 360 required tests passed`。未改 `WoundFront`、`healFromStock` 或选伤口规则。日志标记：

```text
FLEX_DISCONNECT_REPAIR severed=DISCONNECTED stock=1 wound=empty inventory=3+5
FLEX_DISCONNECT_REPAIR rerooted=READY stock=consumed wound=filled assimilated=1 inventory=3+5 shell=storm_block
FLEX_STOCK_REPAIR rig=... target=19, 1, 1 block=Block{minecraft:calcite} stock=0
FLEX_STOCK_REPAIR rig=... target=23, 1, 4 block=Block{minecraft:calcite} stock=0
```

断开后远端保持空气，仓库仍为 1。连根一侧若另有合格伤口，现有选面规则可以补那一处，远端仍空。玩家石头接回后不成为同化组织，远端改由已连根的相邻组织供源，余料补上后外观为 `witherstorm:storm_block`。两侧钻石仍是 3+5，主世界没有复制箱子。玻璃、预留、空仓库和写入否决仍由 `TissueStockRepairTests` 拒绝。未验证真实客户端断开实录、专用服、双人和原体维断开。

审查后只改测试：`refresh()` 改为只读 `ledger.read(rig.growth.save(), rig)`，加余料后写回 `rig.growth`，库存断言必须经过台账往返。连根对照伤口改到比远端更远的 `(12,1,4)`，避免最近伤口选择掩盖远端误修。四条结果分开断言。`backing.getX()>CUT` 对远端邻格恒真，已去掉。库存检查补上根部箱子的主世界投影，拒绝后再复核。日志改打当场读到的值。槽位仍是 482、483。未改修补实现。

对照场先去掉加余料后的写回，本地同命令：

```text
rerootedstockrepaired failed ... Leftover did not survive ledger roundtrip: 0
severedstockrejected failed ... Leftover did not survive ledger roundtrip: 0
2 required tests failed
```

恢复写回后同命令：`All 360 required tests passed`。当场日志：

```text
FLEX_DISCONNECT_REPAIR severed=DISCONNECTED stock=1 wound=empty inventory=3+5
FLEX_DISCONNECT_REPAIR rerooted=INTACT stock=0 wound=filled assimilated=1 inventory=3+5 shell=Block{witherstorm:storm_block}
FLEX_STOCK_REPAIR rig=... target=12, 1, 4 block=Block{minecraft:calcite} stock=0
FLEX_STOCK_REPAIR rig=... target=23, 1, 4 block=Block{minecraft:calcite} stock=0
```

接回并补上远端后，伤口已登记损伤清除，`WoundFront` 当场读到 `INTACT`。

PR #14、#16、#17、#18 合入后，本分支 rebase 到 `main` 的 `932d690`。GameTest 基线改为 368，槽位仍是 482、483。本地 `./gradlew -Pflex -PsableLab runGameTestServer` 得到 `All 368 required tests passed`。`verify_flex.py --gametest` 与 `check_gametest_baseline.py --gametest` 均为 368。两条 `FLEX_DISCONNECT_REPAIR` 标记与审查恢复后的记录一致。rebase 后新头提交的自托管 CI 尚未回报。

本地提交前全量柔性 GameTest 得到 `All 360 required tests passed`，`StormTunnelTests.openTunnel` 与 `LooseItemFlowTests.survivalRemainder` 当场未失败。提交 `7e5fd70` 的 GitHub CI 有两次：PR 场次 [52531626421](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52531626421) 得到 `All 360 required tests passed`，两条 `FLEX_DISCONNECT_REPAIR` 标记都出现；push 场次 [52531602932](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52531602932) 得到 `2 required tests failed`。失败日志为 `opentunnel failed at 4257678, -60, -5025749! Occupied tunnel` 和 `survivalremainder failed at 4257635, -60, -5025599! 等待工作区区块更新超时`。同场次里两条断开修补标记都出现。随后只补失败记录的提交 `49339dd`，push 场次 [52533705462](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52533705462) 与 PR 场次 [52533717643](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52533717643) 都得到 `All 360 required tests passed`。本次不改 `StormTunnelTests`，也不改 `LooseItemFlowTests`。

本地三次柔性 GameTest 中 `StormTunnelTests.openTunnel` 未失败。提交 `fd8d96f9` 的 GitHub CI 有两次：push 场次 [52513600749](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52513600749) 得到 `All 358 required tests passed`；PR 场次 [52513627305](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52513627305) 仅 `opentunnel` 失败。失败日志为 `opentunnel failed at -11140215, -60, 12259719! Off-axis clearance rejected`，坐标仍是已知不稳定点 `(64584.5, 236.5, 136.5)`。同场次里 `FLEX_STOCK_REPAIR` 成功与拒绝标记都出现。本次不改 `StormTunnelTests`。

第二审提交 `1f4bb3c` 的 GitHub CI 两次都失败，五条 `FLEX_STOCK_GLASS` 标记都出现。push 场次 [52535615408](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52535615408) 仅 `opentunnel` 失败，日志 `opentunnel failed at 2724593, -60, -12177119! Off-axis clearance rejected`。PR 场次 [52535625317](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52535625317) 仅 `crossingwithinonetick` 失败，日志 `crossingwithinonetick failed at -13226160, -60, -4218621! Wrong marked damage DRAFT`，同刻 `STORM_CROSS mode=DRAFT` 的 `health=8.0 impacts=1`，本地同标记为 `health=10.0 impacts=0`。`main` 的 `24d652d` push 场次 [52527117361](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52527117361) 也仅 `opentunnel` 失败，日志 `Occupied tunnel`。本次不改 `StormTunnelTests` 或 `StormShotMotionTests`。

提交 `04e54ac` 的 PR 场次 [52537652395](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52537652395) 得到 `All 363 required tests passed`。同提交 push 场次 [52537645340](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52537645340) 仅 `opentunnel` 失败，日志 `opentunnel failed at 6921279, -60, -4193267! Occupied tunnel`。五条 `FLEX_STOCK_GLASS` 标记都出现。

提交 `319fb2b` 的 push 场次 [52539758490](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52539758490) 通过。同提交 PR 场次 [52539768530](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52539768530) 仅 `opentunnel` 失败，日志 `opentunnel failed at 3582494, -60, -7782566! Occupied tunnel`。五条 `FLEX_STOCK_GLASS` 标记都出现。以上 GitHub CI 提交号都是 rebase 前的哈希。

PR #17 与 PR #18 合入后，本分支 rebase 到 `main` 的 `2ce6f0f`。本地再跑质量手册第 6 节：Sable GameTest `All 12 required tests passed`，柔性 GameTest `All 363 required tests passed`。五条 `FLEX_STOCK_GLASS` 标记与第二审恢复后的记录一致。rebase 后新头提交的自托管 CI 尚未回报。

## 玩家填料、再挖开与无余料

任务 03 在同一测试末地工坊夹具上补三条对照。伤口仍是 `(19,1,1)`。玩家放入真实 `minecraft:stone` 后，伤口为 `OCCUPIED`，石头保持原样且不同化；再挖开后伤口回到 `READY`，余料才能补上并同化。仓库无天然余料时，已登记伤口保持空气。现场没有可修补伤口时，仓库里的余料也不会去填完整组织。写入石头或挖开后都等到下一张有效网格快照再调用 `healFromStock`。未改 `WoundFront`、`TissueRepair`、`healFromStock`、决策 003、004，也未削弱 `TissueTests.identityAndLining`、`WoundFrontTests.excludePlayerAndMachine`、`TissueStockRepairTests`、`TissueRepairTests`。用户已选定 open-questions 第 12 条方案 A：无材料时伤口保持缺口，不新增空手指令。

动手前当前树没有覆盖这三条余料写入路径。`TissueTests.identityAndLining` 只证明玩家石头使判定为 `OCCUPIED`。先加入 `TissuePlayerFillTests`。夹具槽位 520、521、522，避开 480–483、485–487、490–494。实现未改。第一次本地 `./gradlew -Pflex -PsableLab runGameTestServer` 得到 `All 371 required tests passed`。三条断言在实现前已经成立，记为对照。日志标记：

```text
FLEX_PLAYER_FILL playerFill=blocked stone=kept assimilated=0 stock=1 world=stone reload=ledger
FLEX_PLAYER_FILL rehit=filled source=ready stock=0 assimilated=1 shell=storm_block replay=0 reload=ok
FLEX_PLAYER_FILL noStock=blocked wound=empty stock=0 assimilated=0 intact=blocked reload=ledger
```

拒绝时玩家石头仍在，仓库计数不变。再挖开后成功修补才扣一份余料。无余料时伤口保持缺口。玻璃、预留、未登记空气和空仓库仍由既有测试拒绝。到口实物路径里，无关掉落物仍由 `TissueRepairTests` 拒绝。真实客户端空手挖掘、专用服、双人和原体维未验证。这里的台账往返是 `GrowthLedger.save` / `read`，不是区块卸载或存档重载。

提交 `7c8fefd` 的 GitHub CI 有两次。push 场次 [52574509007](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52574509007) 得到 `All 371 required tests passed`，三条 `FLEX_PLAYER_FILL` 标记都出现。pull_request 场次 [52574544802](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52574544802) 得到 `1 required tests failed`，仅 `opentunnel` 失败。失败日志为 `opentunnel failed at 8799201, -60, -4916616! Tunnel site not ticking`，`STORM_TUNNEL_UNREADY` 夹具 `(64584,236,136)` 未 ticking，探测范围内多数区块仍是 cold，`leftovers=[]`。同场次里三条 `FLEX_PLAYER_FILL` 标记都出现。本次不改 `StormTunnelTests`。该失败场次尚未复跑。

审查后在无余料路径补上空手、`Stage=EMPTY` 和无 `Cargo` 断言，并在台账读回后的拒绝调用后再核仓库、伤口和同化。补强后本地 `./gradlew -Pflex -PsableLab runGameTestServer` 得到 `All 371 required tests passed`。

## 工坊吞入后优先修补

任务 05 从 `main` 的 `93dc2d7` 开工。当时全量基线 368。`StormIntake.advance` 在 `toStock` 到达后只 `arrive` 入仓。`healFromStock` 仍只被 GameTest 直接调用。标准伤口 `(19,1,1)` 落在最近外壳附着面的支撑区。当前入仓仍复用外壳选点，伤口预留或支撑被挖开后，`/flex swallow` 会在启动时拒绝。入仓并不把材料放到该附着面，因此仓库接收跳过 3×3 完好面板和面板预留检查，仍核验区块加载、视线、活塞净空和连通支撑。支撑格本身是开口伤口时，改查其相邻承重格是否连根。`/flex coat` 规则未改。

先加入 `TissueSwallowRepairTests`。第一场在入仓仍被外壳预留挡住时，本地 `./gradlew -Pflex -PsableLab runGameTestServer` 得到：

```text
swallowpreferrepair failed ... 最近的外表面 19, 1, 0 · 外表面或支撑区域已预留
swallownbtheld failed ... 最近的外表面 19, 1, 0 · 外表面或支撑区域已预留
swallowpreferrejected failed ... 最近的外表面 19, 1, 0 · 外表面或支撑区域已预留
3 required tests failed
FLEX_SWALLOW_REPAIR noWoundStored=1 wound=empty growth=empty occupied=989
```

无伤口对照当场通过。有伤口的三场失败是启动被外壳支撑预留挡住，还不是“入仓后伤口仍空”。

打通有伤口时的入仓、尚未接线修补后，同命令：

```text
swallowpreferrepair failed ... Swallowed leftover did not fill the registered wound
swallowpreferrejected failed ... Write failure left material in both warehouse and world
2 required tests failed
FLEX_SWALLOW_REPAIR noWoundStored=1 wound=empty growth=empty occupied=989
FLEX_SWALLOW_REPAIR nbtHeld=1 packed=1 wound=empty stock=1
FLEX_SWALLOW_REPAIR disconnected=DISCONNECTED stock=0 wound=empty source=kept
```

`swallowPreferRepair` 失败符合任务要求：吞入已入仓，伤口仍空。拒绝场失败是测试按接线后的放置否决写断言，当时修补尚未接线。断开场在承重切断后 `driveable` 为假，吞入启动被拒绝，来源花岗岩仍在，仓库为 0。

接线后第一场：

```text
swallowpreferrepair failed ... 缺失已吞入物料
swallowpreferrejected failed ... Swallow stalled 吸入 1/1 · 飞行 37 刻 → 19, 1, 0
2 required tests failed
FLEX_STOCK_REPAIR rig=... target=19, 1, 1 block=Block{minecraft:granite} stock=0
FLEX_SWALLOW_REPAIR preferRepair 尚未打出
```

成功修补已把最后一份花岗岩写入伤口，但 `STORED` 回执仍要求仓库非空，台账读回失败。拒绝场连续多次吞入，单次飞行约 38 刻，原先 160 刻上限不够。随后允许修补花掉最后一份仓库材料，并把拒绝场停滞上限提高到 500 刻。

修复后同命令：`All 373 required tests passed`。日志标记：

```text
FLEX_SWALLOW_REPAIR preferRepair=filled source=0 stock=0 assimilated=1 shell=storm_block occupied=989 reload=ok
FLEX_SWALLOW_REPAIR noWoundStored=1 wound=empty growth=empty occupied=989
FLEX_SWALLOW_REPAIR nbtHeld=1 packed=1 wound=empty stock=1
FLEX_SWALLOW_REPAIR glass=blocked reserved=blocked playerFill=blocked placeVeto=rollback nativeAir=blocked permission=held stock=5
FLEX_SWALLOW_REPAIR disconnected=DISCONNECTED stock=0 wound=empty source=kept
FLEX_STOCK_REPAIR rig=... target=19, 1, 1 block=Block{minecraft:granite} stock=0
```

槽位：496 优先修补，497 无伤口入仓，498 NBT 留仓，499 拒绝，501 断开。选材、选伤口和扣账仍走现有 `healFromStock`。无人值守不自动修补。未改 `StageSupply`、`StormTunnelTests`、决策 003、004、005。未验证真实客户端 `/flex swallow`、专用服和双人。

独立审查后，本分支先 rebase 到 `main` 的 `243ff48`，随后再 rebase 到 `5716f86`。入仓不再整段跳过 `CoatSite.conflict`。`STORED` 读回改为要求仓库非空，或 `healFromStock` 花掉最后一份时写下的 `StockSpent`。`preferRepair` 同时要求创造模式。补上入仓后失权和断开、多格吞入中途失权，以及拒绝场退还后的花岗岩与阶段断言。`swallowDisconnectedStored` 改名为 `swallowDisconnectedRejected`。

审查修补后第一场把连通支撑仍绑在已挖空的支撑格上，本地同命令：

```text
swallowpreferrepair failed ... 最近的外表面 19, 1, 0 · 缺少连通支撑
swallownbtheld failed ... 最近的外表面 19, 1, 0 · 缺少连通支撑
swallowpreferrejected failed ... 最近的外表面 19, 1, 0 · 缺少连通支撑
swallowpostarrivalpermission failed ... 最近的外表面 19, 1, 0 · 缺少连通支撑
swallowpostarrivaldisconnect failed ... 最近的外表面 19, 1, 0 · 缺少连通支撑
coatrefund failed ... io.github.resetsai.witherstorm.flex.GrowthTests$6
6 required tests failed
FLEX_SWALLOW_REPAIR storedMissingStock=rejected grown=unrelated
```

入仓在支撑格开口时改为核验相邻承重格连根后，第二场：

```text
swallownbtheld failed ... Swallow stalled 吸入 已暂停 · 飞行路径被占用
1 required tests failed
FLEX_SWALLOW_REPAIR preferRepair=filled source=0 stock=0 assimilated=1 shell=storm_block occupied=989 reload=ok
FLEX_SWALLOW_REPAIR postArrival=permission stock=2 wound=open remaining=1
FLEX_SWALLOW_REPAIR postArrival=disconnect stock=2 wound=open remaining=1
```

该 NBT 场启动后立刻报飞行路径被占用，同批其他吞入场已通过。未改飞行规则。第三场同命令：`All 376 required tests passed`。再 rebase 到 `5716f86` 后，同命令得到 `All 385 required tests passed`。日志标记：

```text
FLEX_SWALLOW_REPAIR preferRepair=filled source=0 stock=0 assimilated=1 shell=storm_block occupied=989 reload=ok
FLEX_SWALLOW_REPAIR noWoundStored=1 wound=empty growth=empty occupied=989
FLEX_SWALLOW_REPAIR nbtHeld=1 packed=1 wound=empty stock=1
FLEX_SWALLOW_REPAIR glass=blocked reserved=blocked playerFill=blocked placeVeto=rollback nativeAir=blocked permission=held stock=5 refund=granite
FLEX_SWALLOW_REPAIR disconnected=DISCONNECTED stock=0 wound=empty source=kept
FLEX_SWALLOW_REPAIR postArrival=permission stock=2 wound=open remaining=1
FLEX_SWALLOW_REPAIR postArrival=disconnect stock=2 wound=open remaining=1
FLEX_SWALLOW_REPAIR storedMissingStock=rejected grown=unrelated
FLEX_STOCK_REPAIR rig=... target=19, 1, 1 block=Block{minecraft:granite} stock=0
```

新增槽位 502 入仓后失权，503 入仓后断开。`swallowStoredMissingStockRejected` 不占夹具槽。

## 修补格采集、双人争抢与普通掉落物

任务 13、15、16 在同一工坊夹具上补对照，详见 [同化库存的归属与连续修补](flex-tissue-identity.md)、[创造模式拦截](flex-stage-hand.md) 和 [散落物受力与取回](flex-loose-flow.md)。余料补上的格子按决策 004 分开精准采集与普通拆取。两名创造玩家争抢同一在途材料时至多一人得到。普通掉落物和落沙不能补伤口。实现未改。本地全量 `All 377 required tests passed`。

## 拒绝、撤销、断线与旧档不误清空玩家容器

任务 18 在同一工坊夹具上补对照。伤口仍是 `(19,1,1)`。玩家箱子里放 6 颗绿宝石。仓库余料修补、旁观采集、取消的 `BreakEvent`、夹具断线和 `GrowthLedger.save` / `read` 之后，玩家箱子和槽位都还在，不掉落，也不变成同化材料。台账重读会解开同化容器的活绑定；在重新绑定前拒绝采集，绑定恢复后错开准星仍拒绝，旁边玩家箱子和同化箱子里的 4 颗钻石都保持原样。同化箱子若紧挨玩家箱子，`BlockCargo` 因邻格有方块实体而拒绝采集，两只箱子的内容都不动。未改 `TissueHarvest`、存档格式、决策 004，也未削弱 `TissueIdentityTests`、`TissueTransferTests` 与任务 13 测试。不把旧档里无法判别的容器强制改成同化或强制清空。

动手前当前树没有覆盖任务 13 修补格上的拒绝、撤销、断线和旧档重读。先加入 `TissueContainerSafetyTests`。夹具槽位 560 至 564。实现未改。本地全量失败场次：

```text
neighborchestkeep failed ... Cannot harvest assimilated neighbor
reloadkeep failed ... Rebound reload lost chest contents or assimilation
2 required tests failed
```

当时邻箱与玩家箱子同向，可能联成双箱；测试台账与 `rig.growth` 也不是同一份。邻箱改为朝北、同化后写回 `rig.growth`，重读后的绑定改查活台账。随后误把玩家箱子朝向写成西向，五条都失败：`Player chest was assimilated or not placed`。去掉该朝向断言后，邻箱采集仍失败，因为邻格玩家箱子带方块实体，采集按现有规则拒绝。对照改为断言拒绝且两箱内容保持后，本地 `./gradlew -Pflex -PsableLab runGameTestServer` 得到 `All 396 required tests passed`。日志标记：

```text
FLEX_CONTAINER_SAFE rejectKeep=1 playerChest=6 assimilated=0 stock=1 spectator=blocked drops=0
FLEX_CONTAINER_SAFE cancelKeep=1 playerChest=6 assimilated=0 drops=0
FLEX_CONTAINER_SAFE disconnectKeep=1 playerChest=6 assimilated=0 stock=1 drops=0
FLEX_CONTAINER_SAFE reloadKeep=1 playerChest=6 assimilatedChest=4 assimilated=1 drops=0
FLEX_CONTAINER_SAFE playerChest=6 neighborChest=4 neighborHarvest=blocked assimilatedKept=1
```

真实断线客户端、完整进程重启、专用服和原体维采集未验证。这里的台账往返不是区块卸载或存档重载。
