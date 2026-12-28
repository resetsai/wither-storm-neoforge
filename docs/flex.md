# 全体积柔性结构 · 开发和复现

目标版本为 Minecraft Java 1.21.1、NeoForge 21.1.269、JDK 21、Sable NeoForge 2.0.7。使用 `-Pflex` 开启独立开发构建。请使用新建的测试存档。它会增加一个专用维度。不要在同一实例同时安装 0.3.0 和柔性版。

## M1.1 · 真实机器和运动控制

[FlexRig](../src/flex/java/io/github/resetsai/witherstorm/flex/FlexRig.java) 是主世界中的结构登记表。原型每个存档只装配一座试验舱。专用维度 `witherstorm:workshop` 的 `(12,110,0)` 是局部原点。逻辑 X=3→4 跨过区块边缘，X=7→8 跨过第二个运动分界。四个中继器沿 Z=1 的线路向东，五个漏斗沿 Z=4 向东。方块实体和库存只存在于原区块。红石、漏斗都用原版更新。

- [GridLease](../src/flex/java/io/github/resetsai/witherstorm/flex/GridLease.java) 用结构 UUID 请求两张能更新的区块票。服务器启动时先撤销本控制器遗留的票，再按登记表和观察世界的区块状态分配。工作区尚未开始更新时不放置方块、不回复成功交互。
- [SableMotor](../src/flex/java/io/github/resetsai/witherstorm/flex/SableMotor.java) 持有三个小型物理代理、一个基座约束和两个可调关节。读取三段实测姿势。代理没有方块和库存，不能代替玩家脚下的表面。停机时先移除关节再移除代理，最后归还区块票。
- 建造操作只允许在空区进行一次。新装配的许可不写入存档。读档、恢复和重建物理控制器不会补回被挖掉的方块或发放第二份材料。遇到中断或冲突时停止装配。运动休眠时交互失效。释放票据与底层区块实际卸载之间可能有延迟。

## 验证环境

```sh
./gradlew -Pflex build
./gradlew -Pflex -PsableLab runGameTestServer
mkdir -p run/flex-showcase
cp docs/flex-proof.txt run/flex-showcase/director.txt
./gradlew -Pflex -PsableLab -Pshowcase runClient
```

[专用 GameTest](../src/flexTests/java/io/github/resetsai/witherstorm/flex/FlexTests.java) 用独立测试末地代替被测试启动器忽略的自定义维度，在内存中按 NBT 往返恢复登记表。[集成服脚本](flex-proof.txt) 在真实的空白工作区中运行同一套[断言](../src/flexTests/java/io/github/resetsai/witherstorm/flex/FlexProbe.java)。两条路径有独立的运行目录。测试注册的 `/flexverify` 仅在本地 Showcase 实验世界中工作。

重开集成服要使用第一遍日志里 `[showcase] creating Showcase-…` 的 UUID。将 [flex-reopen.txt](flex-reopen.txt) 复制为相同的 `director.txt`，用 `-PshowcaseReopen=这里替换为UUID` 作为 Gradle 参数重跑。若重开时出现实验性世界提示，脚本用游戏内的备份并加载按钮保留归档。开发脚本会执行命令，只在隔离目录使用。退出后检查日志里的 `FLEX_RELEASE`，重开时检查 `FLEX_REOPEN_OK` 和原来的 UUID。第二次运行不应出现 `FLEX_INSTALL`。

两组脚本均在服务端操作拉杆，未通过玩家输入发起。三颗钻石只由实验注入一次。普通构建不会自动赠送物品。

## M1.1 实测

[日志摘录](flex-lifecycle-results.txt)含三次运行。13 项专用服测试通过。集成服首次装配等了 54 刻，之后在第 6、27、55、76 个有效采样刻切换拉杆。第 14、39、63、88 刻记录到灯亮、灭、亮、灭。两轮的亮灯延迟均为 8 刻，熄灯延迟均为 12 刻。第二轮末段累计偏航约 −24.14° 至 +24.14°。三颗钻石经漏斗到达同一只箱子。休眠归还两张票，检查三个代理及三个约束均已移除。

另起游戏进程读取同一个存档。版本从上次停机时的 292 继续，姿势恢复至约 −24°。原结构 UUID、逻辑坐标和箱子里的三颗钻石一致。离线运行跳过了下载资产任务，登录服务不可用，未安装 Create，以上实验没有验证正版登录或第三方机器。
