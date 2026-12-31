# M5.1 · Create 跨控制区实验

[测试源码](../../../src/createLab/java/io/github/resetsai/witherstorm/flex/CreateLabTests.java) · [隔离依赖](../../../gradle/create-lab.gradle) · [兼容性矩阵](flex-compatibility.md)

本实验只在隔离的开发 GameTest 启用。Java 21，Minecraft 1.21.1，NeoForge 21.1.269，Sable 2.0.7，Create 6.0.10。沿用项目的 `RigFixture`，真实工作区在测试末地，投影和 Sable 控制链位于测试主世界。GameTestServer 不会自动加载数据包中的工坊维度。

## 复现

使用单独的项目副本。Create 官方 Modrinth [项目](https://modrinth.com/mod/create)、[版本元数据](https://api.modrinth.com/v2/version/UjX6dr61)和[公开发行文件](https://cdn.modrinth.com/data/LNytGWDc/versions/UjX6dr61/create-1.21.1-6.0.10.jar)可用于复核。将发行文件放在仓库外，传入本地路径。脚本要求匹配官方 SHA-512，缺失、替换或其他版本会在测试前拒绝。已用不匹配的本地文本执行 `verifyCreateLab`，确认校验失败。

```bash
./gradlew -Pflex -PsableLab -PcreateLab=/absolute/path/create-1.21.1-6.0.10.jar runGameTestServer
```

构建使用独立的 `build/flex-lab-create` 和 `run/gametest-create`，只启用 `witherstorm_create_lab` GameTest 命名空间。编译期从同一发行文件提取内含的 Ponder API，运行期由 NeoForge 装载发行文件自带的嵌套依赖。此配置禁用 JAR、普通服务端、客户端及数据生成任务。去掉 `-PcreateLab` 即恢复原有配置，无需给普通模组增加依赖。不要把本轮通过当作全套回归。

## 观察结果

[GameTest 日志摘录](../logs/flex-create-results.txt)来自单次必过项 `transmissionAndVault`。通过条件同时包括动力、邻接、库存与实际姿态，缺少 `FLEX_CREATE_OK` 或用例失败均视为失败。

- 轴系位于局部 `y=1,z=2`，由 `x=2` 创造马达、37 根沿 X 的传动轴和 `x=19` 换向齿轮箱组成。终点 `x=40`。原点 X 模 16 为 12，实际跨越 3/4、19/20、35/36 三条区块边界。每次动力采样都检查每个在位节点的实际转速，以及有动力侧的同网标识。
- 三个物品仓库方块沿 `y=1,z=3,x=35..37` 相邻。五控制段下，质量归属按 `floor(5*x/44)` 计算，x=35 和 36 分属 3 和 4，恰好也是区块分界。测试检查所有设备都连到承重结构，设备本身不充当承重路径，投影状态等于真实方块状态。
- 真实 Sable 控制数从 3 经 5 到 9。末端偏航实测约 87.95°，末端轴中心在投影世界移动约 26.95 格。测试在稳定窗口内逐刻采样 241 次，红石变化、断开和接回均留出传播时间，不用本结果承诺零延迟。

| 条件 | 通过结果 |
| --- | --- |
| 长臂初始伸直 | 马达与末端均 16 RPM，仓库共用一个控制器，60 槽 |
| 弯曲中给换向器供电 | 马达保持 16 RPM，末端变为 −16 RPM，撤电后恢复 |
| 拆掉 x=35 传动轴 | 上游保持 16 RPM，下游为 0，补轴后恢复 |
| 从 x=35 的 NeoForge 物品能力输入 | 最后一个共享槽位接受 17 颗钻石，三块自身库存合计 17 |
| 保存结构登记，休眠并释放票据，等待 140 个测试刻，再重载 | 四个目标区块均不再可用，恢复后马达与远端仓库方块实体都换成新实例。恢复首帧末端为 16 RPM，仓库仍有 17 颗钻石 |
| 拆掉空的中间仓库，在约 67.1° 复核 | 两侧控制器分离，分别提供 20 个槽位，合计 17 颗钻石 |
| 约 75.8° 复核重组 | 重新形成一个控制器，共 60 槽，库存合计 17 颗钻石 |
| 从 x=37 的能力取出 | 一次提取 17 颗钻石，三块内部余 0，周围 16 格没有掉落的钻石 |

## 验收边界

测试直接在真实逻辑区用 `setBlockAndUpdate` 放置设备，随后由 Create 自身更新动力网络和多方块结构。每个轴、换向器和仓库都有唯一的工作区坐标。柔性姿态只改变投影，机器之间不增加代理端口。测试代码读取真实转速、网络标识和库存，不调用 Create 的设速或组网方法。

重载证据来自同一 GameTest 进程。休眠后四处 `getChunkNow` 全部返回空，恢复时要求前后方块实体引用不同。该检查未重启整服，也未模拟断电。物品能力每次重新查询，未检测第三方缓存失效通知。测试使用创造马达及无额外加工负载的轴系，未测过载或生产配方。这个实验不包含玩家施工、机器 GUI、客户端动态模型、Create 运动装置的重新装配、列车、跨维度搬运或其他附属模组，不能据此宣布 Create 全面兼容。
