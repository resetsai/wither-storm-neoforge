# 环流第一期：核心流转与账本闭环

本文记录[环流设计](design/ring-mechanics-and-art.md)第七节第一期的实现边界。它不是全尺寸客户端验收，也不是第二期击落或五层环盘。

## 当前结论

`-Pflex` 的 `StageSupply` 现在同时接收两类真实材料：地形吸引块 `ATTRACTED`，以及本体核实破坏后的残骸 `DEBRIS`。同一 ID 只能出现在地形、外环、下坠、身体或仓库中的一处。第一期下坠计数保持 0，击落留给第二期。

有人在场且存在 `WoundFront.Reason.READY` 伤口时，`RingDispatch` 按 A+B+C 选一块环流材料：残骸优先，光束空闲时用最新吸引块直补，光束忙碌时从环上拉回，合格伤口不少于 4 处时每刻最多补两块。落格走 `GrowthLedger.healFromCargo` → `TissueRepair`，核对快照、事件、复查与回滚，并做同化。无人或未加载只继续入环，不补伤口。`StormReserve` 只接收超限退场材料，不用于修补。

环内总数不超过可调 `N_max`（默认 256，须低于 `FlowPacket.LIMIT`）时持续绕行。超过上限后，先淘汰最老的 `ATTRACTED`，再淘汰 `DEBRIS`；被选中的块进入 `EVICTING`，经过 `SHRINK` 刻后按原状态入仓。原 `CIRCULATE = 400` 定时入仓已移除。

空手抓取携带按[决策 013](decisions/0013-ring-lifecycle-and-no-hand-grab.md)停用。旧档已抓住的材料仍可放回。

## 夹具与未验证项

`RingLifecycleTests` 使用夹具槽位 590–606，模板 `joint`。超限只标记超额份额；非白名单残骸可入仓；环满时残骸改入仓库；修补确认失败必须回滚，不得双持有。工坊伤口夹具复用既有 `WoundFront` 落格，不代表 `witherstorm:body_v1` 已可在 `GameTestServer` 加载。原体维真实残骸入环依赖运行中的整模姿态；`GameTestServer` 不能加载该维度。原体落格仍属任务 07。玩家击落、爆炸震落、五层环盘和天体动态未做。

本地快速校验只跑离线护栏与构建。全量 GameTest 以当次 CI 的 `All N required tests passed` 为准。
