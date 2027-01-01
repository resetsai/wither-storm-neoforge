# R2 · 零 `/ringv3 seed` 1∶1 真实地形牵引实流实拍归档

本报告记录 **R2（真实地形供料与环容动态驱动）** 在脱离 `/ringv3 seed` 后的 1∶1 `M6.5a EXACT` 实机实流闭环证据，与 [PR #64](https://github.com/resetsai/wither-storm-neoforge/pull/64)（`R2-A`）及 [PR #65](https://github.com/resetsai/wither-storm-neoforge/pull/65)（`R2-B`，`main @ b7f1a53`，Base `12/12` + Flex `405/405`）共同构成 R2 完整验收闭环。

## 一、运行基线与可复现证据

| 项目 | 数值 / 链接 |
| --- | --- |
| 实拍分支与提交 | `feat/r2-real-terrain-live-capture` @ `e7d81c9`（基于 `main @ b7f1a53`） |
| 云端无头客户端实拍 Run | [GitHub Actions Run #53105086159](https://github.com/resetsai/wither-storm-neoforge/actions/runs/53105086159)（`Headless Cloud Client`，3m11s `success`） |
| 渲染管线 | `-Pdetail=EXACT`（`pages=10153`, `units=44,712,048`, `compute=true`, `cull=true`, Mesa `llvmpipe` 1280×720） |
| 实拍剧本 | [`tools/recipes/ring-r2-real-terrain-1to1.txt`](../../../tools/recipes/ring-r2-real-terrain-1to1.txt)（全程零 `/ringv3 seed`） |
| 机械校验探针 | [`tools/check_r2_real_terrain.py`](../../../tools/check_r2_real_terrain.py) |
| 1∶1 舞台与目标区 | `origin=(80, 660, 160)`, `divisor=1`, `mode=LIVE`；目标片层 `x=61..63, y=246..248, z=1252`（中心 `62, 247, 1252`） |

## 二、机械校验结果（零 seed + 27/27 实收守恒 `delta=0`）

对云端实拍产物 `cloud-client-53105086159` 执行 `python3 tools/check_r2_real_terrain.py cloud-client.log --shots out/cloud-client`，全项通过：

| 波次 | 真实地形材料 | 授权命令与负载 | 实收格数 | 环流格数 | 手持 / 放回 | 中心格末位起离 | 守恒差 `delta` |
| --- | --- | --- | ---: | ---: | ---: | --- | ---: |
| `WAVE1_OAK` | `minecraft:oak_log`（3×3） | `/flex storm lift 1 62 247 1252 2`（36/81） | 9 | 9 | 0 / 0 | 是（`62, 247, 1252`） | `0` |
| `WAVE2_COBBLE` | `minecraft:cobblestone`（3×3） | `/flex storm lift 1 62 247 1252 2`（54/81） | 9（累计 18） | 18 | 0 / 0 | 是（`62, 247, 1252`） | `0` |
| `WAVE3_DIRT` | `minecraft:dirt`（3×3） | `/flex storm lift 1 62 247 1252 2`（18/81） | 9（累计 27） | 27 | 0 / 0 | 是（`62, 247, 1252`） | `0` |

- **零合成种子核验**：`cloud-client.log` 中无任何 `/ringv3` 指令调用，无 `DEMO_STAGE` UUID（`3b0f5b4a-9b90-4a8e-a12c-7e83a159f001`），全部 27 条 `FLEX_TENDRIL_HELD` 与 27 条 `STORM_SUPPLY receipt=... accepted=true` 逐一匹配且零 `accepted=false`、零 `FLEX_TENDRIL_PAUSE`。
- **端到端守恒覆盖**：敲落防复吸（60–100 刻）、超限主动驱逐与双桶入仓、以及冷重载 `delta=0` 由 `main` 上已合入的 `RealTerrainRingFeedTests`（`r2bEndToEnd`、`r2bThrottle`、`r2bFullScale`）与 `RingCapacityBroadcastTests`（9 项）在全量 Flex `405/405` Dedicated GameTests 中持续锁死。

## 三、1∶1 `EXACT` 实拍静帧归档

| 帧名 | 阶段说明 | 静帧 |
| --- | --- | --- |
| `R2_01_SiteReady` | 1∶1 舞台就绪与第一波 `oak_log` 3×3 实景片层 | ![R2_01_SiteReady](../../media/ring-r2/R2_01_SiteReady.jpg) |
| `R2_02_BeamPeel` | 中眼牵引光束全功率锁束，剥离第一波 `oak_log` 外圈方块 | ![R2_02_BeamPeel](../../media/ring-r2/R2_02_BeamPeel.jpg) |
| `R2_03_HelixRise` | 第一波 9 格 `oak_log` 全部起离并沿零翻滚拔地段升空 | ![R2_03_HelixRise](../../media/ring-r2/R2_03_HelixRise.jpg) |
| `R2_04_SecondWavePeel` | 第二波 `cobblestone` 剥离中（与第一波实流并行） | ![R2_04_SecondWavePeel](../../media/ring-r2/R2_04_SecondWavePeel.jpg) |
| `R2_05_MultiWaveAscent` | 三波 27 格异质真实地形（原木/圆石/泥土）同时零翻滚升空入流 | ![R2_05_MultiWaveAscent](../../media/ring-r2/R2_05_MultiWaveAscent.jpg) |
| `R2_06_WideHero_EXACT` | 1∶1 全身原格 `EXACT` 活体风暴与中眼牵引光束远景全貌 | ![R2_06_WideHero_EXACT](../../media/ring-r2/R2_06_WideHero_EXACT.jpg) |

## 四、复现命令

```bash
gh workflow run build.yml \
  --ref main \
  -f game_tests=false \
  -f client_recipe=tools/recipes/ring-r2-real-terrain-1to1.txt \
  -f client_detail=EXACT
```

下载产物 `cloud-client-<run_id>` 后运行：

```bash
python3 tools/check_r2_real_terrain.py <path-to-cloud-client.log> --shots <path-to-out/cloud-client>
```
