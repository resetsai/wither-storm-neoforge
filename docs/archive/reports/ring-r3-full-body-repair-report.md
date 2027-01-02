# R3 · 零 `/ringv3 seed` 1∶1 全身伤口队列与环体自愈派单实拍归档

本报告记录 **R3（全身伤口队列与环体自愈派单）** 在脱离 `/ringv3 seed` 后的 1∶1 `M6.5a EXACT` 实机实流闭合证据，与已合入 `main` 的 5 个分段实现 PR（`R3-1` [PR #73](https://github.com/resetsai/wither-storm-neoforge/pull/73) `2f9fcc1`、`R3-2` [PR #75](https://github.com/resetsai/wither-storm-neoforge/pull/75) `cdd2dd7`、`R3-3` [PR #76](https://github.com/resetsai/wither-storm-neoforge/pull/76) `6283c4a`、`R3-4` [PR #79](https://github.com/resetsai/wither-storm-neoforge/pull/79) `193aba7`、`R3-5` [PR #81](https://github.com/resetsai/wither-storm-neoforge/pull/81) `5b3007a`，Cloud CI [Run #53203578503](https://github.com/resetsai/wither-storm-neoforge/actions/runs/53203578503) 全量 498/498 GameTests 全绿）共同构成 R3 完整验收闭环。

## 一、运行基线与可复现证据

| 项目 | 数值 / 链接 |
| --- | --- |
| 实拍分支与提交 | `feat/r3-closure-roadmap-capture` @ `febe42a`（基于 `main @ 5b3007a`） |
| 云端无头客户端实拍 Run | [GitHub Actions Run #53254197551](https://github.com/resetsai/wither-storm-neoforge/actions/runs/53254197551)（`Headless Cloud Client`，5m21s `success`） |
| 渲染管线 | `-Pdetail=EXACT`（`compute=true`, `capable=true`, `pooled=true`, `fallback=false`, `divisor=1`, `mode=LIVE`, Mesa `llvmpipe` 1280×720） |
| 实拍剧本 | [`tools/recipes/r3-5-full-body-repair-exact.txt`](../../../tools/recipes/r3-5-full-body-repair-exact.txt)（全程零 `/ringv3 seed`、零 `/tick freeze`） |
| 机械校验探针 | [`tools/check_r3_repair.py`](../../../tools/check_r3_repair.py)（输出 `R3_REPAIR_CHECK_OK`） |
| 1∶1 舞台与爆破靶点 | `origin=(80, 660, 160)`, `divisor=1`, `mode=LIVE`；`witherstorm:body_v1` 前排海晶灯牙面 `(1, -583, 998)`，原版 TNT 点燃于 `(1.5, -583.5, 1003.6) {fuse:20}` |

## 二、机械校验结果（零 seed + 玻璃偏转 + 全量愈合 + 守恒 `delta=0`）

对云端实拍产物 `cloud-client-53254197551` 执行 `python3 tools/check_r3_repair.py cloud-client.log --shots out/cloud-client`，输出 **`R3_REPAIR_CHECK_OK`**：

| 验收项 | 实测结果 | 判定 |
| --- | --- | --- |
| 零合成种子核验 | 全程零 `/ringv3` 调用、零 `DEMO_STAGE` UUID；通过 4 波真实 `/flex storm lift`（每波 3×3 `minecraft:oak_log`）实收 **36 格**入环 | 通过 |
| 真实原版 TNT 爆坑与 `EXACT` 同步 | `R35_TOOTH_INTACT` → TNT 爆破 → `R35_TNT_CRATER_CONFIRMED`；`STORM_EXACT_EDIT` 记录 `holeSnapshots=1`、`maxHoles=27`、`sectionRepacks=14` | 通过 |
| 修复派单与 ADR 0003 玻璃衬里偏转 | `REPAIR_DISPATCH` 共 27 条事件：`dispatched=31`, `committed=27`, **`deflected=4`**（玻璃衬壁触发 `MODE_DEFLECT` 退避），`finalLeases=0` | 通过 |
| 拆玻璃后 100% 愈合 | 拆除玻璃后 `RepairDispatch` 补齐全部 27 格伤口并输出 `R35_TOOTH_HEALED`（`body_v1` `(1, -583, 998)` 恢复 `minecraft:sea_lantern`） | 通过 |
| 严格物料守恒（56 次采样） | 终态 `credited=36`, `flying=9`, `hands=0`, `placed=27`, `swallowed=0`，**`delta=0`**（`36 == 9 + 0 + 27 + 0`） | 通过 |
| 截图视觉差异与非黑屏检查 | 5 帧均为 `1280×720` 有效画面：`DIFF R35_01->R35_02 = 0.5783`、`DIFF R35_02->R35_05 = 0.7668` | 通过 |

## 三、1∶1 `EXACT` 实拍静帧归档（均取自单次 Run `#53254197551`）

| 帧名 | 阶段说明 | 静帧 |
| --- | --- | --- |
| `R35_01_IntactBodyAndRing` | 4 波 36 格真实 `oak_log` 入环后、爆破前基准帧（`R35_TOOTH_INTACT` 确认；拍摄瞬间活体待机抬头处于高位，画面呈现下颌底面与触手） | ![R35_01_IntactBodyAndRing](../../media/ring-r3-closure/R35_01_IntactBodyAndRing.jpg) |
| `R35_02_WoundCarvedExact` | 原版 TNT 在 `witherstorm:body_v1` 炸出 27 格真实爆坑（`R35_TNT_CRATER_CONFIRMED`），主世界 1∶1 `EXACT` 左侧第 2 颗海晶灯牙面底部可见清晰缺口，上方可见洋红中眼 | ![R35_02_WoundCarvedExact](../../media/ring-r3-closure/R35_02_WoundCarvedExact.jpg) |
| `R35_03_RepairArcMidFlight` | `RepairDispatch` 自动发单，活体 `RepairArc` 沿 `"flow4"` 抛物线飞赴牙面缺口，左前牙后上方可见战局品红火花 | ![R35_03_RepairArcMidFlight](../../media/ring-r3-closure/R35_03_RepairArcMidFlight.jpg) |
| `R35_04_GlassLinedDeflect` | 爆坑内衬普通玻璃（ADR 0003）后，`verifyBodyArrival` 触发 `MODE_DEFLECT` 偏转弹回（日志实测 `deflected=4`），左侧第 2 颗牙缺口仍保持未封堵状态 | ![R35_04_GlassLinedDeflect](../../media/ring-r3-closure/R35_04_GlassLinedDeflect.jpg) |
| `R35_05_GlassRemovedHealed` | 拆除玻璃后，`RepairDispatch` 自动续修并 100% 补齐全部 27 格伤口（`R35_TOOTH_HEALED`、`activeLeases=0`、`delta=0`），左侧第 2 颗海晶灯牙完整复原 | ![R35_05_GlassRemovedHealed](../../media/ring-r3-closure/R35_05_GlassRemovedHealed.jpg) |

## 四、诚实边界说明（不夸大、不提前勾选前置父项）

1. **精准采集取回原方块与安全 NBT（ADR 0004）**：当前已由 Dedicated GameTest `AssimilationLiningTests` 在 `FlexRig` + `ShellBlocks.STORM` 路径完成自动化验证（精准采集归还原方块 ID/状态与安全 NBT，普通拆取仅掉落风暴方块）；1∶1 全身原稿的常规玩家采掘交互仍留待 **`M6.2a`** 统一闭合。
2. **玻璃衬里主世界 `EXACT` 渲染边界（ADR 0003）**：`StormScars` 当前仅将 `Blocks.AIR` 记为空洞、将普通玻璃等非空气玩家方块记为 `Cell.UNKNOWN`，因此主世界 `EXACT` 外壳投影暂不直接渲染玻璃半透明覆层（`witherstorm:body_v1` 维度真实玻璃块与服务端 `MODE_DEFLECT` 偏转防抖均 100% 生效）；该可视覆层渲染已登记并留待 **`M6.3b`** 统一补齐。
3. **本报告仅闭合 `R3`**：`M6.2a`、`M6.3`、`M6.3a`、`M6.3b` 仍各自保留空框 `[ ]`，待各自剩余未验项完成后单独闭合。

## 五、复现命令

```bash
gh workflow run build.yml \
  --ref main \
  -f game_tests=false \
  -f client_recipe=tools/recipes/r3-5-full-body-repair-exact.txt \
  -f client_detail=EXACT
```

下载产物 `cloud-client-<run_id>` 后运行：

```bash
python3 tools/check_r3_repair.py <path-to-cloud-client.log> --shots <path-to-out/cloud-client>
```
