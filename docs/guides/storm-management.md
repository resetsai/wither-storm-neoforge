# 设置一座风暴的管理玩家与攻击名单

适用 Minecraft 1.21.1 的柔性开发版（`-Pflex`）。当前主世界同时只有一座活动整模。管理员可以把**配置权**交给普通玩家。受托人就是这座风暴的配对玩家。受托人和其宠物不参加该风暴的主动索敌，受托人也不会因此获得 OP、生成、开火、挖地、停机或强载权限。

**配对保护。** 按[决策 011](../decisions/0011-storm-protection.md)，风暴不能锁定或伤害自己和当前受托人，误入攻击范围同样受保护。转交后按新受托人判断。撤销后原受托人仍按当前游戏模式与名单判断。其他生物、环境、玩家引发的爆炸和正常施工不受这项保护干预。各项测试记录见下文与 [#6](https://github.com/resetsai/wither-storm-neoforge/issues/6)，完整目标见[索敌设计](storm-targeting.md)。

## 最短操作

主世界的创造模式管理员站在原点所在的已加载区块附近。要按 1∶1 放置并委托给在线的 Alex，可以执行

```mcfunction
/flex storm spawn 80 810 160 Alex
```

Alex 本人可以在主世界输入以下指令。示例先恢复默认，再仅放行僵尸，最后把观察半径调到 32 格。

```mcfunction
/stormconfig reset
/stormconfig mode none
/stormconfig type allow minecraft:zombie
/stormconfig range 32
/stormconfig status
```

要恢复只选怪物的初始状态，执行 `/stormconfig reset`。要完全清空主动目标，先 `reset`，再 `mode none`。单改模式会保留已登记的例外。改名单不会自动启动任何攻击。

## 指令和来源

| 指令 | 谁能调用 | 结果 |
| --- | --- | --- |
| `/flex storm spawn <x y z> <玩家> [divisor]` | 主世界创造管理员，权限等级至少 2 | 在当前没有活动风暴时生成，指定一名在线玩家或唯一玩家选择器。分母 1 至 128，默认 1。原点 Y 在 −2032 至 2031 内，需要在世界边界和已加载区块内 |
| `/flex storm show <x y z> [divisor]` | 同上 | 保留旧入口。首次未指定受托人，调整活动风暴的位置或比例沿用现有委托 |
| `/stormconfig manager <玩家>` | 管理员 | 立即转交该风暴的配置权，保留名单 |
| `/stormconfig revoke` | 管理员 | 立即撤回委托，保留名单。仅管理员还能修改 |
| `/stormconfig status` | 管理员或该风暴的受托人 | 查询风暴及受托人 UUID、基准模式、半径、两份名单。加号允许、减号排除 |
| `/stormconfig mode <monsters\|all\|none>` | 同上 | 分别以怪物、所有活体、空集为基准 |
| `/stormconfig type <allow\|deny\|remove> <实体类型>` | 同上 | 登记或移除类型例外，标识如 `minecraft:wolf`。新增必须在服务器注册表中 |
| `/stormconfig player <allow\|deny\|remove> <玩家>` | 同上 | 登记或移除玩家例外 |
| `/stormconfig range <格数>` | 同上 | 观察半径为 8 至 96 的整数，初始 96。作用于索敌观察区域，不能改变弹体射程或破坏范围 |
| `/stormconfig reset` | 同上 | 恢复 `monsters`、96 格、空名单，保留受托人 |

`/stormconfig` 限主世界。管理员操作要求权限等级至少 2，玩家来源还须本人满足权限。服务器控制台可管理已有风暴。`manager` 和 `player` 的对象填写在线玩家名或完整 UUID，离线转交前请核对 UUID。每份名单上限 32 项。同一条记录再次设置时更新原值。

## 每次选目标时怎样判断

1. 只在当前活动的 LIVE 模式中，从同一世界仍存活且未被移除的 `LivingEntity` 里选择。跳过创造玩家、旁观者、受托人本人和主人 UUID 为该受托人的 `OwnableEntity`。直接读取主人 UUID，无需主人在线。适用于狼、马和实现这个原版接口的模组宠物。
2. 类型或玩家有任意显式拒绝，排除。没有拒绝并且任一名单显式放行，允许。名单不能绕过第 1 步。
3. 剩余目标按基准模式判断。默认怪物使用注册的 `MobCategory.MONSTER`，不根据名字或一时是否有仇恨目标猜测。上游还要确认射界、实际距离、区块、权限及该动作条件。

服务端以风暴 UUID 和玩家 UUID 保存关系，姓名改变不影响委托。旧档没有 `Targeting` 时按无受托人、怪物、96 格读取。配置格式错误或与风暴标识不符时，保守停用名单并撤销受托人。世界正常保存再重开会恢复关系和设置，不恢复攻击命令。`/flex storm stop` 会清空委托与配置，保留材料账。管理员使用 `show` 再次放置时需要重新授予管理权。

## 一次主动索敌排练

主世界创造管理员可以在 1∶1 的 LIVE 模式执行 `/flex storm hunt <头号 0..2> <中心 x y z>`。头号按西、中、东排列。例如 `/flex storm hunt 1 122 270 1340` 让中头在给定观察中心附近选一次目标。中心点和候选瞄准位置都要在操作者附近 96 格内、区块已激活且满足权限与瞄准条件。不会根据玩家输入强制加载区块。

服务端先以配置半径的外接盒查询，超过 64 个活体时要求缩小范围，再按球形半径、名单与当前身份筛选，按接近程度、位移和威胁排序，最多尝试 8 个。瞄准本次观察到的位置。出膛前逐刻复查目标身份、名单和半径。已有目标被改为拒绝、转成管理者的宠物、离开观察区或失效，取消此次发射。已离口的飞行物不能拐向新位置。该排练不授权伤害、爆破或世界改动，受托人不能因获得配置权就发起排练。

## 已复核的服务端行为

`StormPolicyTests` 通过 NeoForge GameTest 直接执行已注册的 Brigadier 命令。开发服案例用一个创造管理员和两名非 OP 的 `ServerPlayer` 测试对象，使用原生游戏模式和命令权限，连接仅吞掉出站测试包。没有用三台客户端同时登录。

- 管理员用 `spawn ... @s 2` 指定受托人，重复生成和倍率 0 被拒。转给非 OP 后，该玩家可查询、设名单和半径。陌生玩家、原受托人以及普通玩家调用转交、撤销、`/flex build`、`stop`、`fire` 均被拒。未注册类型、不完整 UUID、范围 7 和 97 被拒。
- 不将主人加入在线玩家表，使用两只不同主人的狼和一匹马。即使基准为全部活体，显式放行管理玩家和狼也无法选中管理者或其宠物。转交配置权或转交宠物后立即复查。创造及旁观被排除，冒险模式可按名单放行。
- 在实际可 tick 的区块内加入另一只狼，直接查询 `StormHunt.eligible`。12 格外能被选中的狼，在半径改为 8、类型改为拒绝或归属受托人后分别被立即排除。
- 用相同 UUID 新建连接，保存整座风暴的 NBT，反序列化后重新走命令和目标判定。检查旧档、停机重生和改用另一风暴 UUID 的边界。全部通过。这里的 NBT 重读只验证数据往返。

按仓库 JDK 21 和本地依赖说明运行 `./gradlew -Pflex -PsableLab runGameTestServer`，日志中的 `STORM_CONFIG commands, delegation, two pets, horse, NBT, reset and restart OK` 对应完整命令案例。

### 真实存档冷重开

另在独立集成服分两次启动验证，客户端使用 NeoForge 21.1.269、Sable 2.0.7、Sodium 0.8.15、Iris 1.8.14-beta.1 和 MakeUp Ultra Fast 9.6b，使用 STANDARD 面档。操作顺序如下。

1. 运行 `/flex storm spawn 80 810 160 @s 1`，依次配置 `range 19`、`mode all`、`type deny minecraft:cow` 和 `player allow 12341234-5678-90ab-cdef-112233445566`。
2. 在隔离靶场执行 `/flex storm rehearse 1 122 270 1340`。以逐刻原帧观察中头方弹出膛与火尾。第 72 刻发射，飞行 12 刻后弹心 Z=1332，首触 Z=1340，石靶仍在。撤销靶场临时区块票，直接退出游戏，未输入 `stop`。
3. 用新 JVM 重开同一世界，先查 `/stormconfig status`。风暴 UUID、受托人 UUID、19 格、`all`、牛的拒绝项与玩家允许项逐项一致。`/flex storm status` 为 LIVE、IDLE、无拆取授权，未重发弹体。`/forceload query` 返回主世界无强载。
4. 执行 `reset` 后保持受托人，恢复 `monsters`、96 格、两份空表。执行 `/flex storm stop` 后再次查询配置被拒。

另一轮在真实活动生物上复查了中途变更名单、半径、离线管理者和宠物归属。参见[发射与临发撤销记录](../archive/reports/flex-discharge.md)。
