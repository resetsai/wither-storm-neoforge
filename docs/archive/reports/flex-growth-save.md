# M3.2 / M5.2 吸附操作的单区块写入

一次转移只有两次方块写入。扣料后主世界来源变为空气，安装后工作区目标变为对应材料。退还只写原主世界来源。每次只需确认发生变化的现有区块。

Minecraft 1.21.1 的 `ServerChunkCache.save(true)` 进入 `ChunkMap.saveAllChunks(true)`，逐个等待可保存区块，序列化所有可见脏区块，处理卸载，最后调用 `flushWorker()`。当玩家附近有大量新生成地形时，一次单格转移也会承担整维度的待保存工作。

## 写入条件和顺序

1. [GrowthLedger](../../../src/flex/java/io/github/resetsai/witherstorm/flex/GrowthLedger.java) 在更新内存阶段和历史附着集合之前先确认实际发生的方块修改。HELD 要求原地址为空气，DONE 要求工作区目标是原材料，REFUNDED 要求原地址已恢复原材料。确认失败时保留之前的阶段。
2. [GrowthChunk](../../../src/flex/java/io/github/resetsai/witherstorm/flex/GrowthChunk.java) 在服务端主线程通过 `getChunkNow` 取得原有完整区块，核对所属维度、区块活动状态、方块状态和方块实体。未加载区域不会因检查而生成。使用原生兴趣点刷新、`ChunkSerializer.write` 和 NeoForge 的 `ChunkDataEvent.Save`。不清除区块的原版待保存标志，正常存档仍可再次保存。
3. 对保存事件后的 NBT 做深拷贝。按原版区块状态调色板解码对应截面，检查坐标、完整区块类型、目标格材料以及对应格不能含有方块实体。避免把快速判定建立在某个固定字节下标或单一调色板结构上。
4. 将这份 NBT 交给原生 `ChunkMap.write`。等它的 future 完成后执行 `flushWorker()`，再用同一存储的 `read` 读回并比较完整 NBT，最后复核活动区块身份和实际方块。只让原生存储线程处理序列化结果，不把世界、实体或区块对象交给异步业务逻辑。
5. 原有登记表的保存、等待 NeoForge I/O 和从磁盘读回核对保持不变。跨维度存档仍然没有共同的原子提交。歧义处理遵循[原有恢复策略](flex-growth.md)。

## 隔离测试

[两轮关键日志](../logs/flex-growth-save-results.txt)分别来自独立测试服，第二轮增加了默认登记表故障注入。用 `./gradlew -Pflex -PsableLab runGameTestServer` 复验日常测试中的 `FLEX_GROWTH_IO`。

使用 NeoForge 21.1.269、Sable 2.0.7、JDK 21，限两个逻辑 CPU。测试服以末地夹具模拟工作区。以单区块保存事件计数作为主要对照，耗时是一次环境样本。额外保留 20 个区块的待保存标志，每轮主动重新标记。先测单区块，再测原版全量路径，交替三次。首次全量路径还有当时测试服额外的脏区块。

| 轮次 | 单区块方式保存数 | 单区块方式耗时 | 原路径保存数 | 原路径耗时 |
| --- | ---: | ---: | ---: | ---: |
| 1 | 1 | 12.262 ms | 783 | 1479.242 ms |
| 2 | 1 | 7.255 ms | 20 | 24.388 ms |
| 3 | 1 | 9.616 ms | 20 | 33.328 ms |

另一次隔离运行通过默认 SavedData 实际保存登记表，单次完整转移为 139.498 ms，其中主世界和工作区的区块确认分别为 29.765、11.749 ms。通过临时监听器在内存中的待写入 NBT 移除截面，验证失败后不会提前确认交付。目标异常时保留 INSTALLING，撤除故障后核对已存在材料并完成。来源异常时保留 PREPARED，拒绝无依据的重复扣料或发料。

```text
FLEX_GROWTH_IO saves=1 retainedDirty=true main=true hook=roundTrip readback=granite/air/andesite rejected=state,pos,section,unloaded firstUs=5306
FLEX_GROWTH_DISK firstTransferUs=139498 source=air target=granite ledger=disk badDelivery=INSTALLING resumed=done badDebit=PREPARED replay=0
```

[GrowthChunkTests](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/GrowthChunkTests.java) 中的单区块检查覆盖保存事件、保留待保存标志、回读内容及异常输入。原路径比较和默认登记表故障注入只用于一次性隔离测试环境。生产日志的 `FLEX_GROWTH_CHUNK` 包含区块坐标以及序列化和存储回读的微秒耗时。

`flushWorker()` 仍会等待同一维度已经在队列内的写入并刷新区域文件。同步登记表、磁盘负载或其他模组的保存事件依旧可能使单次命令超过 50 ms。上述数据不能用作真实集成服的耗时承诺。这里未模拟断电或存储硬件失败。

## 集成服务器上的定向写入

在 989 格长臂上执行[生存运输脚本](../logs/flex-cart-play.txt)开头的附着操作。[时间与回读记录](../logs/flex-coat-live-results.txt)来自 `-Pflex -Pshowcase`，真实的主世界和 `witherstorm:workshop`。附着前使用 `/flex coat-preview`，提示目标仍为局部 (19,1,0)。消耗主世界 (101,120,156) 的花岗岩，状态从 PREPARED 依次变为 HELD、INSTALLING、DONE，材料数变为 990。

| 区块 | 序列化 | 写入及读回 | NBT 复核 |
| --- | ---: | ---: | --- |
| 主世界 [6,9] | 1.145 ms | 10.762 ms | 通过 |
| 工坊 [1,0] | 2.284 ms | 5.421 ms | 通过 |

区块操作共 19.612 ms，不含台账写入与其他逻辑。四个阶段均在 16:18:31 内完成，未复现上次全量保存约 11 秒的停顿。此处日志时间仅精确到秒，不能由此认定整个操作在一刻内完成。
