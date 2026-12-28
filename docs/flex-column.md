# M5.2a · 三千格连续方块柱

[初装脚本](flex-column-start.txt) · [重开脚本](flex-column-reopen.txt) · [结果](flex-column-results.txt) · [检查程序](../tools/check_flex_column.py) · [维度极限与真实机器](flex-height-probe.md)

本次验证连续坐标、真实方块存取、分段显示和局部几何。Minecraft 1.21.1、NeoForge 21.1.269、Sable 2.0.7、JDK 21。仅在隔离的客户端集成服运行。长臂玩家版的常驻上限没有变化。

| [顶端 Y 1499](media/column/cvtip2.jpg) | [底端 Y −1500](media/column/cvbase2.jpg) |
| --- | --- |
| ![顶](media/column/cvtip2.jpg) | ![底](media/column/cvbase2.jpg) |
| [重开，仍有一格破口](media/column/cvreopen.jpg) | [补回后的同一位置](media/column/cvrepaired.jpg) |
| ![开孔](media/column/cvreopen.jpg) | ![补回](media/column/cvrepaired.jpg) |

## 结果

- `witherstorm:height_probe` 高度 4,064。以 X=48、Z=32 为中心，Y 从 −1500 到 1499 共 3,000 层。截面 3×3，中央留空。按 1∶1 读写 24,000 个真实材料方块和 3,000 个空气格，覆盖四个 XZ 区块。控制点不改变方块地址。
- 初装使用 65 个写入批次，连同等待区块共 91 刻。改动 (48, 0, 33) 一格。完整时 20,812 个板、3,000 个晶脉和 188 个节点，开孔后少一个板。首进程释放四张临时票并保存。另一个游戏进程读取同一存档，逐格检查仍为 23,999 个方块。补回后总数及位置校验值恢复原样，再开、再补各一次。两次退出都确认票数归零且该维度保存完成。
- 形变使用两组各九个预设旋转、同一套 [Lattice](../src/flex/java/io/github/resetsai/witherstorm/flex/Lattice.java) 和真实方块材质。双向过渡通过安全检查。对两端和中间姿态的每个材料格及中空格各取一点，在**指定来源格内**做投影和逆变换。81,000 次往返的最大误差约 1.42 × 10⁻¹² 格。它不衡量全域盲搜的成本。
- 重开后对有孔和补好各扫描一遍 24 个首尾相接的可见区间。每遍恰好覆盖 3,000 层。闭合时每层 16 个侧面，加两端各 8 个端面，共 48,016 个四边形或 96,032 个三角面。开孔移除内外两面、露出四面，实测 96,036。另用相接于 −1 和 0 的两窗逐侧检查，各 4,098 个三角面，无假端盖。
- [弯曲初段](media/column/cvmove1.jpg)及[后段](media/column/cvmove2.jpg)沿用同一投影。中心沿局部 Z 发射射线，同时从中心向世界 +Z 偏移 2.35 格处，用边长 0.09 格的立方碰撞盒向 −Z 扫到中心。完整时射线命中前壁，扫掠被拦下。挖空时射线命中背墙，碰撞盒走完 2.35 格。重开后两种状态分别覆盖 29 个不同的采样时刻，达到另一端姿态。该小孔不够一个站立玩家通过。

## 如何复测

1. 使用独立运行目录 `run/flex-height`，不得指向已有玩家存档。将初装脚本复制为该目录的 `director.txt`，执行下列命令，保留控制台日志。首次创建的存档名带随机 UUID。
2. 正常退出后将重开脚本复制为同一个 `director.txt`。在相同命令上加 `-PshowcaseReopen=首次日志中的UUID`，保留第二份日志。重开阶段不能再执行 install。
3. 将两份日志依次作为检查程序参数。也可以直接检查仓库中的摘录。

```sh
./gradlew -Pflex -PsableLab -Pshowcase -PheightProbe runClient
python3 -B tools/check_flex_column.py docs/flex-column-results.txt
```

[服务端探针](../src/heightProbe/java/io/github/resetsai/witherstorm/height/ColumnProbe.java)写之前先检查目标为空。每刻最多写 48 层，并在完成整层后检查约 8 毫秒的写入预算，初次检查、全量回读和其他工作另计。遇到已有结构、未知材料或工作区失效时停止。中断初装可能留下部分写入，只能在一次性测试世界中使用。脚本的开孔和补回用管理员指令改动测试方块，未消耗玩家材料。

[显示探针](../src/heightProbe/java/io/github/resetsai/witherstorm/flex/ColumnView.java)把轴向映射到逻辑 X，视窗中心平移到主世界固定观察点。每次最多显示 128 层，两端各附加至多 16 层邻格供照明、形状和剔面使用，原始轴向坐标不变。集成服在执行动作后发布不可变读取结果。本轮没有全柱实时联网、任意编辑订阅、Sable 实时驱动、玩家站立或完整机器验证。九点为几何输入，不能据此推算可用物理控制数。常规包不会加载该维度、指令或视窗。

## 按窗口更新材料

[第三次运行脚本](flex-column-stream.txt) · [完整传输和三角面记录](flex-column-stream-results.txt) · [页面算法及反例](flex-column-pages.md) · [ColumnLink](../src/heightProbe/java/io/github/resetsai/witherstorm/flex/ColumnLink.java)

保持同一个已补好的存档，再次用 `-PshowcaseReopen` 运行。房主执行 `/columnview <中心高度> hold` 或 `move`。服务器按 64 层的归属页和 16 层的材料片处理请求。客户端只保存当前需要的材料片，按页保留三角网。每页两端有只读邻格。最大观测为 3 个归属页和 14 个材料片，即含空气至多 2,016 个格位。页数据和烘焙网格另占内存。日志中的 `cached` 只统计当前绘制区间向外扩展 16 层后的非空气格，不等于实际内存占用。

| 动作 | 从快照读取的格位 | 发出的材料片 | 材料消息字节 | 重建 / 复用网格 |
| --- | ---: | ---: | ---: | ---: |
| 首次打开 Y=−28 | 1,440 | 10 | 4,049 | 2 / 0 |
| 原处重复 | 0 | 0 | 39 | 0 / 2 |
| 上移 64 格 | 576 | 4 | 1,643 | 1 / 1 |
| Y=0，凿开一块 | 2,016 | 1 | 438 | 1 / 2 |
| 切换运动 | 0 | 0 | 39 | 0 / 3 |
| Y=0，补回一块 | 2,016 | 1 | 440 | 1 / 2 |
| 离开 | 0 | 0 | 18 | 释放全部 |

每个消息的材料部分均经过字节编码和解码。封闭的本地集成服连接可跳过 NeoForge 外层编解码，以上数字不含外层报头、压缩、网络重传或姿态数据。没有实测远程带宽。离开和测试结束时双端驻留均降为零。重新进入从新流的第一个基准开始。

两遍 24 窗口检验再次得到有孔 96,036、闭合 96,032 个三角面。移动中的射线和扫掠分别覆盖 29 和 28 个时刻。按下列方式复核。脚本同时检查窗口序列、读数、网格复用、两次释放和前后材料哈希。

```sh
python3 -B tools/check_flex_column.py --stream docs/flex-column-stream-results.txt
```

这次减少的是客户端材料传输和重建。服务端测试夹具在每次改动后仍会全量核对 27,000 个格位。仅在探针发布结果时刷新窗口，尚无普通玩家改动的逐块订阅或跨窗口容器操作。接收端检测到差量断档时会清空旧内容，当前通过 `/columnview off` 后重新打开恢复基准。
