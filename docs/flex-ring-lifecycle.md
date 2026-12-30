# 环流第一期：核心流转与账本闭环

本文记录[环流设计](design/ring-mechanics-and-art.md)第七节第一期的实现边界。第二期击落与五层环盘见[环流第二期](flex-ring-phase2.md)。

## 当前结论

`-Pflex` 的 `StageSupply` 现在同时接收两类真实材料：地形吸引块 `ATTRACTED`，以及本体核实破坏后的残骸 `DEBRIS`。同一 ID 只能出现在地形、外环、下坠、身体或仓库中的一处。第一期下坠计数保持 0，击落留给第二期。

有人在场且存在 `WoundFront.Reason.READY` 伤口时，`RingDispatch` 按 A+B+C 选一块环流材料：残骸优先，光束空闲时用最新吸引块直补，光束忙碌时从环上拉回，合格伤口不少于 4 处时调度预算提到两块。落格走 `GrowthLedger.healFromCargo` → `TissueRepair`，核对快照、事件、复查与回滚，并做同化。既有修补规则仍是一次快照只提交一笔已核验写入；同刻第二笔要等下一帧新快照。无人或未加载只继续入环，不补伤口。`StormReserve` 只接收超限退场材料，不用于修补。

环内总数不超过可调 `N_max`（默认 256，须低于 `FlowPacket.LIMIT`）时持续绕行。超过上限后，先淘汰最老的 `ATTRACTED`，再淘汰 `DEBRIS`；被选中的块进入 `EVICTING`，经过 `SHRINK` 刻后按原状态入仓。原 `CIRCULATE = 400` 定时入仓已移除。

空手抓取携带按[决策 013](decisions/0013-ring-lifecycle-and-no-hand-grab.md)停用。旧档已抓住的材料仍可放回。

## 夹具与未验证项

`RingLifecycleTests` 使用夹具槽位 590–606，模板 `joint`。超限只标记超额份额；非白名单残骸可入仓；环满时残骸改入仓库；修补确认失败必须回滚，不得双持有。工坊伤口夹具复用既有 `WoundFront` 落格：挖开或铺玻璃后先等下一帧投影刷新，再判定 `READY`/`GLASS` 并修补。这不代表 `witherstorm:body_v1` 已可在 `GameTestServer` 加载。原体维真实残骸入环依赖运行中的整模姿态；`GameTestServer` 不能加载该维度。原体落格仍属任务 07。玩家击落、爆炸震落、五层环盘和天体动态见第二期。

本地快速校验只跑离线护栏与构建。全量 GameTest 以当次 CI 的 `All N required tests passed` 为准。

## 失败场次

- `8c8083b` 的 GitHub CI（428 项）有 8 项失败：修补夹具在同帧挖伤口后立刻判定 `WoundFront`，投影尚未刷新；`stageStaleWriter` 在停用抓取后没有真正改写账本。
- `c47e797` 的 GitHub CI（431 项）有 8 项失败，外加一次 `crossingwithinonetick`。超限整环退场已修好，修补夹具与过期写入仍失败。
- 本机第一次全量 431 项：仅 `ringlargewoundbidirectional` 失败，日志 `Large wound did not pull two ring blocks`。同刻第二笔修补被既有快照规则拒绝。测试改为跨帧拉回两块。
- 修正后本机 `./gradlew -Pflex -PsableLab runGameTestServer` 得到 `All 431 required tests passed`。
