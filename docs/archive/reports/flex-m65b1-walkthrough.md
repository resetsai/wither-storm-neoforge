# M6.5b 第 1 条：1∶1 连续客户端往返走查验收报告

> **历史记录，适用旧版验收。** 本页所引日志含三次悬停，梯子库存仅减少 1 件。当前无悬停连续走查仍未通过，详见 [PR #49 中断分析与分轮日志](flex-m65b1-pr49.md)。

本文记录 **M6.5b 第 1 条**（同一玩家在 1∶1 原稿 `body_v1` 上连续完成“冷启动零区块 → 踏上运动触手 → 运动中脚下开孔失撑 → 补回方块重新承托 → 臂根挂梯上爬 → 跨臂根进入躯干 → 跳回主世界空气 → 远离释放零区块”）的完整客户端连续走查闭环证据。

## 验证环境与硬件边界声明

- **验证方式**：经服主明确批准，使用 GitHub Actions 无头云端客户端（`Xvfb + Mesa llvmpipe` 软件光栅，`1280×720×24`）作为 RTX 4070 客户端行为代理完成 M6.5b 第 1 条力学、接触、双端一致性、库存守恒与按需区块释放闭环。
- **诚实边界**：本次云端走查运行于软件光栅环境，**不代表也不宣称 RTX 4070 硬件实机帧率（FPS）**；RTX 4070 渲染性能基线以 [M6.5a 实机闭环文档](../../rendering/flex-exact-renderer.md) 为准。
- **CI 流水线**：[Run 52913997440](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52913997440)（commit `05cbd85e14c4800525e96148de5c5bae8158cbf0`）
  - `build`：通过（`1m19s`，含离线门禁、发布包零开发类泄漏检查）
  - `Dedicated GameTests`：通过（`4m20s`，12 项基础 + 374 项 flex 全绿）
  - `Headless Cloud Client (Xvfb + Mesa llvmpipe)`：通过（`3m19s`）
- **走查配方**：`tools/recipes/storm-m65b1-walkthrough.txt`
- **机器校验器**：`tools/check_m65b1_walkthrough.py --negatives docs/archive/logs/flex-m65b1-walkthrough-results.txt`
- **归档日志**：[flex-m65b1-walkthrough-results.txt](../logs/flex-m65b1-walkthrough-results.txt)

## 生产代码闭环项

1. **1∶1 本体梯子攀爬**：`StormFloor.ladder` 接入 `FlexBodies.ladder` 与 `Climbing` mixin（`onClimbable`），使玩家在 1∶1 动态变形体上的原生梯子格获得真实攀爬判定与斜墙滑动。
2. **跨臂根连续接缝观察票据顺延**：`StormLandingLease.Watch` 记录当前锚点属主组并通过 `StormRig.joinedMask` 放行连续臂根/触手根接缝，同时保持 `24/6` 格距离限制、原列集合、`1200` 刻时限与侧颌铰链硬拒绝。
3. **服务端 GameTest 门禁**：补齐 1∶1 梯子攀爬、跨臂根租约顺延、侧颌铰链拒绝及运动中开孔/补回/跳离空气测试（flex 套件 **374/374** 全通过）。

## 八阶段连续走查实测结果

同一玩家 UUID `380df991-f603-344c-a090-369bad2a924a` 全程未发生跨维传送、实体复制或隐形踏板掩盖，圆石库存全程守恒为 `5`，梯子库存由 `8` 真实扣减为 `7`：

| 阶段 | 日志标签 | 核心实测指标 | 结果 |
| :--- | :--- | :--- | :---: |
| 1. 冷启动基线 | `M65B1_INIT` | `bodyChunks=0 force=0 invCobble=5 invLadder=8` | ✓ |
| 2. 踏上运动触手 | `M65B1_TENTACLE` | `mode=LIVE group=4 supported=true clientMatch=true bodyChunks=576 site=-115, -601, 237`（落地 `ground=true`，脚底与 `anchorTop` 高度差 `0.0096` 格） | ✓ |
| 3. 运动中脚下开孔 | `M65B1_HOLE` | `mode=LIVE dropped=true dropY=2.6946`（`STORM_SCAR_SYNC revision=1 holes=1`） | ✓ |
| 4. 补回方块重承托 | `M65B1_REFILL` | `mode=LIVE supported=true clientMatch=true`（`STORM_SCAR_SYNC revision=2 holes=0`） | ✓ |
| 5. 臂根挂梯上爬 | `M65B1_LADDER` | `mode=LIVE ladder=true onClimbable=true climbY=8.0095 invLadder=7` | ✓ |
| 6. 跨臂根进躯干 | `M65B1_TORSO` | `mode=LIVE group=0 supported=true clientMatch=true invLadder=7` | ✓ |
| 7. 跳离回主世界空气 | `M65B1_JUMPOFF` | `supported=false ladder=false onClimbable=false` | ✓ |
| 8. 远离释放零残留 | `M65B1_RELEASE` | `bodyChunks=0 force=0 invCobble=5 invLadder=7` | ✓ |

## 离线门禁与 11 项反证测试

`tools/check_m65b1_walkthrough.py --negatives` 已接入 `tools/ci_run.py` 的 `BASE_OFFLINE_COMMANDS`，每次构建离线复验归档日志并执行 11 项定向篡改反证（破坏双端一致性、篡改属主组 `4→0`/`0→4`、伪造开孔下落不足 `0.10`、伪造补回失撑、关闭 `onClimbable`、伪造攀爬位移不足 `0.02`、篡改玩家 UUID、残留跳离承托、残留释放区块 `bodyChunks=2`、破坏圆石库存守恒），实测输出：

```text
PASS M65B1_WALKTHROUGH uuid=380df991-f603-344c-a090-369bad2a924a chunks=0->576->0 dropY=2.6946 climbY=8.0095 group=4->0 invCobble=5 invLadder=8->7
PASS M65B1_NEGATIVES rejected=11
```

## 云端无头客户端实拍截图（Xvfb + Mesa llvmpipe）

以下 4 张实拍截图来自 [Run 52913997440](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52913997440)（`1280×720`，软件光栅行为代理，不代表 RTX 4070 实机画质与帧率）：

1. 踏上运动触手承托：![踏上运动触手](../../media/m65b1/m65b1-01-tentacle.jpg)
2. 运动中脚下开孔后补回重新承托：![补回重新承托](../../media/m65b1/m65b1-02-refill.jpg)
3. 臂根挂梯上爬并跨接缝进入躯干：![挂梯进入躯干](../../media/m65b1/m65b1-03-ladder-torso.jpg)
4. 跳回主世界空气并远离释放零区块：![跳离释放零区块](../../media/m65b1/m65b1-04-released.jpg)
