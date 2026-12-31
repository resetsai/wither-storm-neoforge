# M5.1 · 观察弯曲的传动轴

![弯曲后在甲板上把传动轴恢复到正转](../../media/create/drivebackclick.jpg)

[第一次试装](flex-create-showcase.md)确认驱动链能在工坊中跨区块换向。通用方块网格只能画出机器的静态部分。第二次单独测量在原有工作区外增加只读绘制，直接使用测试实例已安装的 Create 6.0.10 提供的整轴与半轴模型。测试包不携带这些资源。

## 转动从哪里来

- 39 个真实动能方块位于同一排。马达和换向箱各占一格，中间及末端共 37 根裸轴。原版拉杆装在换向箱隔壁区块。齿轮箱转向由真实红石更新和 Create 计算。
- [集成服观测](../../../src/createShowcase/java/io/github/resetsai/witherstorm/flex/CreateDemo.java)按刻读取动能方块的转速。转角每刻增加 `rpm × π / 600` 弧度。只保留 16 帧只读记录，限定结构 UUID、姿态号和材料号全相同才绘制。没有匹配帧直接跳过。换向器入口用输入侧转向，出口用输出侧转向。
- [客户端](../../../src/createShowcase/java/io/github/resetsai/witherstorm/flex/ShaftLayer.java)把每个局部顶点先绕轴转动，再用机壳所在的插值网格投到主世界。实际绘出 37 根整轴和三段半轴，后者分别在马达出口和换向器两侧。转动不移动逻辑方块，不替换命中形状。相位是显示用的积分量，读档从新基准开始。

| 观测 | 结果 |
| --- | --- |
| [起始状态](../../media/create/driverig.jpg) | 3 个控制段，输入、输出均为 16 RPM，仓库占三格 |
| [生存第一次拨杆](../../media/create/driverevplayer.jpg) · [观察轴](../../media/create/driverevfloor.jpg) | 只用一次原版右键，输出为 −16 RPM |
| [弯曲中跟随](../../media/create/drivebendclick.jpg) · [再次拨杆](../../media/create/drivebackclick.jpg) | 实际姿态约 50°，5 个控制段，两次均命中局部 (20, 2, 2)。输出回到 16 RPM |
| [物品仓库](../../media/create/drivevaultspin.jpg) · [远景](../../media/create/drivefly.jpg) | 共享 60 槽可经两端访问，17 颗标记钻石 |
| [新进程重进](../../media/create/drivereload.jpg) · [仓库](../../media/create/driverevault.jpg) | 同一个世界与结构，未再次装机或投料，仍有全部动能方块、60 槽和 17 颗钻石 |

[日志](../logs/flex-shafts-results.txt)中有两次保存、124 + 7 组绘制采样。两次启停均未出现乘员位置纠正。首轮弯曲有九次短暂停顿，最长四个姿态版本。在一次另行加压的早期复测中，乘员停在侧壁旁时结构一度停在 2.31°。这轮正常复测只验证传动链和读档，不能据此认定卡顿已经解决。

## 复现及失败条件

沿用[集成客户端的命令](flex-create-showcase.md#独立复现)，两次输入文件分别改用 [flex-shafts.txt](../logs/flex-shafts.txt) 和 [flex-shafts-reopen.txt](../logs/flex-shafts-reopen.txt)。保存后运行下面的校验。第一次实测在 `shot driverig` 后等待录制开始再续写其余命令。连续自动运行时，初始静止帧数可以不同。

```sh
python3 tools/check_flex_shaft.py create-install.log create-reopen.log
python3 tools/check_flex_shaft.py docs/flex-shafts-results.txt
```

校验失败包括新建了另一个世界、重复发货、缺失保存、服务器拒绝操作、出现纠正、缺少整轴或半轴、两端转速与换向次数不一致，以及同一材料版本下相位变化不符合真实转速。软件渲染环境报告 GLSL 4.60 不可用，仍实际完成了上述帧与截图。此试件只覆盖未发布的集成服务器，GUI、远端同步、任意机械装配和普通玩家版均未接入这层绘制。
