# 环流第三期编码切片：波纹与可调参数

本文记录[环流设计](design/ring-mechanics-and-art.md)第七节第三期里可以先编码的部分。它接续[第二期](flex-ring-phase2.md)，不是实机画面定参，也不是 Sodium/Iris 或全尺寸性能验收。

## 当前结论

本体核实伤口、环流块被击落或爆炸波及时，`RingWave` 从受击方位发出有界地震波。内层先动，外层按 `LAYER_DELAY` 延后，竖直和径向位移在 `LIFE` 刻内衰减到零。粗外臂靠近环盘时，只给附近绕行块一个平滑拨浪；远处块保持原轨道。

`look==0` 且没有活动脉冲时，`FlowPacket` 字节与第二期旧包一致。地震波在 `LIFE + 4 × LAYER_DELAY` 之后清回空闲。臂尖只按它到绕行块 `RingDisk.position` 的距离是否小于 `RingWave.reach` 来判定；先看外臂 2–3，不按到盘心的距离挑选。进入拨浪半径后才把臂尖写入脉冲，离开后立刻清掉。活动脉冲只在包尾追加短标记。位移由刻和脉冲本地计算，不逐块发送向量。拨浪在 4 刻内升起，`wakeAmp` 上限收到 0.20。

`RingTune` 集中保存 `N_max`、各层半径与配额、颜色冷却、碎块化节奏、远距微粒阈值、倾角、进动和波幅。配额权重会改 `RingDisk` 在同来源两层之间的分配，残骸仍偏内层、吸引块仍偏外层。远距微粒阈值会改 `FlowBroadcast` 的明细推送距离。`tilt`、`precess`、`radial`、`wakeAmp` 和 `waveAmp` 写入还要核对 `R=4096` 的步长，加上拨浪升起和单刻地震波变化后仍须严格小于 1。越界或超步长的写入拒绝。默认值仍是第二期环盘，留给实机录像后再改。外臂不在拨浪半径内时，才改用其他已进入半径的臂尖；同一次扫过只写一次脉冲，避免把 `wakeBorn` 清掉。

## 夹具与未验证项

`RingPhase3Tests` 使用夹具槽位 630–649，本切片启用 17 项，基线为 468。几何测试不改世界。击落发波夹具复用工坊物料账本。`GameTestServer` 不能加载 `witherstorm:body_v1`，因此外臂扫过只在姿态就绪的整模路径上取样；夹具直接注入臂尖。真实客户端多视角、负责人拍板参数、Sodium/Iris 和全尺寸流量未做。

本地快速校验只跑离线护栏与构建。全量 GameTest 以当次 CI 的 `All N required tests passed` 为准。

## 失败场次

- 本分支前两次本地 `./gradlew -Pflex -PsableLab runGameTestServer` 都得到 `1 required tests failed`，仅 `ringlandingdropfallback`，日志 `Debit failed`。夹具源格下方留着上一场落地对照放下的火把，触手拆取把非空气邻格判为不可拆。测试改为开场清掉该火把，并在收尾移除。第三次本地全量得到 `All 463 required tests passed`。全量仍以当次 CI 为准。
- 独立审查指出：过期地震波和过宽的外臂判定会让空闲包带上波纹尾；配额和远距阈值没有接入生产路径；`wakeAmp=0.35` 可能让全尺寸步长超过 1。
- 修正后第一次本地全量得到 `1 required tests failed`，仅 `ringwakeleavesfarorbit`，日志 `Wake moved a far orbit block`。夹具在远块尚未入轨时，把入轨位置和环上静位置相比。改为等两块都入轨后再比。随后本地 `./gradlew -Pflex -PsableLab runGameTestServer` 得到 `All 468 required tests passed`。
- 再审查指出：`sweepRing` 按到盘心的距离挑选内腔触手，外臂扫过环带时挂不上拨浪；`tilt(28°)`、`precess(2000)` 和 `radial(4, 1.8)` 仍被接受，但 `R=4096` 步长分别约为 1.43、4.62 和 1.02。`ringSweepRequiresNearbyBlock` 改为直接扫远处臂尖。`ringWakeAmpKeepsFullScaleStep` 改为在 `R=4096` 上核对拒绝和步长。
- CI `52653975584` 与 `52653981917` 在 `f7405be` 上均得到 `All 468 required tests passed`，没有测试失败。
- 本次修正后本地 `./gradlew -Pflex -PsableLab runGameTestServer` 得到 `All 468 required tests passed`。`FLEX_RING3 wakeAmpStep=0.7881008731660865 scale=4096`。全量仍以当次 CI 为准。
- CI `52655551980` 与 `52655558595` 在 `1e7d78b` 上均得到 `All 468 required tests passed`。
- 终审指出：外臂未入半径时先 `sweep(null)` 会清掉 `wakeBorn`，备用臂尖的拨浪升不过 1/4；`fullScaleSafe()` 没计入地震波单刻步长，`waveAmp` 写入也没走这项检查。`tilt(18.5°)` 加上默认波幅和拨浪后，`R=4096` 步长会超过 1。
- 本次修正后本地 `./gradlew -Pflex -PsableLab runGameTestServer` 得到 `All 468 required tests passed`。全量仍以当次 CI 为准。
