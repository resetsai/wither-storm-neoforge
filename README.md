# 凋零风暴 · 纯方块结构研究

Minecraft Java 1.21.1 · NeoForge 21.1.269 · Sable 2.0.7 · JDK 21

[长期路线图](ROADMAP.md) · [架构与坐标模型](docs/architecture.md) · [决策 002](docs/decisions/0002-unified-volume.md) · [贡献指南](CONTRIBUTING.md) · [Agent 交接](AGENTS.md)

**长期目标**　整座结构由真实方块组成。每座结构在专用维度占用一片连续网格，主世界里的表面、内腔、玩家建筑和机器一起弯曲。弯曲保留原有邻接，自动生长避开设备和预留空间。放下方块不会自动把周围锁直。

**当前进度**　[柔性预览构建](docs/flex.md) 已在同一游戏中连接独立维度的真实机器与 Sable 三段运动。通过休眠与重开存档验证。主世界已经能看到整座弯曲的机房，包含内壁、机器和真实开孔。[查看实机截图](docs/flex.md#实机截图)。[生存挖掘、放拉杆、补墙和单箱提取](docs/flex.md#m21--准星挖掘放置)已实测。[在结构上行走、搭梯爬上屋顶、随弯曲平移和挖穿地板](docs/flex.md#实机复现)已在游戏内验证。[同一存档完成摆动中挖墙、取货、修补和读档](docs/flex.md#m2-综合验收)。请在测试世界操作，避开地形和其他移动结构。

**0.4.0-alpha.1 试验包**　用 `./gradlew -Pflex build` 构建。在新测试存档中可选择 12 格机房或[44 格紫晶长臂](docs/flex-arm.md)。已有[吸附与保护](docs/flex-growth.md)、[局部挖断与重接](docs/flex-connectivity.md)、[末端抓取掉落物](docs/flex-grip.md)。一次只运行一座结构。端部按指令附着白名单材料，未开放自动吞噬地形。

## 现有可运行版本 0.3.0

本版围绕一个可走、可爬、可在运动中操作的双段结构验证技术。实际材料、容器和红石保存在 Sable 的 Plot。世界存档只额外记录两个区域 UUID、锚点和电机目标。没有身体实体，也没有完整首领、自动吞噬地形或剧情任务。

- [设计中的统一网格与全体积形变](docs/architecture.md) · [验证范围与复现](docs/architecture-probes.md)
- [原作百科与出处](docs/story-storm.md)
- [原作特性的工程取舍](docs/feature-plan.md)
- [实现、实测数据与边界](docs/block-rig.md)
- [跨关节实验，包括原版召唤、红石、物品传输与逐块弯曲](docs/joint-pattern.md)（仅开发测试）
- [把活动段掏空，从表面向内部搭机器](docs/hollow-machine.md)（仅开发测试）
- [服务端日志摘录](docs/blockrig-results.txt) · [完整客户端路线与采样](docs/client-motion.txt)

## 安装和试玩

使用 Java 21、Minecraft 1.21.1、NeoForge 21.1.269。把 `witherstorm-0.3.0.jar` 和 [Sable NeoForge 2.0.7](https://modrinth.com/mod/sable/version/vmXpTRHT) 放入测试实例的 mods 目录。不要同时安装 0.2.0。本版没有旧版实体注册，不建议在含旧触手的存档上直接切换。Sable 单独下载，未随本项目打包。Sable 作者提醒某些模组可能不兼容，请使用独立测试世界。

新建允许命令的创造模式世界，站在开阔平地，使用下列指令。第一条在玩家上方 12 格、西侧 7 格建立试验台。飞上去观察，活动臂朝东，梯墙朝西。每个维度仅允许一座。创建前检查活动范围内是否有方块、实体或其他移动结构。避开山体、树木和玩家建筑。

```mcfunction
/blockrig build ~-7 ~12 ~
/blockrig shift 2
/blockrig bend 15
/blockrig pitch 12
/blockrig status
```

| 指令 | 功能 |
| --- | --- |
| `/blockrig build <x> <y> <z>` | 生成双段试验台，根部为西侧梯墙底部。需要已加载的空旷范围。 |
| `/blockrig shift 0..4` | 沿世界 Z 正方向平移到指定偏移，单位格。 |
| `/blockrig bend -18..18` | 水平偏航角，单位度。 |
| `/blockrig pitch -12..12` | 活动臂上抬或下俯，单位度。 |
| `/blockrig feed` | 从试验台的箱子扣一块普通圆石，附着到主体下方安全空位，最多九格。 |
| `/blockrig status` | 读取当前根部和活动臂的实测姿态。 |

指令需要权限等级 2。平移和两种角度都可以设回 0。从东端沿平台走向西墙，转弯时注意随视角修正方向。原版 F3+B 可临时隐藏紫色侧带并显示调试框。可以在两块刚性平台内部进行普通建造。**仅在 0.3.0 试验台中，机器应完整搭在同一段上**。两边没有天然红石邻接，转动可能产生挤压或缝隙。当前试验台没有自动拆除指令，避免连同玩家机器一起清除。

## 开发

```sh
./gradlew build
./gradlew runClient
./gradlew -PsableLab runGameTestServer
python3 tools/check_flex_grid.py
python3 tools/check_flexible_room.py
```

最后两条是独立的几何实验，使用 Python 3.10+ 标准库。复现顺序与适用范围见[验证记录](docs/architecture-probes.md)。

Windows 使用 `.\gradlew.bat`。首次运行需联网下载依赖。构建结果位于 `build/blocks/libs/`。Sable 发行版锁定 SHA-512 并只提取嵌套的 Companion 用于编译。发布前应自行核对 [PolyForm Shield 1.0.0](https://github.com/ryanhcode/sable/blob/main/LICENSE.md) 条款。测试使用 `run/gametest-blocks` 专用世界并在固定地点创建试验场，不要放入私人存档。

## 复现游戏录像

复制 [脚本](docs/blockrig-director.txt) 为 `run/showcase/director.txt`，再运行 `./gradlew -Pshowcase runClient`。该开发模式自动创建独立的单人世界，在当前测试世界以玩家权限执行脚本，包含飞行相机、按键、命令、截图和退出。只使用可信脚本。测试脚本中的单次 `feet` 定位是各试验的起点，行走过程中只注入原版按键。新建世界与使用 `witherstorm.reopen` JVM 属性指定既有 Showcase 测试世界 UUID 的路线分别记录在 [主脚本](docs/blockrig-director.txt)和[重开脚本](docs/reopen-director.txt)。发行包排除脚本处理程序。

## 旧版隔离

0.2.0 的独立体素触手只作历史对照，代码在 `src/legacy`，使用 `./gradlew -PlegacyTendril runClient` 才启用旧版。原有 10 项实验可与通行对照一起通过 `./gradlew -PlegacyTendril -PsableLab runGameTestServer` 运行。[旧版记录](docs/legacy-0.2.md)的轴向添加截面不能用于现有玩家机器。0.3.0 只在选定底面附着，保持既有局部格子的位置。

基于 NeoForge 官方 MDK，模板授权见 TEMPLATE_LICENSE.txt。
