# openTunnel 夹具等待实体刻

这篇只记录 `StormTunnelTests.openTunnel` 在柔性 GameTest 里的偶发失败。不改射线阈值，不改玩法代码。R-0.8 偏轴仍须放行，R-0.54 窄缝和 R 边缘仍须挡住。

## 失败条件

CI 专用服同一提交上，push 场次常常通过，PR 场次偶发失败。失败坐标是 GameTest 结构原点，隧道夹具固定在 `(64584,236,136)`。旧断言把未加载、未 ticking、落入子关卡和格子非空都写成 `Occupied tunnel`。

已核对的场次：

- [52516277385](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52516277385)：`Occupied tunnel`，失败发生在装配前，日志没有 `STORM_TUNNEL`
- [52513627305](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52513627305)：第一次探测中心射线已通过，随后 `Off-axis clearance rejected`

GameTest 使用超平坦、种子 0。失败场次的结构原点远离夹具，末地和主世界山地都解释不了 y=236 的占用。

## 根因

`TendrilTrace.loaded` 要求格子所在区块处于实体刻。`setChunkForced` 会把强制票加到实体刻等级，但票的传播和区块进入实体刻是异步的。原测试强制加载后固定等 30 刻，再检查环上格子，装配后立刻探测。

本地把等待改成 1 刻或 8 刻后，全量柔性 GameTest 稳定失败：

```text
STORM_TUNNEL_OCCUPIED not ticking BlockPos{x=64592, y=224, z=134}
opentunnel failed ... Occupied tunnel
```

当时 `AT` 自身已经 ticking，但环上 `x=64592` 所在区块 `4037` 仍是 cold。固定等 30 刻的诊断场次里，强制范围内仍有一批已加载却未进入实体刻的区块；再过 9 刻，部分 cold 区块才变成 ticking。中心射线走 `x=64584` 一带，偏轴射线走 `x≈64595.7` 并延伸到 `z=144`。环检查只覆盖 `z=134..138`。因此会出现两种旧症状：环上区块未 ticking 报 `Occupied tunnel`；环已就绪而偏轴走廊区块未 ticking 时，射线把未就绪格当成挡住，报 `Off-axis clearance rejected`。

本地新鲜世界连续 9 次全量 358 通过，说明 30 刻在较快的本机上经常刚好够，不能当成 CI 上的稳定条件。

## 修法

强制加载探测会用到的区块后，逐刻等到这些区块进入实体刻。先打印 `siteDetail`，再用 `logicalPose` 和 plot 包围盒检查夹具范围里的残留子关卡与非空格；发现残留就失败，不把别人的方块或子关卡清掉。装配后等到 plot 区块就绪再探测。失败路径只拆除本测试创建的子关卡、环上石头和强制票。偏轴阈值、窄缝和边缘断言保持原样。偏轴断言同时要求射线未停且 `block()==null`。

修复后一次全量日志：

```text
STORM_TUNNEL_SITE wait=54 ... leftovers=[]
STORM_TUNNEL_READY wait=1 loaded=3 missingHolders=0 ... position=(64,584.5 236.5 136.5)
STORM_TUNNEL at=(64584.5, 236.5, 136.5) axis=(0.0, 0.0, 1.0) beam=... stopped=false
STORM_TUNNEL at=(64589.56249998576, 235.83912658184363, 136.50000003525156) ...
All 358 required tests passed
```

本机连续 10 次新鲜世界全量均为 `All 358 required tests passed`。夹具等到实体刻的 tick 数为 53、70、47、54、63、62、58、59、60、79，全部超过原来的 30 刻。随后不删世界再跑一场，`wait=76`，仍是 358。

修复后第一次 push CI [52537042953](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52537042953) 全量 358 通过，但夹具等到实体刻用了 `wait=156`。当时等待上限是 160，余量只有 4 刻。因此把等待上限提到 200，并把测试超时提到 280，给装配、plot 就绪和运动探测留出余量。偏轴阈值不变。

上限调整后、rebase 前的提交 `14a40ad`（rebase 后对应 `3b22743`）：

- push [52539509478](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52539509478)：`wait=73`，两次探测姿态与历史通过场次一致，`All 358 required tests passed`
- pull_request [52539518285](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52539518285)：`wait=41`，同样 358 通过

当前基线是 `main` 的 `c69bf29`。按评审去掉无条件清场后，本机连续 10 次新鲜世界全量均为 `All 358 required tests passed`，夹具等待 tick 为 63、55、54、53、68、54、50、54、49、62，且每次 `leftoverReason=null`。不删世界再跑一场，`wait=59`，仍是 358。偏轴断言加上 `block()==null` 后这 11 场都通过。rebase 后的头提交自托管 CI 仍待跑完。

## 未验证

真实客户端、专用服真人、双人。rebase 后新头的自托管 push 与 pull_request 场次。
