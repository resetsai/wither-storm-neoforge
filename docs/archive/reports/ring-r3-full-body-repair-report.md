# R3 · 零 `/ringv3 seed` 1∶1 全身伤口队列与环体自愈派单实拍归档

本报告记录 **R3（全身伤口队列与环体自愈派单）** 在脱离 `/ringv3 seed` 后的 1∶1 `M6.5a EXACT` 实机实流闭合证据，与已合入 `main` 的 5 个分段实现 PR（`R3-1` [PR #73](https://github.com/resetsai/wither-storm-neoforge/pull/73) `2f9fcc1`、`R3-2` [PR #75](https://github.com/resetsai/wither-storm-neoforge/pull/75) `cdd2dd7`、`R3-3` [PR #76](https://github.com/resetsai/wither-storm-neoforge/pull/76) `6283c4a`、`R3-4` [PR #79](https://github.com/resetsai/wither-storm-neoforge/pull/79) `193aba7`、`R3-5` [PR #81](https://github.com/resetsai/wither-storm-neoforge/pull/81) `5b3007a`）以及本 PR 补齐的 `body_v1` 全身原料身份持久化与精准采集/安全 NBT 落盘链路（`StormDamageStore` Format-2、`BodyTissueHarvest`、`StormNativeAction`、`BodyTissueHarvestTests` 3 项新增 GameTest，全量 **501/501** Dedicated GameTests 全绿）共同构成 R3 完整验收闭环。

## 一、运行基线与可复现证据

| 项目 | 数值 / 链接 |
| --- | --- |
| 实拍分支与提交 | `feat/r3-closure-roadmap-capture` @ `2895da7`（基于 `main @ 5b3007a`，随 [PR #83](https://github.com/resetsai/wither-storm-neoforge/pull/83) 合并入 `main`） |
| 云端无头客户端实拍 Run | [GitHub Actions Run #53262798195](https://github.com/resetsai/wither-storm-neoforge/actions/runs/53262798195)（`Headless Cloud Client`，5m32s `success`） |
| 渲染管线 | `-Pdetail=EXACT`（`STORM_EXACT_BACKEND capable=true`, `STORM_EXACT_DRAW` 全程生效，零 `STORM_RENDER_FALLBACK` / `fallback=true` / `divisor!=1` / 提前关闭，Mesa `llvmpipe` 1280×720） |
| 实拍剧本 | [`tools/recipes/r3-5-full-body-repair-exact.txt`](../../../tools/recipes/r3-5-full-body-repair-exact.txt)（全程零 `/ringv3 seed`、零 `/tick freeze`、零人工 `setblock`） |
| 加固机械校验探针 | [`tools/check_r3_repair.py`](../../../tools/check_r3_repair.py)（18 项红队负例自测全绿，实拍输出 `R3_REPAIR_CHECK_OK`） |
| 1∶1 舞台与爆破靶点 | `origin=(80, 660, 160)`, `divisor=1`, `mode=LIVE`；`witherstorm:body_v1` 前排海晶灯牙面中心 `(1, -585, 998)`，静止原版 TNT 点燃于 `(1.5, -585.5, 1003.6) {fuse:20,NoGravity:1b,Motion:[0.0,0.0,0.0]}` |

## 二、机械校验结果（零 seed + 玻璃偏转 + 全量愈合 + 守恒 `Delta=0`）

对云端实拍产物 `cloud-client-53262798195` 执行加固版 `python3 tools/check_r3_repair.py --log cloud-client.log --shots-dir out/cloud-client`，输出 **`R3_REPAIR_CHECK_OK`**：

| 验收项 | 实测结果 | 判定 |
| --- | --- | --- |
| 零合成种子与真实供料 | 全程零 `/ringv3` 调用、零 `RING_SHOWCASE_SEED` / `DEMO_STAGE`；通过 7 波由后向前真实 `/flex storm lift`（每波 3×3 `minecraft:oak_log`）实收 **63 条唯一服务端收据**（`credited=63 >= 36`） | 通过 |
| 服务端权威坐标断言与 `EXACT` 爆坑同步 | 仅校验服务端 `[Server thread/INFO] [minecraft/MinecraftServer]: [Not Secure] [Dev] R35_*` 严格有序回执：`R35_TOOTH_INTACT` → TNT 爆破 → `R35_TNT_CRATER_CONFIRMED`（`1 -585 998` 实为 `minecraft:air`）→ `R35_TOOTH_HEALED`；`STORM_EXACT_SCARS` 记录 `exact_edit_events=1`、`max_holes=35`、`section_updates=16` | 通过 |
| 修复派单与 ADR 0003 玻璃衬里偏转 | `REPAIR_DISPATCH` 共 31 条事件：`maxHoles=35`, `dispatched=39`, `committed=35`（**`pre_glass=0`**, **`during_glass=0`**, **`post_glass=35`**）, **`deflected=4`**（玻璃衬壁先于首批到达并在期间触发 4 次 `MODE_DEFLECT` 退避），`finalLeases=0` | 通过 |
| 拆玻璃后 100% 全量愈合 | 拆除玻璃后 `RepairDispatch` 补齐全部 35 格伤口（`committed == maxHoles == placed_delta == 35`），且在 `R35_05` 截帧前同时确认服务端 `STORM_SUPPORT_SCAN holes=0`（L3320, rev=4611）与客户端 `STORM_SCAR_VIEW holes=0`（L3318, rev=40）及 `R35_TOOTH_HEALED` | 通过 |
| 严格物料守恒（仅服务端权威采样） | 过滤客户端聊天回显后，**76 次服务端权威采样**（63 条 `StormWork` 收据 + 13 条 `StormStage` 服务端状态）终态 `credited=63`, `flying=28`, `held=0`, `placed=35`, `placed_delta=35`, `swallowed=0`，**`Delta=0`**（`63 == 28 + 0 + 35 + 0`） | 通过 |
| 截图完整性、非透明与防重复帧检查 | 5 帧均通过 PNG 魔数 / 分块 CRC32 / `IEND` 完整性、`1280×720` 尺寸、`opaque=1.0000`（不透明覆盖率 100%）与全部 10 组两两防重复帧校验：`DIFF_01_02=0.5474`、`DIFF_02_05=0.7074` | 通过 |

## 三、1∶1 `EXACT` 实拍静帧归档（均取自单次 Run `#53262798195`）

| 帧名 | 阶段说明 | 静帧 |
| --- | --- | --- |
| `R35_01_IntactBodyAndRing` | 7 波 63 格真实 `oak_log` 入环后、爆破前基准帧（服务端 `R35_TOOTH_INTACT` 确认 `(1,-585,998)` 为完好 `sea_lantern`），前排 5 颗海晶灯牙面完整清晰 | ![R35_01_IntactBodyAndRing](../../media/ring-r3-closure/R35_01_IntactBodyAndRing.jpg) |
| `R35_02_WoundCarvedExact` | 静止原版 TNT 在 `witherstorm:body_v1` 炸出 35 格真实爆坑（服务端 `R35_TNT_CRATER_CONFIRMED` 确认 `(1,-585,998)` 变为 `air`）；该帧抓拍瞬间活体待机抬头处于高位，画面呈现下颌底面与触手 | ![R35_02_WoundCarvedExact](../../media/ring-r3-closure/R35_02_WoundCarvedExact.jpg) |
| `R35_03_RepairArcMidFlight` | 3/4 广角复拍瞬间，活体头回正可见左侧第 2 颗海晶灯牙面被 TNT 炸出的 35 格内凹缺口（此时 `pre_glass=0` 尚未提交任何修补块），`RepairDispatch` 已发出首批修复单位 | ![R35_03_RepairArcMidFlight](../../media/ring-r3-closure/R35_03_RepairArcMidFlight.jpg) |
| `R35_04_GlassLinedDeflect` | 爆坑内衬普通玻璃（ADR 0003）后，`verifyBodyArrival` 对到达的修复单位触发 `MODE_DEFLECT` 偏转弹回（服务端日志实测 `during_glass=0, deflected=4`）；因 `M6.3b` 既有 `Cell.UNKNOWN` 投影边界，主世界 `EXACT` 外壳暂不渲染半透明玻璃覆层 | ![R35_04_GlassLinedDeflect](../../media/ring-r3-closure/R35_04_GlassLinedDeflect.jpg) |
| `R35_05_GlassRemovedHealed` | 拆除玻璃后，`RepairDispatch` 自动续修并 100% 补齐全部 35 格伤口（`post_glass=35`、`STORM_SUPPORT_SCAN holes=0`、`STORM_SCAR_VIEW holes=0`、`R35_TOOTH_HEALED`、`finalLeases=0`、`Delta=0`），左侧第 2 颗海晶灯牙面完整复原 | ![R35_05_GlassRemovedHealed](../../media/ring-r3-closure/R35_05_GlassRemovedHealed.jpg) |

## 四、精准采集、安全 NBT 与诚实边界说明

1. **精准采集取回原方块与安全 NBT（ADR 0004）**：
   - **FlexRig 局部验证**：由 Dedicated GameTest `TissueIdentityTests`（而非仅验证 `ShellBlocks.STORM` 的 `AssimilationLiningTests`）验证精准采集还原原方块、朝向、自定义名称与容器库存，以及普通拆取销毁内容仅掉风暴方块。
   - **1∶1 `body_v1` 全身修复路径**：本 PR 已在 `StormDamageStore`（升至 `FORMAT = 2` 并向下兼容 `LEGACY_FORMAT = 1`）、`RepairDispatch`（全身修复提交时登记 `BlockCargo`）、`BodyTissueHarvest`（精准采集归还 `cargo.silk(registryAccess)` 安全 NBT，普通拆取仅掉 `ShellBlocks.STORM`）与 `StormNativeAction`（玩家原格破坏钩子）完整打通，并新增 `BodyTissueHarvestTests` 3 项 Dedicated GameTest 锁死重载持久性、安全 NBT 过滤与 `RepairDispatch` 落盘；全体积常规玩家采掘交互仍留待 **`M6.2a`** 统一闭合。
2. **玻璃衬里主世界 `EXACT` 渲染边界（ADR 0003）**：`StormScars` 当前仅将 `Blocks.AIR` 记为空洞、将普通玻璃等非空气玩家方块记为 `Cell.UNKNOWN`，因此主世界 `EXACT` 外壳投影暂不直接渲染玻璃半透明覆层（`witherstorm:body_v1` 维度真实玻璃块与服务端 `MODE_DEFLECT` 偏转防抖均 100% 生效）；该可视覆层渲染已登记并留待 **`M6.3b`** 统一补齐。
3. **本报告仅闭合 `R3`**：`M6.2a`、`M6.3`、`M6.3a`、`M6.3b` 仍各自保留空框 `[ ]`，待各自剩余未验项完成后单独闭合。

## 五、复现命令

```bash
# 合并前在 PR 分支（或合并后在 main）触发 1:1 EXACT 云端实拍
gh workflow run build.yml \
  -R resetsai/wither-storm-neoforge \
  --ref main \
  -f game_tests=false \
  -f client_recipe=tools/recipes/r3-5-full-body-repair-exact.txt \
  -f client_detail=EXACT
```

下载产物 `cloud-client-<run_id>` 后运行加固版校验器：

```bash
python3 tools/check_r3_repair.py \
  --log <path-to-cloud-client.log> \
  --shots-dir <path-to-out/cloud-client>
```
