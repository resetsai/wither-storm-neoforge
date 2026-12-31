# M4.2 · 形变表面的采掘反馈

按住攻击键并保持瞄准。裂纹与选中的材料一起运动。松手、打开界面、视线被挡、原格材料变化或者移开准星都会取消本次长按。重新瞄准后需要松开再按，这样移除一层材料时不会自动挖到后面的地形。

## 进度来自服务端

[输入](../../../src/flex/java/io/github/resetsai/witherstorm/flex/FlexInput.java)只发送瞄准和操作意图。[采掘会话](../../../src/flex/java/io/github/resetsai/witherstorm/flex/Interactions.java)按实际连接分别保存手持工具、原格、材料和进度。每个有效服务端刻最多结算一次原版 `getDestroyProgress`，丢失的输入不会补进度。客户端不能指定采掘速度、裂纹阶段或掉落。

- 视线、权限、有效距离、手持物和材料都要匹配。阶段反馈需通过目标格的 `VolumeActionEvent.BREAK` 授权，最终采集还要通过原有方块破坏、相邻格和工具检查。看到裂纹不保证一定能收获。
- 同一格多人采掘时分别计时，显示其中最高阶段，不累加进度。一人松手后，剩余玩家仍按自己的工具继续。不同格可以同时显示。完成、拒绝、遮挡或断线会清除相关进度。超过八个服务端刻未收到有效采掘意图也会清除。休眠和卸载不保存断点。
- 服务端在姿态帧之后发布本帧的局部坐标与 0–9 号阶段。没有活动格时不发采掘包。仅向仍在主世界、距锚点不超过 128 格且连接有效的观察者发送。包内没有玩家标识、工作区实际地址或物品数据。

## 协议和渲染

[FlexModule](../../../src/flex/java/io/github/resetsai/witherstorm/flex/FlexModule.java) 通过 `RegisterPayloadHandlersEvent` 注册单向客户端包 [witherstorm:flex_mining](../../../src/flex/java/io/github/resetsai/witherstorm/flex/MiningPacket.java)，协议版本 `flex_mining1`。这是新增的必需通道，联机两端都需更新。原有动作包和姿态包格式未改。接收时检查客户端主世界、结构 UUID、姿态版本、材料版本和每个目标格。缓存仅绑定该帧的 `Replica` 实例。下一姿态帧没有对应采掘包时立即不显示旧裂纹，若连姿态帧也停发，缓存最多保留八个未暂停的客户端刻。断线后清空。

[渲染器](../../../src/flex/java/io/github/resetsai/witherstorm/flex/FlexRenderer.java) 在方块与箱子材质绘制后调用 [MiningOverlay](../../../src/flex/java/io/github/resetsai/witherstorm/flex/MiningOverlay.java)。它按来源格筛选相同的模型三角形，复用已经插值、变形并减去相机位置的顶点。贴图方向和 UV 由变形前的局部面确定。这样裂纹随材料弯曲，薄片和箱体沿原模型表面绘制。阶段材质使用游戏本地的 `ModelBakery.DESTROY_TYPES`，工程未导出或打包原版贴图。

## 复现

[MiningFeedbackTests](../../../src/flexTests/java/io/github/resetsai/witherstorm/flex/MiningFeedbackTests.java) 在独立 GameTestServer 使用夹具 67、测试末地和两位模拟生存玩家。固定姿态下核对不同工具的最高进度、松手、换工具、独立采掘两格、主世界遮挡、箱子目标、无输入超时、权限拒绝和材料替换。转弯时核对进度公式和十个阶段，要求仅成功一次且工具只磨损一次。还验证包序列化、非法阶段、结构和版本错配、观察范围及休眠清理。

使用 Minecraft 1.21.1、NeoForge 21.1.269、Sable 2.0.7 和 JDK 21。在[铁轨试验](flex-rails.md)独立副本中加入本页代码和测试，执行 `./gradlew --offline -Pflex -PsableLab runGameTestServer -x downloadAssets --max-workers=2`。

```text
MINING_OK stages=10 players=2 release=ok occlusion=ok timeouts=ok stateChange=ok permission=ok once=1 pose=turn
All 13 required tests passed :)
```

这次服务端试验检查了实际计算、包内容和投递条件。模拟连接没有执行真实双客户端传输或 GPU 绘制。镂空材质、资源包透明像素、着色器混合和高延迟联机的视觉效果仍需客户端核验。

## 活动表面上的生存采掘

一次集成服实测中，玩家在行波步行测试卡住后重新就位，在机房用木镐挖局部 `(8,2,5)` 的深板岩砖。摆幅 8°。第一次中途松开，第二次持续到挖通。实测[服务端摘录](../logs/flex-chip-results.txt)中只产生一份掉落，木镐损耗一次。使用预先准备的两块砖补墙，库存剩一块。这次没有拾取原掉落。[单独复验步骤](../logs/flex-chip.txt)省去此前的行波场景，按游戏刻等待，动画时序可能随帧率改变。

| 第一次长按 | 松开后 | 第二次挖通 |
| --- | --- | --- |
| ![裂纹](../../media/mine/chipdark.jpg) | ![取消](../../media/mine/chipclear.jpg) | ![破碎](../../media/mine/chip48.jpg) |

[破口与掉落](../../media/mine/chiphole.jpg) · [补墙后](../../media/mine/chipback.jpg)
