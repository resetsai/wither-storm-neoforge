# 紫晶长臂 · 生长、接触和行走

Minecraft Java 1.21.1 · NeoForge 21.1.269 · Sable 2.0.7 · Java 21 · [柔性构建](../../guides/flex.md)

用 `./gradlew -Pflex build` 生成柔性预览包。在装有 Sable 及其依赖的独立实例中新建可用指令的测试世界。选择主世界高空净空位置。建议使用创造模式飞行，先靠近锚点，让整条臂和运动范围保持加载。每个存档只能装配一种结构。以下指令依次执行，等每个动作完成后再进行下一步。

```mcfunction
/tp @s 104 135 183
/flex arm 80 118 160
/flex status
/flex bend 70
/flex bend 112
/flex pitch 9
/flex extend 12
/flex extend 0
/flex sway 6
```

[新版装配图](flex-armature.md)在 234 格机房外增加 755 格。局部 X=0–43，长臂预留 X=44–47 用于附着。每个姿态用同一张三维网格投影。空腔和玩家搭的方块也会变形。机房和长臂各用两张、四张工作区票。长臂允许的指令范围为偏航 ±120°、俯仰 ±42°，某些组合会超出形变界限。只接受通过整段路径检查的姿势。弯曲与伸展顺序见[实测](../logs/flex-growth-results.txt)。

## 已存档的第一版

以下记录来自同一自定义维度、同一座早期 680 格长臂。新版布局不会改写它。第一次[创建脚本](../logs/flex-arm.txt)及[日志](../logs/flex-arm-results.txt)中，三段质量为 364、218、98。先弯至 112°，再抬起 9°。伸展指令先展开，后在预算内拉长至 112%，没有在机器之间加一列方块。弯曲角、速度或碰撞超限时可能停在前一姿态。

| 直臂 | 弯曲和抬升 | 低照度 | 展直 |
| --- | --- | --- | --- |
| ![直臂](../../media/arm/armrest.jpg) | ![弯臂](../../media/arm/archigher.jpg) | ![黄昏](../../media/arm/arctwilight.jpg) | ![展直](../../media/arm/armstraight.jpg) |

**末端增材**　使用 `/flex reserve 44 0 2 44 2 2` 为一列三格保留净空。瞄准主世界石头并运行 `/flex absorb 127 119 165`。原石头消失，在下一处可用的局部 (44,0,3) 出现。用 `/flex growth` 查询。关闭游戏后按[重开脚本](../logs/flex-arm-reopen.txt)在同一世界检查主世界来源为空、工作区 (56,110,3) 为石头、(56,110,2) 为空。重复恢复未增加数量，[总质量保持 681](../logs/flex-arm-reopen-results.txt)。[权限、材料和中断恢复](flex-growth.md) · [挖断与重接](flex-connectivity.md)。

| 来源 | 取走 | 安装到末端 | 新进程中查看 |
| --- | --- | --- | --- |
| ![石头](../../media/arm/growstone.jpg) | ![原位无石头](../../media/arm/growempty.jpg) | ![叉尖](../../media/arm/growtip.jpg) | ![读档](../../media/arm/growagain.jpg) |

**夹取**　首轮服务端能抬升，但物品的客户端位置滞后。随后将已有掉落物的网络编号、UUID 和接触位置加入姿态包。客户端依然用原版物品实体和原来的物品栈。修复后再次进入同一世界，使用[第二次重开脚本](../logs/flex-grab.txt)和[采样](../logs/flex-grab-results.txt)。同一个五颗绿宝石的物品实体同时接触槽底和侧壁，Y 从 118.9984 上升到 124.3756。74 次客户端采样全部匹配并保持接触，主动释放时速度约 0.1254 格/刻。[接触条件与失效](flex-grip.md)只覆盖普通掉落物。

| 接触 | 抓取 | 抬升途中 | 释放前 |
| --- | --- | --- | --- |
| ![接触](../../media/walk/grabstart.jpg) | ![抓取](../../media/walk/grabheld.jpg) | ![抬升](../../media/walk/grabrise.jpg) | ![高点](../../media/walk/grabpeak.jpg) |

**步行**　同一进程将玩家送到静止叉尖，切换生存。开始 ±6° 摆动后，玩家用前进键从 X=122.50 经过 113.45、103.54、93.62 走到机房 X=82.62。切换为 ±10°，沿现有梯子从 Y=119 爬到 125。玩家登顶后再弯到 70° 和 112°。抽样均有支撑，这次记录没有位置纠正。此路线没有测试在 112° 的长臂上跑完全程。

| 从叉尖出发 | 经过细段 | 进入机房 | 到达梯道 | 登顶 |
| --- | --- | --- | --- | --- |
| ![起点](../../media/walk/walktip.jpg) | ![窄段](../../media/walk/walkthin.jpg) | ![机房](../../media/walk/walkmid.jpg) | ![梯道](../../media/walk/walkroot.jpg) | ![屋顶](../../media/walk/walkarmroof.jpg) |

开发客户端只在专用测试存档执行脚本。将第一个脚本复制到 `run/flex-showcase/director.txt`，执行 `./gradlew -Pflex -Pshowcase runClient`。脚本结束后再换下一份，重开时追加 `-PshowcaseReopen=<本次 Showcase- 后的世界 UUID>`。如需复原首版轮廓，应复用旧测试世界。脚本中包含设置测试方块、召唤物品、切换模式等操作。
## 第二版 · 新世界中的连续测试

[运行脚本](../logs/flex-shell.txt) · [实机记录](../logs/flex-shell-results.txt)。单人集成服务器新建世界，结构 UUID 为 `74ed588e-5cee-47a0-810d-6117de6b1abe`。三段质量为 514、307、168。外壳、装置、地板和鳍片共 989 个真实方块。这里的质量按非空格计。第二稿的摄像机角度和光照均由游戏指令或开发客户端控制。

![第二版长臂](../../media/shell/shellsweet.jpg)

| 全长 | 夜间对照 | 112% 伸展 |
| --- | --- | --- |
| ![直臂](../../media/shell/shellrest.jpg) | ![暗处](../../media/shell/shellnight.jpg) | ![伸展](../../media/shell/shellstretch.jpg) |

同一个五颗绿宝石的物品实体被夹持后从 Y=118.9982 到 125.7473，83 次接触采样一致。到顶停稳后释放。下方为游戏客户端的直接画面。

| 夹持 | 抬高 | 停稳 |
| --- | --- | --- |
| ![夹持](../../media/shell/shellhold.jpg) | ![抬高](../../media/shell/shellraise.jpg) | ![停稳](../../media/shell/shellraised.jpg) |

这次生存走完同一条路线，途中版本 4547、4550、4634 触发三次位置纠正。日志保留为回归样本。沿梯子登顶的观测点为 Y=125，登顶后成功弯至 70°。

| 起点 | 步道 | 舱内 | 登顶 |
| --- | --- | --- | --- |
| ![起点](../../media/shell/shellwalktip.jpg) | ![步道](../../media/shell/shellwalkrib.jpg) | ![舱内](../../media/shell/shellwalkmid.jpg) | ![登顶](../../media/shell/shellwalkladder.jpg) |
