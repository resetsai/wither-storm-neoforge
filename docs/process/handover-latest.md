# 最近一次交接

- 分支：`cursor/fix-opentunnel-flake-91b6`
- 基线：`main` 的 `c69bf29`
- 路线图：无玩法编号。本次只修 GameTest 夹具。关联记录见 Issue #3 与 [flex-storm-tunnel.md](../flex-storm-tunnel.md)。

## 本任务

修复 `StormTunnelTests.openTunnel` 在 CI 柔性 GameTest 上的偶发失败。不改玩法代码，不放宽 R-0.8 偏轴阈值，不删测试。

## 已完成

- 根因：强制加载后固定等 30 刻，探测所需区块尚未全部进入实体刻。未 ticking 的环格被报成 `Occupied tunnel`；偏轴走廊未 ticking 时被报成 `Off-axis clearance rejected`
- 本地把等待改成 1 刻或 8 刻后稳定复现：`STORM_TUNNEL_OCCUPIED not ticking BlockPos{x=64592, y=224, z=134}`
- 测试改为等探测区块进入实体刻、装配后等 plot 就绪。失败时只拆除本测试创建的子关卡、环格和强制票
- 质量手册第 6 节离线检查、`./gradlew build`、`./gradlew -Pflex verifySableRelease build`、`./gradlew -PsableLab runGameTestServer`（12/12）已通过
- 本地连续 10 次新鲜世界柔性 GameTest 均为 `All 358 required tests passed`；复用上一场世界再跑一场仍是 358
- 已 rebase 到 `main` 的 `c69bf29`
- 第一次 push CI [52537042953](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52537042953) 全量 358 通过，夹具 `wait=156`，接近当时上限 160。已把等待上限提到 200，超时提到 280
- rebase 前 `14a40ad`（现 `3b22743`）的 push CI [52539509478](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52539509478) 与 pull_request CI [52539518285](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52539518285) 均为 `All 358 required tests passed`
- 按评审去掉开场无条件清场，残留改为先打印再失败；`sample()` 抛出 `AssertionError` 时也会拆除夹具
- 去掉无条件清场后，本机连续 10 次新鲜世界全量均为 `All 358 required tests passed`；夹具等待 tick 为 63、55、54、53、68、54、50、54、49、62。复用上一场世界再跑一场 `wait=59`，仍是 358

## 未验证

- 真实客户端、专用服真人、双人
- 当前头提交的自托管 push 与 pull_request CI

## 回退

还原本分支相对 `c69bf29` 的提交即可。

## 下一项

先请用户拍板 `docs/process/open-questions.md` 里会挡住近期任务的问题。未挡住的第一波见 `docs/process/next-tasks/00-index.md`。M6.3 仍缺持续吸引后的优先修补、多处战损和原体维证据。
