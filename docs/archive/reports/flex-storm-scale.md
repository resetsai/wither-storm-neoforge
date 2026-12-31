# 在同一台游戏相机上核对原稿比例

实验客户端在创造模式载入整模，固定绑定姿态、相机和视场，只改变缩尺。原稿占 4,293,537,655 个非空气逻辑格。包围盒范围 X −2176..2159、Y −1500..1499、Z −965..1976，三个方向共 4336 × 3000 × 2942 格。这里用投影逻辑网格测量，普通主世界的建造高度仍然有效。

| 画面 | 世界高度 | 大刻度间隔 | 小刻度间隔 |
| --- | ---: | ---: | ---: |
| [原尺寸](../../media/motion/scale-one.png) | 3000 格 | 500 格 | 100 格 |
| [半尺寸](../../media/motion/scale-half.png) | 1500 格 | 250 格 | 50 格 |

![原稿 1 比 1](../../media/motion/scale-one.png)

![原稿 1 比 2](../../media/motion/scale-half.png)

## 游戏里怎样看

先让创造管理员站在原点所在区块，使用实验版命令。坐标可改到自己的测试区。已有材料任务需先安全结束。

```text
/flex storm show 80 1650 160 1
/flex storm bind
/flex storm measure
/stormruler
```

量尺开关只影响本客户端。进入绑定姿态后从正 Z 侧观察。再次执行 `/stormruler` 可隐藏。改为半尺寸时将 `show` 末参数换为 2，再执行 `bind` 与 `measure`。恢复 1 比 1 后得到[原始测量消息](../../media/motion/measure.png)。每一档的大格和小格分别代表 500 和 100 个原稿格。标号换算为世界格。

量尺经过游戏的透视矩阵，位于穿过原点的同一 Z 平面，零点对应原稿底面。胸腔、腕端等前后深度不同，轮廓可略高于顶刻度或低于零刻度。整个模型的绑定高度按格界之差计算。活动时手臂会摆出这一区间。

## 本次取景

1280 × 720，垂直视场设置 31°。相机世界眼位 (80, 1650, 8010)，水平角 180°、俯仰 0°，到原点 (80, 1650, 160) 的距离为 7850 世界格。整模使用 STANDARD 表面采样。三图均为游戏客户端原始 PNG。

复拍时，开发源集 `-Pshowcase` 可用下列镜头指令。镜头不提供区块票，不改变玩家在服务端的触达范围。缩尺切换前将实际玩家移回原点并等待区块加载。

```text
origin 80 1650 160
hud off
fov 31
cam 0 0 0 0 0 -12
wait 40
/flex storm show 80 1650 160 1
wait 8
/flex storm bind
wait 15
lens 0 0 7850 0 0 0
clientcmd stormruler
wait 20
shot bindFull
/flex storm show 80 1650 160 2
wait 8
/flex storm bind
wait 15
shot bindHalf
/flex storm show 80 1650 160 1
wait 8
/flex storm bind
wait 20
/flex storm measure
```
