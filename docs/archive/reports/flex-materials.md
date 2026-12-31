# M4.2 · 长臂外壳材料

在启用 `-Pflex` 的新测试世界中建造[长臂](flex-armature.md)，可以用石镐采下三种外壳材料，再把它们放回机房或臂上。木镐能拆掉这些方块，但没有掉落。每种材料都是一个完整的实心方块，可用于接续承重路径。它们没有方块实体和库存。

| 材料 | 方块与物品 ID | 外壳图例 | 硬度 | 爆炸抗性 | 方块光 |
| --- | --- | --- | ---: | ---: | ---: |
| 夜岩鳞甲 | `witherstorm:night_plate` | `O` | 3.5 | 7 | 0 |
| 紫晶脉质 | `witherstorm:crystal_vein` | `V` | 2.5 | 5 | 6 |
| 脉动晶核 | `witherstorm:pulse_node` | `P` | 1.8 | 3 | 14 |
| 风暴方块 | `witherstorm:storm_block` | 同化外观 | 3.5 | 9 | 0 |

风暴方块用于[同化材料的完整外观和普通拆取](../../decisions/0004-assimilation.md)。三张原创 16×16 岩纹共享边缘颜色，带断续的紫色矿脉。放回的物品只是一块普通建材，不包含被销毁的内容物。

晶核的纹理每 32 刻完成一次明暗循环，方块光始终为 14 级。这样周围表面有稳定的照明，近看可以看到晶体由紫色逐渐亮到暖白。拆除后[网格光照](flex-lighting.md)会按实际剩下的材料重新计算。已保存的旧结构保留原来的每个方块，读档时不会批量换壳。

四片附着位使用 O、V 的专用材质。其余同字母格在[新版材料分区](flex-palette.md)中主要使用原版岩石。P 仍为动力联锁可以识别的晶核。这里记录的是四种自定义材料自身的属性。

## 纹理制作

[ShellTextures.java](../../../tools/ShellTextures.java) 只用 JDK 21 生成像素，不读取外部图片。夜岩鳞甲有三种鳞片轮廓。两层起伏的边缘之间分为暗缝、受光棱和冷灰色背面。紫晶脉质用两套折线描出分叉，再根据像素到折线的距离绘制亮芯与紫色晕边。晶核使用单独绘制的多层晶面和八帧调色表。所有静态纹理都是 16×16 像素，动画为 16×128 的纵向图集，由原版插值播放。

各变体共享同组纹理的边缘像素，脉纹能跨接到下一块或晶核。生成器逐帧检查边缘。方块模型引用原版的 `minecraft:block/cube_all` 几何模板，六个面都使用本项目生成的纹理。方块状态文件指定各个变体，无需增加显示实体或额外表面。

在仓库根目录执行以下命令可以重生成九张 PNG。添加一个输出目录参数即可单独生成副本。

```sh
java -Djava.awt.headless=true tools/ShellTextures.java
```

## 接入与验证

[ShellBlocks](../../../src/flex/java/io/github/resetsai/witherstorm/flex/ShellBlocks.java) 用 NeoForge 延迟注册表登记方块和同名 `BlockItem`。只有柔性构建包含这组类和资源。工具标签、掉落表和语言文件随构建打包。外壳可采集、可放置、可承重，不扩展自动吸附材料清单。

用 JDK 21 执行 `./gradlew -Pflex -PsableLab runGameTestServer`，检查 [ShellBlockTests](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/ShellBlockTests.java) 输出的 `FLEX_SHELL`。用例在专用 GameTest 的测试末地放置样本，测试玩家在主世界选中可见表面，调用方块破坏流程，检查石镐磨损、工作区掉落清空和主世界物品数量。测试中清除拾取延迟以便立即拾取，接着把同一物品放回原位置，核对库存、投影和承重，再用木镐破坏作对照。

验证环境为 Minecraft 1.21.1、NeoForge 21.1.269、JDK 21 和 Sable 2.0.7。独立副本限制两颗逻辑 CPU，在已有资源缓存下加 `--offline -x downloadAssets --no-daemon --max-workers=2`。启用柔性入口后，40 项 GameTest 全部通过。三种材料各掉落并重新放回一块，木镐合计掉落零块。长臂新增 755 个实体方块仍全部承重连通。

另在独立副本完成柔性构建，检查 JAR 内的方块状态、模型、纹理、语言和掉落表引用。六张 PNG 在第二个目录重新生成后逐字节一致。测试没有连接客户端，图集播放、实际光照及手持显示须用实机确认。
