# 最近一次交接

- 分支：`cursor/fix-opentunnel-flake-91b6`
- 基线：`main` 的 `e1b006d`
- 路线图：无玩法编号。本次只修 GameTest 夹具。关联记录见 Issue #3 与 [flex-storm-tunnel.md](../flex-storm-tunnel.md)。

## 本任务

修复 `StormTunnelTests.openTunnel` 在 CI 柔性 GameTest 上的偶发失败。不改玩法代码，不放宽 R-0.8 偏轴阈值，不删测试。

## 已完成

- 根因：强制加载后固定等 30 刻，探测所需区块尚未全部进入实体刻。未 ticking 的环格被报成 `Occupied tunnel`；偏轴走廊未 ticking 时被报成 `Off-axis clearance rejected`
- 本地把等待改成 1 刻或 8 刻后稳定复现：`STORM_TUNNEL_OCCUPIED not ticking BlockPos{x=64592, y=224, z=134}`
- 测试改为等探测区块进入实体刻、清理夹具残留、装配后等 plot 就绪，失败时也拆除
- 质量手册第 6 节离线检查、`./gradlew build`、`./gradlew -Pflex verifySableRelease build`、`./gradlew -PsableLab runGameTestServer`（12/12）已通过
- 本地连续 10 次新鲜世界柔性 GameTest 均为 `All 358 required tests passed`；复用上一场世界再跑一场仍是 358

## 未验证

- 真实客户端、专用服真人、双人
- 本分支 GitHub CI 的 push 与 pull_request 场次，以 PR 页面为准

## 回退

还原本分支相对 `e1b006d` 的提交即可。

## 下一项

M6.3 仍缺持续吸引后的优先修补、多处战损和原体维证据。
