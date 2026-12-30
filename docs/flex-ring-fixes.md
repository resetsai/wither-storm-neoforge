# 环流四项缺陷修补

本文记录第三期之后复现并修补的四项环流问题。它接续[环流第三期](flex-ring-phase3.md)，不是实机画面定参，也不是 Sodium/Iris 验收。

## 当前结论

1. **中间层有真实来源。** `RingDisk.layer` 仍让残骸偏内两层、吸引块偏外两层，但两类来源都会按较小权重落到第 3 层。`ringMiddleLayerHasSources` 在 128 个样本里看到残骸中间层 29、吸引块中间层 20，且内外偏好仍在。
2. **各层跟随偏移走权威包。** `FlowPacket` 在滞后非零时于包尾追加 `0xA6` 和五层偏移。空闲且滞后为零时仍保持旧线格式。独立客户端改为采用包内偏移，不再靠本地 `followTick` 重算。`ringLagSurvivesRemoteDecode` 在清空本地状态后仍能还原外层偏移。
3. **缩小碎块的命中盒跟着视觉缩放。** `FlowPath.pick` / `FlowReplica.hit` 使用 `RingDisk.drawScale`。默认碎块缩放 0.55 时，旁边 0.08 格的射线不再命中。
4. **远距环流可见性。** 原版雾和用户视距都不改。环流方块单独关闭当前雾，并在需要时只拉长这些方块的远裁剪面。`RingTune.seeDistance` 默认 128，范围 64–4096。明细推送距离取微粒阈值与可见距离的较大值。`ringFogKeepsNearRingVisible` 核对 81 格方块不会被 48 格雾判为不可见。

## 夹具与未验证项

`RingFixTests` 四项均为几何或线格式对照，不改世界。本地 `./gradlew -Pflex -PsableLab runGameTestServer` 得到 `All 479 required tests passed`。全量仍以当次 CI 为准。

未验证：真实客户端正面镜头、独立专用服双端画面、Sodium/Iris 开包关包、1∶1 全尺寸环盘是否仍被用户视距裁掉。决策 010 仍禁止改天空、雾、天气和用户配置。

## 失败场次

- 修补前本地全量：`4 required tests failed`，分别是中间层空置、远端解码丢失滞后、缩小碎块仍被旁边射线打中、81 格方块被 48 格雾判隐。
- 第一次修补后本地全量：`2 required tests failed`。空闲脉冲读取把滞后标记 `0xA6` 当成脉冲；微粒距离夹具仍按旧的 96 格阈值站位。
- 第二次修补后本地全量：`1 required tests failed`，仅微粒距离夹具。观察者到环盘包围盒的距离仍小于新的 128 格可见距离。
- 第三次本地全量：`All 479 required tests passed`。
