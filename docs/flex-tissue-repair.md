# 由到口实物或仓库余料修补已登记伤口

适用于 `-Pflex` 的服务端接入，依赖同化身份、光束拆取和结构物料仓。本次只在 GameTest 测试末地的工坊夹具上证明：一块真实余料能补进已登记伤口，仓库少一份，落格外观符合决策 004。全身自动修补、客户端演出和 3,000 格原体维写入不在本次范围。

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

到口实物仍看 `TissueRepairTests`。用真实主世界方解石、光束移动实体和测试末地工坊验证。授权管理员由测试构造。未验证真实客户端、完整进程重启、专用服、双人，以及 3,000 格原体维上的余料修补。

本地三次柔性 GameTest 中 `StormTunnelTests.openTunnel` 未失败。提交 `fd8d96f9` 的 GitHub CI 有两次：push 场次 [52513600749](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52513600749) 得到 `All 358 required tests passed`；PR 场次 [52513627305](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52513627305) 仅 `opentunnel` 失败。失败日志为 `opentunnel failed at -11140215, -60, 12259719! Off-axis clearance rejected`，坐标仍是已知不稳定点 `(64584.5, 236.5, 136.5)`。同场次里 `FLEX_STOCK_REPAIR` 成功与拒绝标记都出现。本次不改 `StormTunnelTests`。
