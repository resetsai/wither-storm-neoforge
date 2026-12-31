# 三头与长臂如何避免一眼看出循环

本文是 #1 待机评审的设计依据。公开来源只用于理解开发方法。我们没有获取第三方动画、动捕、程序或模型来复现表演。下文的分工和数值是本工程的候选方案，具体启用范围应以 `StormHeads`、`StormScore` 和对应测试为准。

## 一手资料与适用范围

| 已读的公开材料 | 原作者讨论的问题 | 可以怎样用，哪些结论不能直接照搬 |
|---|---|---|
| [Guerrilla 团队谈《地平线 西之绝境》的机械设计](https://blog.playstation.com/2021/11/08/rebuilding-the-awe-inspiring-machines-of-horizon-forbidden-west/)，见 *Expanding the machine catalog*、*New and dangerous foes* | 角色先有环境职责，再由巡查、采集、示警、进攻呈现可读的行为。文中提到发声有状态差异，也举了低头挖掘产生尘埃的例子。 | 即使没有战斗，玩家也能判断它正看向何处、处于什么状态。可以用头颈转向和重心表现意图。文中没有给三头动作算法或精确时长。待机不应凭空产生开采或音效。 |
| [Guerrilla 的 David Speck 谈 Waterwing](https://www.guerrilla-games.com/read/building-the-ai-behaviors-for-flying-and-swimming-machines-for-horizon-forbidden-west)，仅核对 *Description*、*Key Takeaways* | 同一台机械面对空中和水下的目标，组合移动、导航与近战等能力，其他机械也共享其中多项组件。 | 姿态、观察意图和实际攻击分开求值。不据此宣称已实现相同 AI 或环境适应。 |
| [Ubisoft Montréal 的 Simon Clavet 在 GDC 的 Motion Matching 分享](https://www.gdcvault.com/play/1022985/Motion-Matching-and-The-Road)，只读公开 *Overview* | 从真实动作库同时匹配当前姿态与未来计划，用短过渡接上。攻击类型、防御姿态等逻辑信息单独标注。 | 我们可以比较几个候选动作的入口姿态、角速度以及朝向，无需建立动捕数据库。这个做法并非已接入 Motion Matching。 |
| [Disney Research 的 Realistic and Interactive Robot Gaze](https://la.disneyresearch.com/publication/realistic-and-interactive-robot-gaze/)，见公开摘要 | 由显著刺激选择注意对象，考虑对旧刺激的习惯化、扫视和不同机构的运动响应速度。 | 这是实体机器人研究。可借鉴“先察觉、后跟随”和同方向反复出现时减弱反应的原则。眼轴受原稿方块朝向约束，不用独立眼球动画或虚构视线。 |
| [Epic 的 UE 5.5 随机序列节点](https://dev.epicgames.com/documentation/en-us/unreal-engine/API/Runtime/AnimGraphRuntime/AnimNodes/FAnimNode_RandomPlayer?application_version=5.5)，见 `bShuffleMode` | 在最大循环数约束下先轮过各序列，再重复使用。 | 可把有限的观察意图按段洗牌，外加跨轮首尾去重。后者需要我们自己验证。洗牌本身不能消除每次间隔相等造成的机械感。 |
| [Epic 的姿态混合节点](https://dev.epicgames.com/documentation/en-us/unreal-engine/animation-blueprint-blend-nodes-in-unreal-engine)，见 *Apply Additive*、*Layered blend per bone*、*Inertialization* | 分区叠加，保留姿态运动信息来消退过渡误差。允许在移动中打断，连续重入会损害质量，旧动作的通知可能不再触发。 | 呼吸、视线与次级运动分层。受伤时保留位姿和有界速度，立即撤销旧动作权限。游戏结算不能依赖旧动画的收尾回调。 |
| [Epic 的 AnimDynamics](https://dev.epicgames.com/documentation/en-us/unreal-engine/animation-blueprint-animdynamics-in-unreal-engine)，见 *Overview*、*Chains* | 用惯性近似配合角度、位置与平面约束。链式仿真需要更多迭代，重叠约束可能诱发抖动。 | 长臂可以用沿弧长传播的受限延迟，保留自主活动。运动近似不能替代真实方块碰撞与角点检查。 |

## 对本稿的建议

1. **先给一次停顿安排理由。** 将远望、低扫、向侧面复查、交接视线、暂时收颚作为候选意图。中头通常带路，侧头一次只留一个明显的关注动作。交接可让前一头先松开，新领头再看过去。长时间盯住一点后，另一种意图应更有机会接替。没有真实任务时只表演观察，不创造攻击对象。
2. **不要用每刻随机量扰动眼轴。** 从同步时钟、固定种子和大段序号得到可复查的意图顺序、时长和次序。相邻两段的出入口要相容，避免跨轮重复第一个意图。可以让一次停留很短，下一次维持更久，再做小幅回看。重连后按同一时钟定位。不要依赖客户端每帧累加或每个观察者自己的随机数。
3. **留出相对静止的区域。** 主头先转，躯干后移重心，靠近视线的肩根略跟随，运动再往梢部传播。其余臂保有不等幅的漂移和恢复。各自都有活动，并不意味着每条臂都要同时完成大扫动。头颈转向只调整一次真实朝向，眼面、光线、首碰沿用同一帧。
4. **打断时分别处理姿态与权限。** 受伤可以在未回中时介入。给定入口角度与角速度，逐步消退姿态差，限制叠加后加速度，确保有界收敛。不能因残余惯性重放发射。已授权牵引的瞄准窗口要压低影响当眼轴线的待机扰动。

## 验收建议

- 固定输入分别采 10 分钟、30 分钟，另在不同起点重连。记录各头注视方向、主导者、颚角、变化速度、停留时长、同向时长以及主体与梢端相对延迟。比较 3–120 秒各滞后下的联合姿态差和速度相关性。平静时少量重复合理，若同一间隔反复回到几乎相同的方向、颚角与速度，就要找共同的周期来源。
- 逐个检查意图接缝、姿态冻结、受伤打断、重入和恢复。报告峰值角速度和角加速度，不只报平均摆幅。核对共点、牙面余量、真实光轴误差和撤权后的结算次数。
- 从地面、正面和侧面分别录一段不中断实拍。先看剪影能否理解哪一头正在观察，再检查触手滞后和焦点转移。屏幕上的重叠需要区分真实几何相交与近景光线覆盖远景投影，不能为某个机位随意熄灯。
