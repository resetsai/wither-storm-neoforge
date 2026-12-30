# 环流第三期编码切片：波纹与可调参数

本文记录[环流设计](design/ring-mechanics-and-art.md)第七节第三期里可以先编码的部分。它接续[第二期](flex-ring-phase2.md)，不是实机画面定参，也不是 Sodium/Iris 或全尺寸性能验收。

## 当前结论

本体核实伤口、环流块被击落或爆炸波及时，`RingWave` 从受击方位发出有界地震波。内层先动，外层按 `LAYER_DELAY` 延后，竖直和径向位移在 `LIFE` 刻内衰减到零。粗外臂靠近环盘时，只给附近绕行块一个平滑拨浪；远处块保持原轨道。

`look==0` 且没有活动脉冲时，`FlowPacket` 字节与第二期旧包一致。活动脉冲只在包尾追加短标记。位移由刻和脉冲本地计算，不逐块发送向量。

`RingTune` 集中保存 `N_max`、各层半径与配额、颜色冷却、碎块化节奏、远距微粒阈值、倾角、进动和波幅。越界写入拒绝。默认值仍是第二期环盘，留给实机录像后再改。

## 夹具与未验证项

`RingPhase3Tests` 使用夹具槽位 630–649，本切片启用 12 项，基线为 463。几何测试不改世界。击落发波夹具复用工坊物料账本。`GameTestServer` 不能加载 `witherstorm:body_v1`，因此外臂扫过只在姿态就绪的整模路径上取样；夹具直接注入臂尖。真实客户端多视角、负责人拍板参数、Sodium/Iris 和全尺寸流量未做。

本地快速校验只跑离线护栏与构建。全量 GameTest 以当次 CI 的 `All N required tests passed` 为准。

## 失败场次

- 本分支前两次本地 `./gradlew -Pflex -PsableLab runGameTestServer` 都得到 `1 required tests failed`，仅 `ringlandingdropfallback`，日志 `Debit failed`。夹具源格下方留着上一场落地对照放下的火把，触手拆取把非空气邻格判为不可拆。测试改为开场清掉该火把，并在收尾移除。第三次本地全量得到 `All 463 required tests passed`。全量仍以当次 CI 为准。
