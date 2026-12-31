# 原稿世界与逐格核验

`-Pflex` 注册 `witherstorm:body_v1`。输入为 [65c11af 交付卷](../../../models/storm-v1/README.md)，[读取与完整性](flex-storm-volume.md) 和 [动作坐标](flex-head-geometry.md) 共用原点，坐标没有缩放或展平。Y 区间为 −2032 至 2031。只有请求的新区块才由生成器落地。生成完成的区段交给 Minecraft 保存，空气同样是有效编辑。当前每个存档包含这一座原稿。

## 用创造模式复查

请在专用测试存档、飞行状态下记录原维度和返回坐标。以下命令使用有权限的玩家。直接进入原稿维度看到的是真实方块，未包含主世界动作插值。

```mcfunction
/execute in witherstorm:body_v1 run tp @s 26.5 -414.12 1038.5 180 0
/execute if block 26 -413 1010 minecraft:pink_stained_glass run say SVOL_EYE_FRONT_OK
/execute if block 26 -413 1008 minecraft:pearlescent_froglight[axis=z] run say SVOL_EYE_BACK_OK
/tp @s 22 395.38 30 143.746 16.48
```

[眼面玻璃](../../media/original/realiris.jpg) · [中头后牙](../../media/original/molar4.jpg) · [原稿核心](../../media/original/realcore3d.jpg) · [重开后的缺口和红石灯](../../media/original/rawafter.jpg) · [重开再次右键](../../media/original/rawafterhold.jpg)

在隔离世界内于 (2,378,29) 设置普通箱子，在编号 7 的槽中放入 17 颗钻石。在 (5,378,29) 设置红石灯，上方安装拉杆。通过原版右键输入开箱，拨动拉杆后服务器确认灯亮，再用左键挖掉 (4,377,31) 平台方块。退出并从新进程备份后重开同一世界，逐一确认空气位置、灯的状态、物品 ID、槽号与数量。此验证没有将预览中的碰撞或输入纳入结论。

## 内存和区块

[StormColumnProbe](../../../tools/benchmarks/StormColumnProbe.java) 遍历原稿及一圈边界的 51,051 列，逐列检查 26 个调色板槽的总数，交叉核对高度与原坐标点查。20,596 列含有材料，合计 4,293,537,655 格。11,846,706 个空区段跳过，337,693 段只需单一状态，782,555 段混合。JDK 21 在 `-Xmx96m` 下完成一次遍历用时 17.597 秒，检查 346,019 个材料位置和 13,069,056 个高度。此数字只包含列数据算法。实际服务端分配、光照、存档与网络各有开销。未请求的列不参加模拟。

```sh
D=src/flex/java/io/github/resetsai/witherstorm/flex
mkdir -p build/column-probe
javac --release 21 -cp "$GSON" -d build/column-probe "$D"/volume/*.java tools/benchmarks/StormColumnProbe.java
java -Xmx96m -cp "build/column-probe:$GSON" io.github.resetsai.witherstorm.flex.volume.StormColumnProbe
```

其中 `GSON` 指向开发依赖中的 Gson 2.10.1。严禁将已有区段回刷为模板。原稿改版时先比较摘要、坐标、接面及生成器版本，再为既有世界设计迁移。
