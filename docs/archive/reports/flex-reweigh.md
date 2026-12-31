# 修改质量时保持真实甲板姿态

[测试](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/ReweighTests.java) · [三个版本的记录](../logs/flex-reweigh-results.txt) · [运动复核](flex-walk-validation.md)

一次独立换向器试验中，站在约 50° 甲板上的玩家挖掉了一格传动轴。服务器对没有位移的移动包做了位置纠正。把同位置换为原版石头并配重后重现了问题。已有甲板在重力作用下略微下沉，抽掉一格后的旧做法会销毁电机，从空载目标重新装配。新脚底面一度高过原来的脚，恢复站姿时被判定与地板相交。

| 对照 | 局部改动结果 |
| --- | --- |
| 从理想姿态重新建电机 | 24 次静止判定中拒绝 7 次，最高差值 0.029624 格 |
| 只保留上一刻安全姿态 | 单次改动改善，每刻连续改变质量 30 刻时，实际偏航维持在 50.001° 附近 |
| 保留本刻的解算结果 | 整合测试 24 次零拒绝，最高差值 0.001276 格。连续改变质量期间从 49.999° 到 59.762°，随后达到 60° |

同样控制段数且仍然连通时，[FlexRig](../../../src/flex/java/io/github/resetsai/witherstorm/flex/FlexRig.java)在释放旧电机前读取真实根部位置和各段方向。若该结构本来就受阻，使用最后安全姿态。[SableMotor](../../../src/flex/java/io/github/resetsai/witherstorm/flex/SableMotor.java)沿这组方向初始化，继续追踪当前目标。没有保留旧材料的支撑历史或给零位移例外。实测撞墙和一次跨越 12 格的请求仍被拒绝。

手工复测用 `./gradlew -Pflex -PsableLab runGameTestServer`，找 `MASS_RIDER` 与 `MASS_MOTION`。此处是带原版配重的服务端夹具。控制段数量变化、整座断开或强制关服仍有单独恢复流程，不能从上述小位移推断这些情况下的误差。
