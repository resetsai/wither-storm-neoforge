# M5.1 · 玩家搭建普通熔炉

仅开放 `minecraft:furnace`。准备普通熔炉和三个漏斗。把熔炉放在地面上，潜行对准熔炉顶面放第一个漏斗。潜行对准上方漏斗的侧面放第二个漏斗，让出口朝向第一个。最后从熔炉另一侧接入燃料漏斗。打开第二个漏斗放粗金，侧面燃料漏斗放煤炭。熔炉会自行点燃，右键熔炉可查看原版界面并取出金锭。

## 单一库存和菜单权限

[生存编辑](../../../src/flex/java/io/github/resetsai/witherstorm/flex/BlockEdits.java)允许普通熔炉按局部视向放置，携带自定义组件的物品仍然拒绝。潜行施工复用[现有交互分发](../../../src/flex/java/io/github/resetsai/witherstorm/flex/Interactions.java)。漏斗输出方向和熔炉上方、侧面插入规则由原版处理。高炉、烟熏炉和模组熔炉不在本次支持范围。

[菜单绑定](../../../src/flex/java/io/github/resetsai/witherstorm/flex/FlexMenus.java)把原版 `FurnaceMenu` 的三个槽直接绑定到逻辑区的同一个 `FurnaceBlockEntity`。[FurnaceData](../../../src/flex/java/io/github/resetsai/witherstorm/flex/mixin/FurnaceData.java) 仅暴露原版 `dataAccess` 的引用，供菜单同步燃料剩余时间、燃料时长、烧制进度和总时长。没有镜像库存、替代配方或自设烧制时钟。

右键打开前验证实际命中、射程、遮挡、使用和打开权限。后续只对本次菜单实例复核玩家连接、激活租约、继续使用权限、锁、方块实体身份、朝向、射程和遮挡。持续访问的距离上限为玩家方块交互距离加一格，最多八格。点燃或熄灭不更换方块实体。未修改原方块实体及其他菜单的距离判定。

## 经验和拆除

- 成品槽仍使用原版 `FurnaceResultSlot`。玩家取走成品时，原版在该玩家所在的维度发放经验并结算累计配方。第二人操作空槽，或稍后再拆空炉，不应重复发放。
- 直接挖掉尚有成品的熔炉时，原版在逻辑区生成炉内物品和待结算经验。[现有采集逻辑](../../../src/flex/java/io/github/resetsai/witherstorm/flex/BlockEdits.java)将本次新产生的掉落物和经验球移到投影命中点附近。没有按配方额外补物品或经验。

## 可重复验证

[FurnaceTests](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/FurnaceTests.java) 使用专用 GameTestServer 的测试末地夹具 90–93。模拟生存玩家从主世界按投影命中发送放置、开菜单和持续采掘意图。NeoForge 同步熔炉进度字段需要查询连接属性，所以测试在模拟连接上附加 Netty 内存通道。快捷转移经过服务端原版槽位包处理函数。

- 模拟玩家逐个放下一个熔炉和三个漏斗。粗金从局部 (3, 2, 3) 的漏斗送入 (4, 2, 3)，再从上方进入 (4, 1, 3) 的熔炉。X=3→4 同时跨运动分段和真实逻辑区块。两块煤炭由 (5, 1, 3) 的漏斗从侧面装入。测试只给玩家物品，没有直接设置机器库存或烧制进度。
- 在未点燃时打开菜单，核对原版工作区距离校验仍拒绝主世界玩家。点燃后两位玩家同时读到实际炉内槽与进度。第 85 个有效采样刻将登记表写入内存 NBT、释放租约后恢复。旧菜单不得恢复有效。新菜单继续读取原格进度。没有重启服务器。
- 反例覆盖锁、打开权限、持续访问权限、不同玩家、同 UUID 的新连接、超距、地形遮挡和拆除后操作旧菜单。对失效菜单发送取物意图，核对成品和经验不变。
- 每种运动状态各测两条路径。一条让两位玩家连续快捷转移同一个成品槽，再拆炉。另一条保留成品直接拆炉。每轮都要求只消耗一份粗金和一块煤炭，三个供料漏斗已空，拆除后主世界有一座熔炉和一块剩煤，金锭总量为一，主世界仅有一点经验，工作区没有对应掉落或经验残留。

初始对照在第 2 刻报告 `Placement failed at BlockPos{x=4, y=0, z=3} face=up`。加入适配后，在[采掘反馈试验](flex-mining.md)独立副本中使用 Minecraft 1.21.1、NeoForge 21.1.269、Sable 2.0.7 和 JDK 21，执行 `./gradlew --offline -Pflex -PsableLab runGameTestServer -x downloadAssets --max-workers=2`。

```text
FURNACE moving=false source=3->4 samples=196 ready=242 yawRange=0.0 users=2 reload=ok stale=denied output=break worldXP=1 gridXP=0 coal=1 furnace=1
FURNACE moving=true source=3->4 samples=196 ready=242 yawRange=35.9985223541037 users=2 reload=ok stale=denied output=break worldXP=1 gridXP=0 coal=1 furnace=1
FURNACE moving=true source=3->4 samples=196 ready=242 yawRange=35.998543688926844 users=2 reload=ok stale=denied output=slot worldXP=1 gridXP=0 coal=1 furnace=1
FURNACE moving=false source=3->4 samples=196 ready=242 yawRange=0.0 users=2 reload=ok stale=denied output=slot worldXP=1 gridXP=0 coal=1 furnace=1
All 17 required tests passed :)
```

两组运动轮的末段偏航最大值与最小值相差约 36°。日志中的 `ready=242` 包括开局搭建、装料和漏斗转运，`samples=196` 是同时观察两个菜单的烧制中样本数。两者都不代表修改了原版配方时长。

本次没有连接真实游戏客户端，未验证界面绘制、配方书操作、断电重启、经验球被玩家吸收、第三方事件拒绝跨维掉落迁移、工作区已存在可合并经验球或其他模组改变配方的情形。
## 集成服上的生存玩家

[复现脚本](../logs/flex-oven.txt) · [现场摘录](../logs/flex-oven-results.txt) · [烧制中](../../media/furnace/ovenwarm.jpg) · [成品槽](../../media/furnace/ovendone.jpg) · [转入背包](../../media/furnace/ovenempty.jpg) · [退出界面](../../media/furnace/ovenburn.jpg)

开发客户端在长臂走道的局部 `(4,1,2)` 放置背包中唯一一个普通熔炉，右键打开。测试命令向工坊真实熔炉的输入槽放一份粗金，燃料槽放一块煤。长臂以 8° 幅度摆动，烧制中实测 −4.09°，出炉时 7.10°。用原版快捷转移操作成品槽。检查得到背包中一枚金锭，工坊熔炉的 `Items` 为空，玩家有一点经验。旧的 `FLEX_AUDIT menu` 只判断 `ChestMenu`，对熔炉始终显示 false。之后增加了独立的 `FLEX_OVEN` 探针。

这次取证沿用行波步行测试的同一进程，脚本只保留独立复验熔炉所需的前置步骤。漏斗进料由上面的 GameTest 单独覆盖。
