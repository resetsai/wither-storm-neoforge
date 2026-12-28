# 凋零风暴 · 纯方块结构研究

Minecraft Java 1.21.1 · NeoForge 21.1.269 · Sable 2.0.7 · JDK 21

[长期路线图](ROADMAP.md) · [架构与坐标模型](docs/architecture.md) · [决策 002](docs/decisions/0002-unified-volume.md) · [局部战损原则](docs/decisions/0009-local-damage.md) · [贡献指南](CONTRIBUTING.md) · [Agent 交接](AGENTS.md)

**长期目标**　[创造模式只做风暴本体](docs/creative-body.md)。目标包括自主运动、牵引攻击、对地形造成实际破坏、吸入材料和填补战损。整座结构由真实方块组成。每座结构在专用维度占用一片连续网格，主世界里的表面、内腔、玩家建筑和机器一起弯曲。弯曲保留原有邻接，自动生长避开设备和预留空间。放下方块不会自动把周围锁直。

## 柔性构建 0.4.0-alpha.1

[![原稿本体 1∶1 绑定姿态与世界格量尺](docs/media/motion/scale-one.png)](docs/flex-storm-scale.md)

**先试玩**　安装 Java 21、Minecraft 1.21.1、NeoForge 21.1.269。把 `./gradlew -Pflex build` 生成的 `build/flex/libs/witherstorm-0.4.0-alpha.1.jar` 与 [Sable NeoForge 2.0.7](https://modrinth.com/mod/sable/version/vmXpTRHT) 放入同一个测试实例的 mods 目录。多人联机时服务端和客户端匹配同一构建。不要与 0.3.0 同时安装。用新建的允许命令的测试世界，在创造模式选择开阔空域。下列命令逐行执行，每次观察一段时间再发下一条。

### 从整模开始

先用约 94 格高的缩尺看动作。站在原点正南约 65 格、眼睛高度接近 Y=150，向北望。再用末尾倍率 `1` 看高 3,000 格的原稿。两次设置原点时都要站在已加载区域内。

```mcfunction
/flex storm show ~ 165 ~ 32
/flex storm demo
/flex storm show ~ 1650 ~ 1
/flex storm bind
/flex storm measure
/stormruler
/flex storm idle
/flex storm stop
```

[整模排练与授权](docs/flex-stage.md) · [实机量尺](docs/flex-storm-scale.md) · [十三臂根部运动](docs/flex-root-motion.md) · [身躯动作](docs/flex-storm-body.md) · [牵引光线](docs/flex-storm-light.md) · [区块加载与帧时](docs/flex-render-cost.md)

[原稿维度](docs/flex-original-world.md)按需生成 4,293,537,655 个原稿实格所在的区块。主世界按当前动作帧投影表面，不常驻载入全部方块。可以单独授权[触手接触](docs/flex-storm-contact.md)或眼部牵引拆取天然材料，[接住和放回](docs/flex-stage-hand.md)已有独立试验。[地面和屋顶投影](docs/flex-storm-shadow.md)已在实验光影包和 MakeUp 9.6b 上实测，原格打通能透光。[运动轮廓、材质受光和更多包的兼容](docs/decisions/0010-pack-lighting.md)仍在验证。未装或关闭光影包不改原版地形受光。始终不改天空、雾、天气或用户配置。Sodium 与 Iris 为可选组合。

**交互边界**　在 1∶1 的[下颌局部试验](docs/flex-storm-scars.md)中，原稿维爆破后，重开并重新加载原稿区块仍能看到缺口。玩家能在主世界走进静止投影的缺口，补回海晶灯又能挡路。此处复原用授权命令。[近身查询](docs/flex-storm-spatial.md)和[可编辑窗口](docs/flex-storm-edits.md)范围有限，活动颌丢帧仍有脱落。全身稳定承载、任意挖掘、自动修补和跨体积机器尚未验收。主世界投影和原稿实格受爆炸影响不同，见 [TNT 实测](docs/flex-explosion-test.md)和[投射物对照](docs/flex-explosion-projectiles.md)。

### 旧工程臂与机房回归

[![44 格长臂在空中回弯，原版岩石与局部晶核](docs/media/palette/basecurl.jpg)](docs/flex-palette.md)

```mcfunction
/flex arm ~-8 ~12 ~
/flex status
/flex reach demo
/flex wave 16
/flex bend 70
/flex extend 12
/flex extend 0
/flex twist 30
/flex travel 8 2 -3
/flex halt
```

先等状态显示运行，再用 [出击演示](docs/flex-reach.md) 观察蓄势、追踪、夹持与收回。演示会在叉槽上方投下一个绿宝石块掉落物，等约 30 秒或用 `/flex halt` 结束后再试手动控制。

一次存档只能建一座。用 `/flex build ~-7 ~12 ~` 可以改选 12 格机房。[长臂以原版石材为主](docs/flex-palette.md)，有 989 个真实方块，44 格步道连接带梯道的机房和夹持槽。[Sable 在 3、5、9 个控制点之间切换](docs/flex-drive.md)。[绕臂轴扭转](docs/flex-twist.md)、弯曲、伸展与[整座平移](docs/flex-travel.md)保留机房内的线路、邻接和库存。主世界视野中的形变网格与选取、碰撞都用同一姿态，配置和限制见[柔性开发指南](docs/flex.md)。

| [行波和转弯](docs/flex-drive.md) | [夹持同一叠物品](docs/flex-grip.md) | [生存挖穿和补墙](docs/flex-mining.md) |
| --- | --- | --- |
| ![长臂转弯](docs/media/wave/wave112.jpg) | ![五颗绿宝石抬离原位置](docs/media/wave/crystalraise.jpg) | ![木镐挖通外墙](docs/media/mine/chiphole.jpg) |

- [正反 36° 扭转步行](docs/flex-twist-walk.md) · [寻找露天出口](docs/flex-escape.md) · [手持信物引导](docs/flex-follow.md) · [拆除与修复核心](docs/flex-core.md)
- [单人和双人性能](docs/flex-performance.md) · [侧面附着和存储检查](docs/flex-growth-save.md) · [两人看同一箱盖开合](docs/flex-lid.md) · [放车和回收](docs/flex-cart.md)
- [行走、搭梯、进入机房、取货和重开](docs/flex.md#m2-综合验收) · [双人同箱](docs/flex-pair-results.txt) · [双箱、门和活塞](docs/flex-glow.md)
- [吸附与保护](docs/flex-growth.md) · [局部挖断与重接](docs/flex-connectivity.md) · [原创建材](docs/flex-materials.md) · [机器适配范围](docs/flex-compatibility.md)
- [独立专用服测试](docs/flex-server.md) · [构建与观测](docs/flex-performance.md) · [存档与回退](docs/flex-backup.md)

[3,000 格高工程柱](docs/flex-column.md)与[4,064 格高度验证](docs/flex-height-probe.md)只在开发环境启用。前者验证空心柱的存储、按窗口传输和局部几何，不代表完整大型模型能全量模拟。

实验版只验证已列出的交互。吸附需主动指定来源。没有全自动地形吞噬、完整首领、跨任意模组的菜单兼容或通用实体支撑。移动时遇到障碍物可能暂停。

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
