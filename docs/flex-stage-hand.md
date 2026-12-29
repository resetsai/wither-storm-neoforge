# 整模与活动工坊的空手抓取（已停用）

[决策 013](decisions/0013-ring-lifecycle-and-no-hand-grab.md)已停用“空手抓一块放身上带走并放回”。创造模式对准飞行格按右键不再把材料记入玩家手持。决策 006 的其余条款仍有效：普通物品受气流影响，原版拾取、钓回和漏斗收纳仍然生效。

## 当前行为

- `StormStage.hand(world)` 仍返回同一整模的 `StageHand`，供旧协议读取。停止播放时关闭新动作。
- `CarryNet` 仍复核在线玩家、序号、时效和手持互斥。抓取意图到达后，`StageSupply.intercept` 与 `StormIntake.intercept` 返回 false，材料留在原流。
- 旧档中已经抓住的材料仍可按原放回规则交付，以免丢失。新的抓取请求一律拒绝。
- 客户端预览、遮挡和距离检查不再构成一次成功抓取。

## 复测

`CarryTests.catchAndReturn`、`CarryContendTests.interceptContend`、`CarryStageTests` 与 `StageSupplyTests` 现断言抓取被拒绝，材料仍留在飞行或环流中。`RingLifecycleTests.ringHandGrabDisabled` 使用槽位 600。这些用例不覆盖真实双端网络时序，也不覆盖第二期击落。
