# 44 格长臂的材料分区

![原版石材与局部晶核](../../media/palette/basehinge.jpg)

[故事资料](../../guides/story-storm.md#它全身都是黑曜石吗)中，黑曜石平台、被吸入的多种材料和触手的破坏能力各有记载。这个原创试件选择黑曜石强调晶核承台，以哭泣的黑曜石和紫水晶点亮少数裂隙。材料比例、尺寸和动力作用是工程选择。建筑模型可以只用原版方块，没有强制的晶核、替换清单或拆分要求。

## 新建与旧档

[Armature](../../../src/flex/java/io/github/resetsai/witherstorm/flex/Armature.java) 只在第一次装配时决定材料。机房的 234 格以外，新增的 755 格中有 723 格原版材料，占 95.8%。其中包括 110 格黑曜石和 37 格哭泣的黑曜石。其余 32 格由 30 个[表面附着](flex-coat.md)识别格与两个[晶核](flex-materials.md)组成。四个 3×3 附着面的另外六格使用原版黑石。沿步道的两列保留易于开挖的地板。晶核下方的六格黑曜石构成承台，位置为局部 x=14…16、y=3、z=4…5。它们和其他方块一样可拆。

读档沿用原有材料、库存和破口。旧版 [O、V、P 的全量用法](flex-materials.md)继续可用。表面吸附保留来源材料，绝不因变换姿态而重建整个外壳。

| 直臂 | 机房入口 |
| --- | --- |
| ![直臂](../../media/palette/basegrain.jpg) | ![臂内通道](../../media/palette/basewalk.jpg) |
| 弯曲并抬升 | 同一姿态，傍晚 |
| ![弯臂](../../media/palette/basecurl.jpg) | ![傍晚](../../media/palette/basedusk.jpg) |

## 复验

1. 用 `./gradlew -Pflex -PsableLab runGameTestServer` 运行 [ArmatureTests](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/ArmatureTests.java)、[MigrationTests](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/MigrationTests.java) 与表面附着测试。材料统计按方块注册名计算。
2. 将[镜头脚本](../logs/flex-palette.txt)复制到 `run/flex-showcase/director.txt`，运行 `./gradlew -Pflex -Pshowcase runClient`。首次装配等实际工坊就绪。脚本切到旁观模式进入通道观察，并记录 112° 偏航、9° 俯仰指令和复位。
3. [截取的运行记录](../logs/flex-palette-results.txt)中可核对实际角度、体量、旧档、附着和四次审计。截图来自原版材质环境中的游戏客户端。演示的是一条局部试验臂，无法据此估算最终巨构的方块数量或帧率。
