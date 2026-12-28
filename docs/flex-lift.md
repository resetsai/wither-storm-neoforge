# 连续升降、俯仰与空中着陆

平台追上正在下落的玩家时，不能假设他在上一帧已经站稳。六帧按每刻 0.085 格上升，累计高度是 0.51 格。如果玩家落到旧面上方 0.015 格，新面就已经越过脚底 0.495 格。此时原有站立承载不适用，旧的浅接触抬升也只处理 0.22 格以内的侵入。继续对新姿态做向下碰撞可能直接落到下一层。

## 独立副本的失败对照

在专用 GameTestServer 上用完整的 [PoseSample](../src/flex/java/io/github/resetsai/witherstorm/flex/PoseSample.java) 平移格网。上下两层相隔两格，玩家静止或从上方自由下落。隔离试验只为模拟生存玩家提供当前投影，运行 `ServerPlayer.travel(Vec3.ZERO)`、原版地形碰撞和 [EntityMovement](../src/flex/java/io/github/resetsai/witherstorm/flex/mixin/EntityMovement.java)。服务端每刻用 [SweepGuard](../src/flex/java/io/github/resetsai/witherstorm/flex/SweepGuard.java) 检查玩家当前位置。玩家每隔若干刻才切换到最新获准姿态。

| 更新间隔 | 服务端获准上升（格） | 旧版脚底相对上层最低高度（格） | 旧版穿入采样数 | 修复后最低高度（格） | 修复后穿入采样数 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1 刻 | 0.085 | 0 | 0 | 0 | 0 |
| 3 刻 | 0.170 | 0 | 0 | 0 | 0 |
| 6 刻 | 0.340 | −2 | 10 | 0 | 0 |
| 10 刻 | 0.765 | −2 | 10 | 0 | 0 |

采样包括切换新姿态的当刻和后续九刻。旧版在 6 和 10 刻组落到了下层，身体仍卡进上层实心块。保留最后报告位置再推进结构时，6 和 10 刻组分别允许上升 0.51 和 0.85 格，修复后均落在上层。该对照没有模拟网络纠正或丢包，不能把模拟玩家的穿入时长直接当作联机结果。

## 修复与限制

[FlexBodies](../src/flex/java/io/github/resetsai/witherstorm/flex/FlexBodies.java) 保留原有浅接触限制。只有非着地、没有上升速度、前后使用同一份方块快照的玩家才能进入额外着陆检查。前后脚下必须能找到同一来源格，旧姿态不能与身体相交，新姿态中越过脚底的材料点先前须位于脚底或以下。该点最多移动 1.5 格。相对扫掠、结束位置和真实世界碰撞均须通过。只向上移至当前支撑面，不增加水平速度，原版下落与着地继续运行。

没有旧姿态、换版、跨越不同支撑格、移动过远或净空不明时不进行深层补偿。站立者迟迟未报告位置时，服务端仍可能暂停上升。例如保持每次提案上升 0.085 格时，连续三步会超过浅接触预算，需等待乘员同步。每 10 刻才交付姿态的站立组测得 30 次提案中 6 次通过、24 次等待，共上升 0.51 格。可到达的位移取决于实际同步速度。

## 回归

[VerticalRideTests](../src/flexTests/java/io/github/resetsai/witherstorm/flex/VerticalRideTests.java) 不安装全局结构，也不引入测试用的视图替换。直接把前后姿态交给承载和碰撞入口。在接触之前用模拟生存玩家的 `travel` 自由下落，接触后核对实际支撑面、向下碰撞位移与身体穿入。每组 30 刻连续上升或下降，包含平移与每刻 0.12° 俯仰的组合。另测踩空坠至下一层、低顶拦截、替换格网、上跳、缺少旧姿态及初始已穿入。使用手工轨迹，电机行波的独立结果见[臂尖漂移](flex-drift.md)。

Minecraft 1.21.1、NeoForge 21.1.269、Sable 2.0.7、JDK 21。两核独立副本运行 `./gradlew --offline -Pflex -PsableLab runGameTestServer -x downloadAssets --max-workers=2`。下方总数仅指所选用例。

```text
FLEX_LIFT speed=0.085 gaps=1/3/6/10 rides=16 landings=12 hole=2 roof=blocked
All 24 required tests passed :)
```
