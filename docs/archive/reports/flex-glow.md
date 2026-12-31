# 在移动的长臂上装双箱、门和活塞

[脚本](../logs/flex-glow.txt) · [实机记录](../logs/flex-glow-results.txt) · [对照测试](../logs/flex-mechanisms-fixed.txt) · [长臂与命令](flex-arm.md)

Minecraft 1.21.1、NeoForge 21.1.269、Sable 2.0.7、JDK 21。把脚本复制到 `run/flex-showcase/director.txt` 后用 `./gradlew -Pflex -Pshowcase runClient` 启动。专用的开发客户端加载新世界。以下是一轮连续的单人集成服测试，结构 UUID 为 `e58f2d99-e8b4-4215-8652-fcfc9b3cc0ee`。当次使用第二版外壳、三段物理控制。射线、交互和合成容器走普通游戏路径。脚本负责准备材料和货物、调整视角、设置测试站位及按键。现版材料和控制点数已更新，勿要求后续帧号或画面逐像素相同。

## 先试支撑

| 日间直臂 | 弯曲 | 夜间 |
| --- | --- | --- |
| ![直臂](../../media/glow/glowrest.jpg) | ![弯臂](../../media/glow/glowbend.jpg) | ![夜景](../../media/glow/glowmoon.jpg) |

989 格长臂展开并伸至 112%，回缩后同一组五颗绿宝石抬高 6.749 格。87 次客户端取样均为 `match=true count=5 gap=0.0 contact=true`。松开后生存玩家进入叉尖，按住前进。步行途中不传送。重复[上轮出现三次纠正的路线](../logs/flex-shell-results.txt)，本次纠正为零。X=103.535 的一个观测点原版 `ground=false`，当时脚底仍在 Y=118.999，接下来的取样已恢复。夹取、行走及登顶分段使用不同的运动指令。

| 夹持 | 抬升 | 进入步道 | 机房 | 登顶 |
| --- | --- | --- | --- | --- |
| ![槽底](../../media/glow/bloomhold.jpg) | ![高点](../../media/glow/bloomraised.jpg) | ![步道](../../media/glow/glowwalkrib.jpg) | ![室内](../../media/glow/glowwalkmid.jpg) | ![登顶](../../media/glow/glowwalkladder.jpg) |
## 再装机械

- 在局部 (3,1,3) 和 (4,1,3) 依次放普通箱子，数量 2 → 1 → 0。这两格刚好跨工作区区块边缘。在 ±8° 摆动中打开六排菜单。测试命令分别向两半装入 3 颗钻石和 5 个金锭，玩家连续两次快捷转移，实查背包和两半数量。
- 在局部 (7,1,2) 放一扇橡木门。手上有钻石时第一次未打开。空手点击下半打开、上半关闭。钻石斧挖破上半，两个半门都消失，掉落一件，工具消耗一点耐久。
- 在局部 (6,1,2) 放向东的黏性活塞、(7,1,2) 放石头。第一次把拉杆放在活塞顶上，伸出时拉杆失去支撑并掉落，石头留在前方。该轮未验证被动掉落物返回主世界。第二次另发一个拉杆，装在活塞后方 (5,1,2) 的地面。静止推出、拉回，再以 ±8° 摆动重复。通过两次带条件的工作区查询核对伸出和缩回。载荷到 X=8，随后回到 X=7，原位 X=8 变为空气。中途从侧面瞄准拉杆时被活塞挡住，操作未生效，回到有视线的位置再次点击成功。
- 长臂的运动分段比小机房更长。以上双箱、活塞只证明长臂上真实建造与跨区块邻接。跨物理分界的活塞和[原版结构匹配](flex-pattern.md)另用小机房测量。

| 单箱 | 合并 | 两半装货 | 玩家取货 |
| --- | --- | --- | --- |
| ![单箱](../../media/glow/realpairone.jpg) | ![合并](../../media/glow/realpairboth.jpg) | ![两半装货](../../media/glow/realpairload.jpg) | ![玩家取货](../../media/glow/realpairempty.jpg) |

| 放门 | 开门 | 关门 | 拆除后 |
| --- | --- | --- | --- |
| ![放门](../../media/glow/realdoorclosed.jpg) | ![开门](../../media/glow/realdooractive.jpg) | ![关门](../../media/glow/realdoorclose.jpg) | ![拆除后](../../media/glow/realdoorgone.jpg) |

| 朝向 | 后方地面供电 | 伸出 | 拉回 |
| --- | --- | --- | --- |
| ![朝向](../../media/glow/realpiston.jpg) | ![后方地面供电](../../media/glow/realgroundlever.jpg) | ![伸出](../../media/glow/activestroke.jpg) | ![拉回](../../media/glow/retractedstroke.jpg) |
