# M5.2 · 独立高维度探针

本实验回答一个问题。在 1.21.1 的新空白维度中，沿同一竖列相隔 3,000 格的原版方块能否共存，分段边界上的红石、漏斗与箱子能否工作并跨进程保留状态？

**实测通过。** 在独立目录、限两核的 Linux 开发环境中，用 Xvfb 和软件渲染运行两次集成客户端。首轮共 62 个服务端刻，装置阶段为 42 刻。正常退出并另开进程后，25 个方块全部保留，两组物品的名称、数量及两个灯的状态均与退出前相符。第二轮共 22 刻，含重投原物品后的装置阶段 13 刻。两轮均拒绝越界写入，撤销了全部测试票据，服务端完成该维度的存盘。这些刻数用于复核执行顺序，不代表性能预算。

## 范围和边界

- 使用 Java 21、Minecraft 1.21.1、NeoForge 21.1.269、Sable 2.0.7。仅 `-Pflex -PsableLab -Pshowcase -PheightProbe` 开启探针，拒绝旁观客户端模式。专用的 `run/flex-height` 与 `build/flex-lab-showcase-height` 隔离存档和构建产物。打包排除探针类及两项维度资源。
- `witherstorm:height_probe` 是没有天光的新空维度，`min_y=-2032`，`height=logical_height=4064`。原有的 `witherstorm:workshop` 仍引用 `minecraft:overworld`，高度 384。不要在现有工坊存档上替换维度类型。
- 1.21.1 的 `DimensionType` 使用 12 位 Y 地址，允许高度上限为 2¹²−32。可建造范围含下界 −2032，不含上界 2032。区段编号为 −127…126，每个区块 254 段。`ChunkSerializer` 把区段 Y 存为一个有符号字节，两端额外的光照区段编号 −128 和 127 也在范围内。
- 选择集成服两次独立启动，加载真实数据包和存档。单独运行 GameTestServer 使用的平坦测试世界构造过程不能提供相同的自定义维度装载条件。

## 测什么

1. 在测试维度空闲且没有强制区块时，只申请 `(0,0)`、`(1,0)` 两个区块的强制加载。等待两列实际进入实体计时状态，首次放置要求这两列都没有非空气方块。这里的 2 仅为强制加载数量，区块生成和照明还会加载邻区。
2. 在 `x=8,z=8` 放 13 个标记。青金石块和金块位于 −1500、1500，另含每隔 300 格的石头与两端的黑曜石和紫水晶块。逐一校验 4,064 个 Y 值的坐标打包、解包和区段索引。两次真实越界写入 −2033 和 2032 都必须返回失败且读回空气。
3. 在 `s=-1504` 和 `s=1504` 上下各设一套独立装置。红石块与灯占 `s−1`、`s` 两层，分别向上与向下供电。每轮都要求灯亮、切电 10 刻后熄灭、恢复供电后再亮。储物路线沿 `z=8`，依次为 `(x,y)=(15,s+1)` 输入箱、`(15,s)` 向下漏斗、`(15,s−1)` 朝东漏斗、`(16,s−1)` 接收箱。每条路线都跨竖向区段和横向区块边界。
4. 下层用 3 枚钻石，上层用 5 枚绿宝石，两组物品均带首次启动生成的同一随机名称。逐刻核对两条线路各自的物品类型、名称与总量。完成时检查全部 25 个非空气方块、朝向、供电状态和两个输出箱，输入箱与漏斗必须清空。
5. 正常退出后另开进程，先读回全部状态，再从每个接收箱取 1 件放回对应输入箱，不生成新物品。再次验证漏斗输送、红石与高度边界。每轮限制在 300 个服务端刻内，完成或失败时撤销申请的票据。

## 复现

在独立测试副本中执行，需要有图形环境的开发客户端。首次执行会新建临时创造存档。只使用这次输出的测试世界编号，不使用个人存档。下面的 shell 示例要求 `run/flex-height` 尚不存在。

```bash
set -euo pipefail
mkdir -p run
mkdir run/flex-height
profile=(-Pflex -PsableLab -Pshowcase -PheightProbe)
printf '/heightprobe install\nwait 400\nquit\n' > run/flex-height/director.txt
./gradlew "${profile[@]}" runClient | tee install.log
world=$(sed -nE 's/.*\[showcase\] creating Showcase-([0-9a-f-]{36}).*/\1/p' install.log)
test -n "$world" && test -d "run/flex-height/saves/Showcase-$world" || exit 1
grep -q 'FLEX_HEIGHT_OK mode=install ' install.log
printf '/heightprobe verify\nwait 400\nquit\n' > run/flex-height/director.txt
./gradlew "${profile[@]}" "-PshowcaseReopen=$world" runClient | tee reopen.log
python3 tools/check_height_probe.py install.log reopen.log
```

两次分别以进程退出为界。若出现原版实验存档确认，已有的 ShowcaseDirector 将在重开测试世界前选择创建备份。检查器验证两轮服务端日志的顺序、边界、物品标记一致性、计时、票据释放及最终存盘。Gradle 成功本身不能证明动作已执行。[精简实测日志](../logs/flex-height-results.txt) 也可直接用 `python3 tools/check_height_probe.py docs/flex-height-results.txt` 复核。

## 解释范围

这个实验只覆盖空维度中的稀疏原版方块、局部机器、跨进程持久化。它没有模拟从 −1500 连到 1500 的电路，也没有建立 3,000 格高的柔性结构。高维度中每个已载入区块要管理 254 个区段，默认主世界为 24 个，不能把空区段数量当作常数开销。尚需分别评估区块内存、加载和网络同步成本、全体积变形索引、玩家碰撞、超远展示、专用服务器以及存量世界迁移。
## 连续体试验

[三千格方块柱](flex-column.md)另在四个区块中写入真实材料，验证全长窗口覆盖、开孔、射线与碰撞盒扫掠、重开和原位补回。该实验与本页的稀疏机器试验各用新建的独立存档。
