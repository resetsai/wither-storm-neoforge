# 整模实材环流与保管

`-Pflex` 的 `StageSupply` 每个整模 ID 一份，保管由 `TendrilCut` 完成扣款的天然方块，以及本体核实破坏后进入环流的残骸。进入环流的是一件真实材料的服务端记录。网络只传运动参数，客户端画的方块不能落地、掉落或再次计入库存。接口不接收掉落物、装备、机器、任意坐标或玩家提交的方块数据。

## 调用顺序

1. 首次允许拆地前，先让整模的持久 ID 落盘。重开、播放、暂停、改比例均使用同一 ID。用该 ID 建立一个 `TendrilCut` 和一个 `StageSupply`，主世界可保存的服务端线程执行 `load(world)`。停播时仍可查询旧档手持，不从磁盘恢复破坏权限。
2. 有效姿态就绪后 `recover(world,center,radius)` 尝试补交上次未确认的收据。有待付材料但来源区块尚未激活时返回 false，不强制加载。仅在来源重新可核或新一轮授权前重试，避免逐帧读磁盘。歧义或存盘失败会抛出异常，应暂停拆取和交付，保留文件核对。
3. 每个有效姿态调用一次 `tick(world,center,radius)` 或带 `RingControl` 的重载。用 `receive(world,receipt,center,radius)` 接收这一帧真实拆取产生的收据，来源记为 `ATTRACTED`。用 `receiveDebris` 接收已核实的本体残骸，来源记为 `DEBRIS`。收据接收会自行确认，调用者不得另行 `ack`。返回 false 也不能销毁待付收据。已确认的旧回调没有待付记录时也返回 false。
4. 将相同的中心、半径、`time()`、`units()` 传给 `FlowBroadcast.publish`。暂停、换场和离开时重置广播，不能把库存当作演出状态清空。半径由 `FlowPath.valid` 校验，当前支持 12 至 4096。中心可高于原版建筑上限，首次入流距离上限为 8192。飞到环带的时间取自 `FlowPath.ingress`。环内总数未超过 `N_max` 时持续绕行，不因停留满 400 刻入仓。超过上限后，最老的普通吸引块先进入退场，再处理残骸，碎块化结束后按原状态归入 `StormReserve`。在途和库存都不持有区块票据。
5. 空手抓取已按决策 013 停用。`pick(player)` 返回最近可见材料，供击落检测使用。`strike` 把命中块转为下坠。`intercept(...)` 一律返回 false，不把材料移入 `CarryRack`。
6. 旧档中已经抓住的材料仍可由 `carrying(playerUUID)` 读取，并由 `place(player,id,exact,clear)` 按原规则放回。放置意图在进入任意放置回调前落盘。确定回滚才退回手持，成功后持久扣除。

有人在场且工坊或后续原体修补入口报告合格伤口时，环流按 A+B+C 把一块材料交给 `WoundFront` 落格。无人在场不修补。仓库材料不用于修补身体。

## 所有权与存档

同一整档中须一起保留整模登记文件、`data/witherstorm_tendril/`、`data/witherstorm_stage_supply/<整模 UUID>/` 与实际世界区块。单独还原某一份会破坏时序。每次转移及重开都检查以下等式。

```text
唯一已收 ID 数 = 在途数 + 私有手持数（含锁定意图）+ 已吞入数 + 已修补数 + 已确认放回数 + 下坠数
```

第二期击落后下坠数计入守恒。新收据逐项比对同一结构的 `.held`，复核激活来源格及真实区块文件皆已变为空气。没有真实收据，提交任意 ID 不会产生吸引块。残骸入环使用独立 UUID，不走触手收据。入流行、材料原状态、来源种类和去重 ID 一并写入带 CRC32C 的有界 NBT。当前格式为 3；读到格式 1 或 2 时迁移并重写，旧档下坠计数必须为 0。完成回读后才确认触手收据。收到相同的已入账收据只补确认，即使材料早已被修补、吞入或放回，也不会再付款。

每满 4096 个已提交 ID，下一笔将旧页封存为不可变的 `.ids` 文件。第一版上限为 4194304 个去重 ID、8192 个在途单位、1024 个持有者，主记录限 4 MiB。到上限或写入失败时保留待付，不自动回收旧 ID。

在途非空时每 100 个有效刻额外保存一次进度，重开最多回退 99 个无归属变化的飞行刻，离线时间和停播不推进。

## 复测

JDK 21，NeoForge 21.1.269，Sable 2.0.7。仅在隔离开发 GameTest 世界操作。`StageSupplyTests` 使用 430 至 439 号场地。`RingLifecycleTests` 使用 590 至 606 号场地，覆盖双源入环、守恒、A+B+C、`N_max`、停用抓取、残骸入仓与修补回滚。`RingPhase2Tests` 使用 610 至 629 号场地。这些夹具不代表全尺寸客户端或原体维验收。

重启对照仍使用同一份 GameTest 存档和新 ID 分两次启动。第二轮只确认材料仍在环中，不再抓取放回。

```sh
set -eu
stage=$(python3 -c 'import uuid; print(uuid.uuid4())')
trial() {
    JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=2 -Dwitherstorm.supply.rig=$stage -Dwitherstorm.supply.phase=$1 -Dwitherstorm.supply.debit=${2:-}" \
        ./gradlew --max-workers=2 -Pflex -PsableLab runGameTestServer
}
trial write > stage-write.log 2>&1
id=$(sed -n 's/.*FLEX_STAGE_SUPPLY_RESTART phase=write id=\([^ ]*\) .*/\1/p' stage-write.log)
test -n "$id"
trial read "$id" > stage-read.log 2>&1
grep 'FLEX_STAGE_SUPPLY_RESTART' stage-write.log stage-read.log
```
