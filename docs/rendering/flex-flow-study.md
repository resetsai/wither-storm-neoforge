# 环流 · 四种运动对照

[决策 005](../decisions/0005-full-size-intake.md)确定持续吸引、修补与保留余料。这里比较原创建模试验，已确定远景采用 A 的宽带，近身采用 D 的错层断带，C 用于地面卷起。样片仅作构图比较，正式版所有可见大块都必须对应唯一真实材料。实际物料移动见[真实物品实验](../archive/reports/flex-orbit-lab.md)。

## 观察依据

[资料页](https://minecraft.wiki/w/Story_Mode:Wither_Storm?oldid=3923160)将后期形态的[不带大涡旋的近景](https://minecraft.wiki/w/File:MCSM_Wither_Storm_Stage_D.png)和[带大涡旋的远景](https://minecraft.wiki/w/File:MCSM_Wither_Storm_Stage_D_%28Vortex%29.png)并列。前者在主体附近已有疏密不一的碎块。后者具有尺度更大的宽扁分层和间隙。这是社区整理的静态形态图，不能从中测出转向、角速度、单块寿命或实现代码。其展示的后期外形也不能直接代表其他时期。项目只引用该观察，测试几何和材质均独立制作。

## 同机位远景

| A · 多层环带 | B · 三道旋臂 |
| --- | --- |
| ![内快外慢](../media/flow-study/flowA.jpg) | ![沿三股流入](../media/flow-study/flowB.jpg) |
| 内圈快，外圈慢。多层可读，平视容易相互遮蔽。 | 有明确汇入方向。对称性较强，远处易形成固定图案。 |
| **C · 上升涡流** | **D · 错层断带** |
| ![改变高度](../media/flow-study/flowC.jpg) | ![留出空隙](../media/flow-study/flowD.jpg) |
| 碎块由低处向上、向内卷动。可用于地形刚破坏时的局部动势。 | 打断部分环带，交错高度。平视时仍能看见中心的动作。 |

## 同机位平视

| A · 前后层重合 | D · 中段透空 |
| --- | --- |
| ![密集层](../media/flow-study/flowBlind.jpg) | ![断带](../media/flow-study/flowGap.jpg) |

![进入内侧](../media/flow-study/flowBetween.jpg)

## 复现及限制

使用 JDK 21，`./gradlew -Pflex -Pshowcase runClient`。将[镜头脚本](../archive/logs/flex-flow-study.txt)放进专用的 `run/flex-showcase/director.txt`。实录在同一个存档的两个进程进行，先装配、弯曲，再重开。录像段视距 12、模拟距离 5、1280 × 720，脚本提供新档连续运行路径，起始相位和天光可能略有差异。中心为 44 格单臂测试装配。

[FlowStudy](../../src/flexShowcase/java/io/github/resetsai/witherstorm/flex/FlowStudy.java) 只为本地 Showcase 存档注册 `/flexflow 1..4 x y z` 和 `/flexflow off`。四版都在客户端以相同随机种子生成 4,900 个样本，取真实资源包风暴材质，按游戏时间变化。每次只计算当前时刻，不存 NBT、不同步每个样本、不生成实体。每个可见碎块只提交朝向相机的一至三面。它们没有拾取、碰撞或修补额度。密度和运动路径不能按 3,000 格直接等比复制。
