# M4.2 · 长臂近景光照

[FlexLighting](../../../src/flex/java/io/github/resetsai/witherstorm/flex/FlexLighting.java) 读取逻辑方块快照，在网格的初始坐标中计算方块光、天空光上限和顶点环境光遮蔽（AO）。同一角落的明暗随鳞甲弯曲。拆掉发光块、改变红石灯状态、打开或堵住孔洞后，新快照会得到新的光照。光照不增加三角面、实体或主世界光源，也不改变选取和碰撞。

## 光怎样穿过外壳

- 先取所有非空气格的包围盒，外围留一层空气让光能绕过外壳边缘，再用一层封闭边界限制访问。亮度、遮光和封闭方向存在连续数组中。每个通道最多做 14 次从亮到暗的扫描，不为传播的每一步分配对象。
- 从真实方块状态读取发光等级和遮光量。光只沿六个相邻面传播，每步至少衰减一级，多条路径取最亮的一条。半砖等依赖具体形状遮光的材料还要检查原版 `LightEngine.getLightBlockInto`。玻璃允许通过，实心石墙阻挡光线。
- 开放的竖直空气柱可以直达天空，其余方向按距离衰减。渲染时仍受主世界当前天空光与原版光照贴图影响。逻辑天空光为 15 只表示上方无遮挡。
- 每个面角点采样面外一格、两侧和对角。若两侧都隔断了通往对角的路径，忽略对角亮度。该检查也用于半砖的封闭面，避免平滑时把上方的光混进暗室。按方块的遮蔽亮度调整颜色，保留原始色调和透明度。自发光方块保留本色。
- 曲面切分产生的新顶点用面内坐标做双线性插值。具有不同来源面或法线的顶点即便坐标相同，也要分别保存亮度和颜色。

## 渲染器接入示例

在创建材质网格时只构造一次 `new FlexLighting(cells)`。使用原始四边形的逻辑法线，`owner` 是来源格，`point` 是切分后的逻辑顶点。烘焙阶段可缓存每个角的颜色、方块光和天空光上限。

```java
var sample = lighting.sample(owner, Direction.getNearest(normal), point);
int color = sample.shade(tint);
int block = Math.max(modelEmission, sample.block());
int sky = sample.sky();
```

绘制时复用缓存，只把当前主世界采样 `ambient` 合并到每个角。原版光照贴图负责昼夜变化。

```java
int packed = LightTexture.pack(Math.max(block, LightTexture.block(ambient)),
        Math.min(sky, LightTexture.sky(ambient)));
```

这是局部近似。天空沿逻辑网格的上方进入，长臂弯折后相邻的两个远端不会跨空气重新投光。投影不会照亮主世界地形，主世界已有火把的光也没有沿逻辑墙体重新求解。运动中跨过格界的活塞部件只按当前快照和来源格近似采样。

## 验证

在 JDK 21 下执行 `./gradlew -Pflex -PsableLab runGameTestServer`，查看 [FlexLightingTests](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/FlexLightingTests.java) 输出的 `FLEX_LIGHT` 和 `FLEX_LIGHT_AO`。测试用石墙围出一格宽的通道，切换红石灯电源和遮挡材料，再在独立封闭角落比较蛙明灯通路。它测量逻辑采样值，近景夜景的实际画面仍须客户端复验。

本次使用 Minecraft 1.21.1、NeoForge 21.1.269、Sable 2.0.7 和 Java 21。在独立副本中加 `--offline -x downloadAssets --no-daemon --max-workers=2`，当次 39 项测试通过。3,600 个顶点及面内采样的两个光照通道均在 0–15 内，AO 在 0–1 内。

| 对照 | 采样结果 |
| --- | --- |
| 密闭通道内的灯面、相邻面、距灯六格的远端 | 方块光分别为 15、14、9，远端天空光为 0。 |
| 在灯与远端之间加石墙，再换玻璃 | 远端方块光先为 0，换玻璃后为 9。 |
| 关闭红石灯，打开天窗，再换下半砖 | 天空光从 0 升至 15，半砖封住下表面后回到 0。 |
| 两侧封住蛙明灯对角通路，再打开一侧 | 方块光从 0 升至 13。 |
| 开阔顶点、两侧围合顶点、面中心 | AO 分别约为 1.00、0.40、0.75。 |

首轮下半砖对照测得天空光 2。单格光传播已经被遮住，但顶点平滑时混入了半砖上方的光。让平滑采样也遵守方向遮蔽后，该处读数归零。
