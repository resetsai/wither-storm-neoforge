# 整模实材环流与保管

`-Pflex` 的 `StageSupply` 每个整模 ID 一份，保管由 `TendrilCut` 完成扣款的天然方块。进入环流的是一件真实材料的服务端记录。网络只传运动参数，客户端画的方块不能落地、掉落或再次计入库存。接口不接收掉落物、装备、机器、任意坐标或玩家提交的方块数据。

## 调用顺序

1. 首次允许拆地前，先让整模的持久 ID 落盘。重开、播放、暂停、改比例均使用同一 ID。用该 ID 建立一个 `TendrilCut` 和一个 `StageSupply`，主世界可保存的服务端线程执行 `load(world)`。停播时仍可查询原手持，不从磁盘恢复破坏权限。
2. 有效姿态就绪后 `recover(world,center,radius)` 尝试补交上次未确认的收据。有待付材料但来源区块尚未激活时返回 false，不强制加载。仅在来源重新可核或新一轮授权前重试，避免逐帧读磁盘。歧义或存盘失败会抛出异常，应暂停拆取和交付，保留文件核对。
3. 每个有效姿态调用一次 `tick(world,center,radius)`。用 `receive(world,receipt,center,radius)` 接收这一帧真实拆取产生的收据。它会自行确认，调用者不得另行 `ack`。返回 false 也不能销毁待付收据。已确认的旧回调没有待付记录时也返回 false。
4. 将相同的中心、半径、`time()`、`units()` 传给 `FlowBroadcast.publish`。暂停、换场和离开时重置广播，不能把库存当作演出状态清空。半径由 `FlowPath.valid` 校验，当前支持 12 至 4096。中心可高于原版建筑上限，首次入流距离上限为 8192。飞到环带的时间取自 `FlowPath.ingress`，随后再环流 400 个有效刻才按原状态归入 `StormReserve`。在途和库存都不持有区块票据。
5. 玩家请求拦截时，入口先复核同场在线玩家、回放状态、序号、时效以及其他装置的手持互斥。用 `pick(player)` 获得最近可见材料，再用 `intercept(player,id,visible)` 提交。服务器复核创造模式玩家空手、射程、已加载路径、原版遮挡、刚体、当前最近的唯一 ID 和目标权限。调用者的 `visible` 还要排除更近的整模表面。回调之后重新核对命中，成功时材料从在途移入该玩家的 `CarryRack`，不改玩家背包。
6. `carrying(playerUUID)` 读取私有持有记录。`place(player,id,exact,clear)` 由服务器提供原版最近面，并由 `clear` 复核射线及目标格不与整模投影冲突。沿用 `CargoPlacement` 的权限、实体、世界、原版事件和目标区块回读检查。放置意图在进入任意放置回调前落盘。确定回滚才退回手持，成功后持久扣除。放置中被换块、重启或无法确定结果会保留带 `intent` 的锁定记录，不能再尝试落一次。

## 所有权与存档

同一整档中须一起保留整模登记文件、`data/witherstorm_tendril/`、`data/witherstorm_stage_supply/<整模 UUID>/` 与实际世界区块。单独还原某一份会破坏时序。每次转移及重开都检查以下等式。

```text
唯一已收 ID 数 = 在途数 + 私有手持数（含锁定意图）+ 已吞入数 + 已确认放回数
```

新收据逐项比对同一结构的 `.held`，复核激活来源格及真实区块文件皆已变为空气。没有真实收据，提交任意 ID 不会产生材料。入流行、材料原状态和去重 ID 一并写入带 CRC32C 的有界 NBT，刷入同目录临时文件，检查回读并原子替换 `current.nbt`。POSIX 文件系统另同步目录。完成回读后才确认触手收据。收到相同的已入账收据只补确认，即使材料早已被拿走、吞入或放回，也不会再付款。已确认的来源可正常重建。旧控制器写入前核对上一份文件内容，拒绝覆盖更新的持有记录。

每满 4096 个已提交 ID，下一笔将旧页封存为不可变的 `.ids` 文件。常规提交只重写页号目录、尾页、在途和手持及合并计数。重开时读取全部 ID 索引，内存与历史收据量线性相关。第一版上限为 4194304 个去重 ID、8192 个在途单位、1024 个持有者，主记录限 4 MiB。到上限或写入失败时保留待付，不自动回收旧 ID。长距离环流不按地图尺寸扫描。仍须评估大量并发在途材料下每次转移重写主记录的耗时。

在途非空时每 100 个有效刻额外保存一次进度，重开最多回退 99 个无归属变化的飞行刻，离线时间和停播不推进。此机制针对相同完整世界内的进程重启和回调重放。校验码用于发现意外损坏，不能防恶意改档、任意拆散备份、主机掉电导致的跨文件回滚或其他插件绕开保管器直接发物。

## 复测

JDK 21，NeoForge 21.1.269，Sable 2.0.7。仅在隔离开发 GameTest 世界操作。常规运行不设置参数，在同一 JVM 重开保管器。下例使用同一份 GameTest 存档和新 ID 分两次启动，第二次须匹配第一次打印的真实扣款 ID。第一轮特意用相同内容重建一次已提交的发件记录，模拟付款完成、确认中断。该故障注入不执行第二次拆取，也没有硬杀进程。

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

`StageSupplyTests` 仅使用 430 至 439 号独立测试场地。近距离环带按真实游戏刻跑满，远距离环带在真实服务器上核对起飞广播及到达刻的同一解析轨迹。大半径案例不代表已经等待上万刻或验证过客户端屏幕效果。

## 实测摘录

在独立副本中只登记 `StageSupplyTests`、`CarryTests` 和 `TendrilCutTests`，共 17 个用例，使用同一份 GameTest 存档启动两次。完整仓库可用上述命令运行全部测试。两次测试的环带噪声取决于各自随机的收据 ID，验收以真实入轨刻加 400、格数守恒和同笔 ID 为准。

```text
FLEX_STAGE_SUPPLY_RESTART phase=write id=88923652-ea2c-4d97-894f-8608e1cc2e84 credits=1 ack=false placed=0 loot=0
All 17 required tests passed :)
BUILD SUCCESSFUL in 43s
FLEX_STAGE_SUPPLY staleWriter=blocked corrupt=blocked ack=false
FLEX_STAGE_SUPPLY syntheticIds=4097 sealed=1 replay=blocked
FLEX_STAGE_SUPPLY_RESTART phase=read id=88923652-ea2c-4d97-894f-8608e1cc2e84 credits=1 ack=true placed=1 loot=0
FLEX_STAGE_SUPPLY radius=3000 dy=2200 ingress=8753 orbitRadius=3001.661754583799 unit=1 coldAfter=false baseline=1 hide=1
FLEX_STAGE_SUPPLY replacedDuringPlace=true intent=locked retry=false loot=0
FLEX_STAGE_SUPPLY hand=1 sword=blocked glass=blocked reach=blocked veto=rollback confirmed=1 replay=0 loot=0
FLEX_STAGE_SUPPLY nearest=clay back=granite hands=1 flying=1 credits=2
FLEX_STAGE_SUPPLY coldDebit=paused credits=0 loadedAfter=false
CARRY_TEST realChest=true flightTick=8 original=WEST slot14=31 axeDamage=123 far=blocked covered=blocked occupiedHand=blocked twoClaims=1 coldRead=ok landed=1 disk=ok replay=0
FLEX_STAGE_SUPPLY ingress=83 orbit=400 tick=483 stored=1 granite=1 replay=0 loot=0
All 17 required tests passed :)
BUILD SUCCESSFUL in 36s
```

另用包含 `TendrilCut.aperture` 的版本运行这三组测试，新增 439 号场地。三个头部来源各尝试一次在事件后失去视线的拆取，再各进行一次始终可见的拆取。重开后只能收到三件。此处用可控的布尔回调测试二次授权，不负责头部姿态与光束光路。

```text
FLEX_STAGE_SUPPLY aperture=10,12,14 veto=3 accepted=3 credits=3 loot=0
All 18 required tests passed :)
BUILD SUCCESSFUL in 39s
```
