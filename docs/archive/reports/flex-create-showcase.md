# M5.1  集成客户端操作 Create 跨区块换向器

使用上一个[隔离 GameTest](flex-create-lab.md)的同一 Create 6.0.10 官方发行文件。仅在 `-Pflex -PsableLab -Pshowcase -PcreateLab=<jar>` 组合启用 `src/createShowcase/java`，启用独立的 `run/flex-create` 和 `build/flex-lab-showcase-create`。不开放旁观客户端、极限高度探针、普通服务器和打包任务。去掉 `-Pshowcase` 仍然可以单独运行原有的 Create GameTest。

## 集成试验记录

在 Java 21、MC 1.21.1、NeoForge 21.1.269、Sable 2.0.7 的独立图形客户端进行了两次启动。[日志摘录](../logs/flex-create-showcase-results.txt)保留同一测试结构编号。首次启动的生存玩家在长臂上右击两次，服务端确认为两次有效开关。末端转速依次是 16、−16、16 RPM，最后一次偏航约 50°，五个物理控制段。三次检查都确认 17 颗标记钻石及 60 槽仓库的共享能力。两轮都正常保存工坊区块。另开进程重进同一个单人存档，未重新装配或补货，仍为同一结构、原有物品、五控制段、末端 16 RPM。

这份记录是[转轴绘制实验](flex-shafts.md)之前的基线，测量采用通用 Mesh。画面可见拉杆、换向器外壳和物品仓库，裸传动轴的专用转动模型未由通用 Mesh 绘出，转速证据来自服务器的真实方块实体。测试使用 Linux 软件渲染，日志中 Sable 提示 Flywheel 的光照兼容风险，图形驱动另报告不支持 GLSL 4.60。两次出图和停服均完成，未验证其他图形后端。

## 独立复现

只在全新开发副本运行。脚本会创建一次性的单人创造世界、放置设备、注入测试货物并切换到生存。第二次启动只读回本次脚本创建的世界。首次运行使用以下 Bash 命令，要求 `run/flex-create` 尚不存在。

```bash
set -euo pipefail
mkdir -p run
mkdir run/flex-create
profile=(-Pflex -PsableLab -Pshowcase -PcreateLab=/absolute/path/create-1.21.1-6.0.10.jar)
cp docs/flex-create-showcase.txt run/flex-create/director.txt
./gradlew "${profile[@]}" runClient | tee create-install.log
world=$(sed -nE 's/.*\[showcase\] creating Showcase-([0-9a-f-]{36}).*/\1/p' create-install.log)
test -n "$world" && test -d "run/flex-create/saves/Showcase-$world" || exit 1
grep -q 'FLEX_CREATE_DEMO_OK' create-install.log
cp docs/flex-create-reopen.txt run/flex-create/director.txt
./gradlew "${profile[@]}" "-PshowcaseReopen=$world" runClient | tee create-reopen.log
grep -E 'FLEX_CREATE_DEMO_|FLEX_SWITCH ' create-install.log create-reopen.log
```

## 验证方式

- `/createdemo install` 仅在新建的专用单人创造世界使用。先检查整个放置区域为空，再在 `witherstorm:workshop` 放入马达、一排传动轴、换向器、三个物品仓库方块和一套原版拉杆。换向器在绝对坐标 (31,111,2)，铁块在其上，拉杆装在隔壁区块 (32,112,2)，面向东。所有物品和动能计算都在原有工作区。
- `/createdemo stock` 仅允许使用一次，从近端物品能力放入 17 颗标有结构 UUID 的钻石。随后每次 `audit` 都按真实方块实体和 NeoForge 物品能力核对仓库连通、60 槽共享视图、远端物品标记和总量。
- 演示使用 `track` 辅助瞄准，`use` 触发正常客户端右键，走与玩家相同的服务端遮挡、射程和权限检查。命令不会代替玩家切换拉杆。三次 `audit` 都要求玩家处于生存模式、命中同一拉杆、使用次数依次为 0、1、2，且所有 39 个真实动能方块状态和转速符合预期。第三次还要求实际偏航超过 35° 且至少有五个控制段。
- 确认首轮两次 `FLEX_SWITCH` 均命中局部 (20,2,2)，三次末端输出顺序为 16、−16、16 RPM。检查 `FLEX_CREATE_DEMO_OK` 和第二次运行的 `FLEX_CREATE_DEMO_REOPEN` 同属一个结构，未出现 `FLEX_CREATE_DEMO_FAIL`。重开时 `/createdemo verify` 不装配、不补货，检查原有仓库物品标记、换向器、电平与轴系。
- 客户端仅通过 `CreateDemo.sample(view)` 按结构、版本、材料版本读取不可变转速快照。相位由观测到的实际 RPM 积分，用于视觉展示。测试没有开放玩家安装 Create 设备、仓库 GUI、机械装配或远程服务器同步。
