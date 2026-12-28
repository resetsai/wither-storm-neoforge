# M5.2 · 开发场景性能采样

[采样工具](../src/flexShowcase/java/io/github/resetsai/witherstorm/flex/PerfHarness.java) · [发送点](../src/flex/java/io/github/resetsai/witherstorm/flex/Observers.java) · [结构包格式](../src/flex/java/io/github/resetsai/witherstorm/flex/FramePacket.java)

采样只在 `-Pflex -Pshowcase` 开发运行的 `Showcase-` 测试世界开放。命令需要有管理权限的集成服务器房主。采样器不进入发行 JAR。请使用独立测试存档。

## 复现步骤

在 `run/flex-showcase/director.txt` 中放入以下脚本，执行 `./gradlew -Pflex -Pshowcase runClient`。先保持相机、分辨率、帧率限制、视距和模拟距离不变。预热后测空场、静止机房和摆动机房。采样期间避免截图、读档、切窗口或修改视角。

```text
/gamerule sendCommandFeedback false
/time set 3000
origin 80 99 160
cam 19 9 18 6 2 3
wait 200
/flexperf start empty
wait 600
/flexperf stop
wait 20
/flex build 80 99 160
wait 200
/flexperf start room
wait 600
/flexperf stop
/flex sway 9
wait 200
/flexperf start sway
wait 600
/flexperf stop
wait 20
quit
```

可在新世界把建造命令改为 `/flex arm 80 99 160`，或先让第二位玩家连接并进入观察范围，再做相同对照。联机时房主仍负责开始、结束采样。给每阶段用一个不含空格的简短英文标签。核对日志里实际的总刻数、在线人数和格数。脚本的 `wait` 按客户端刻推进，事件到达时序会让服务端采样数略有差异。

## 读数

从房主日志筛选 `FLEX_PERF`。每个标签有环境、样本和逐人发送量三组记录。耗时以毫秒展示，斜杠分隔的三项依次为 P50、P95、P99，采用排序后向上取整的百分位秩。

| 字段 | 口径 |
| --- | --- |
| `FLEX_PERF_ENV` | CPU、渲染器、像素尺寸、有效渲染距离、垂直同步、帧率上限、JVM 可用处理器数、最大堆、服务端视距与模拟距离、Java 版本。 |
| `seconds`、`ticks`、`tps` | 从开始至结束命令后的下一次服务端刻开始处划分区间。只计完成的刻。每秒刻数使用总刻数除以实测秒数。 |
| `tickMs` | 从最高优先级的 `ServerTickEvent.Pre` 到最低优先级的 `Post`，包括服务器内的逻辑、物理和结构更新，排除等候下个刻的睡眠。 |
| `intervals`、`frameMs` | 主机相邻两次 `RenderFrameEvent.Pre` 的实际间隔，含同步与限帧等待。访客帧率、GPU 独占耗时需另测。 |
| `peakHeapMiB` | 每次服务端刻末读取 JVM 已分配堆减空闲堆，取样本最大值。主机客户端与服务器共用此堆。无法覆盖采样间峰值、本机库、显存或访客进程。 |
| `players`、`blocks`、`activeTicks`、`yaw` | 在线玩家、活动投影非空气格的最小值和最大值，投影可用刻数与实测偏航范围。当前夹具固定三组控制姿态。检查摆动时偏航确有变化。 |
| `FLEX_PERF_TX` | 按房主和匿名访客分别记录发送调用成功的包数、完整基线数、隐藏包数、未压缩载荷总字节和每秒字节数。总字节除以整个采样区间，包含玩家未收到更新的时间。 |

发包计数在 `Observers` 的发送调用后用同一 `FramePacket.CODEC` 额外序列化一次。这个步骤有少量开销。集成服务器的本地连接可能完全省去网络编码。读数只估计结构下行载荷，未包括协议头、压缩、重传、玩家输入、区块或菜单数据，也不能证明客户端已经收到。完整基线周期为 100 个姿态版本，比较阶段应覆盖多个周期。

无帧时显示 `NA`。达到 12000 个服务端刻将自动停止，帧间隔最多收集 500000 个。若 `reason` 不是 `stop`、`capped=true`、`txErrors` 非零、在线人数中途变化或场景意外休眠，需重跑相应阶段。单次集成服采样不能确定专用服上限、更多控制点的扩展预算或发布配置。
格网生成和姿势之间的路径判定另有[局部穷举对照与耗时](flex-lattice-cost.md)。本节的整机数据仍需单独采集。
