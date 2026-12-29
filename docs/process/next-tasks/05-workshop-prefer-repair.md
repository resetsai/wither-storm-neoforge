# 任务

## 目标
- 路线图编号：M6.3
- Issue：#3
- 这一次只交付：工坊在一次已授权的 `/flex swallow` 把天然材料送进该结构自己的 `StormReserve` 之后，若存在 `WoundFront.Reason.READY` 的伤口，则优先调用现有余料修补，把其中一份补进伤口；没有合格伤口时，材料留在仓库，行为与现在的入仓一致。
- 玩家或开发者能观察到的变化：有伤口时，吞入结束后伤口被真实材料填上，仓库少一份；无伤口时 `/flex stock` 看到的计数增加，伤口查询仍为空。

## 基线
- 开发分支：main
- 起始提交：接手时的 `main` HEAD。开工前确认 01 已合入 `main`。本任务起草时为 `e1b006d`，全量 GameTest 基线 358。
- 先核对：git status --short --branch；git log -5 --oneline；git remote -v
- 必读：README.md 可玩范围；ROADMAP.md 顶部；AGENTS.md；docs/process/codex-quality-playbook.md；docs/process/open-questions.md；docs/process/next-tasks/00-index.md；docs/process/next-tasks/01-stock-multi-wound.md；docs/decisions/0005-full-size-intake.md；docs/flex-tissue-repair.md；`StormIntake.java`；`GrowthLedger.arrive` / `healFromStock`；`FlexEvents` 里 `/flex swallow` 与 `/flex stock`
- 主人原话里的约束、否定和撤回：完整体出场，持续吸引；先修补缺失的真实组织，余料再入仓。不要恢复 `09a8e4f`。

## 约束
- 遵守 AGENTS.md 的设计硬规则和决策编号。
- 身体只使用真实方块。不新增控制实体、展示实体库存或第二份可操作库存。
- 修复走 WoundFront、组织账本、玻璃衬里和同化外观。
- 工坊 `GrowthLedger` 仓库与整模 `StageSupply` 仓库仍是两本账，见 `docs/flex-stage-hand.md`。本次只接线工坊。
- 不扩大本次范围。明确不做：整模 `StageSupply` 改投、原体维、客户端演出、每刻无人值守扫描全体积、改 `StormTunnelTests`、把普通物品当修补材料。
- 不开始未授权的重做项：不把 `/flex coat` 或普通增生改成修补。
- 拍板：见 open-questions 第 3、11 条。本任务的 `/flex swallow` 本身就有操作者，可先按“同一名授权操作者在入仓且飞行结束后逐块修补”实施。若用户要求无人也自动补，先停。带方块实体的材料继续留在仓库。
- 若操作者中途失去权限或离线，停止继续修补，已入仓材料保持在仓库，不得复制。

## 失败条件
- 动手前要先复现的失败：当前 `GrowthLedger.healFromStock` 只被 GameTest 调用。`StormIntake.tick` 在 `toStock` 到达后只 `arrive` 入仓。先新增 GameTest：工坊有一处已登记伤口，执行与 `/flex swallow` 相同的入仓路径后，伤口仍空、仓库加一。该测试在接线前必须失败。失败场次入库。
- 修复后仍须拒绝的反例：无伤口时不得把刚入仓的材料再挖出来乱贴到普通增生位；玻璃、预留、未登记空气、玩家填料、断开未连根；带 NBT 的容器入仓后不得被拿去补伤口；权限丢失；放置否决回滚后仓库仍持有该份材料。无伤口的既有 `ReserveTests` 必须继续通过。
- 材料或库存必须保持的总量：来源格扣除一份后，该份只能处于飞行、仓库、伤口三者之一。优先修补成功后仓库比“只入仓”少一份，世界上多一格。拒绝修补时仓库保持入仓后的数量。重载不复制。

## 验收
- 必须新增或保持通过的 GameTest：新“入仓后优先修补”成功与无伤口对照；保持 `ReserveTests`、`StormIntakeTests`、`TissueStockRepairTests` 以及 01 新增测试。
- 必须跑的命令（默认用质量手册第 6 节，与当前 CI 一致）：质量手册第 6 节全套，含全量柔性 GameTest 与基线核对。
- 需要的客户端 / 专用服 / 双人证据：本次以 GameTest 为最低证据。真实客户端执行 `/flex swallow` 记未验证。
- 日志标记：新测试自备稳定标记，建议区分 preferRepair、noWoundStored、nbtHeld。
- 全量 GameTest 通过数必须与当前 HEAD 一致，并写明是全量还是专项子集。

## 文档
- 要更新的 docs/：`docs/flex-tissue-repair.md`；必要时 `docs/flex-growth.md` 或吸入相关说明中“吞入后不会自动修补”的句子；GameTest 基线；交接
- 是否更新 ROADMAP.md（仅整条验收满足才勾选）：否
- 是否更新 README.md（仅可玩范围变化）：否。工坊试验成功仍不能写成 3,000 格本体已可玩
- 是否追加决策记录：否

## 报告格式
用中文回复，并包含：
1. 分支、提交、PR
2. 改了什么
3. 跑了哪些命令，结果分开写：离线校验、默认构建、柔性构建、GameTest 全量或子集、客户端、专用服
4. 未验证项
5. 失败与反例
6. 回退方式
7. 下一项及其依赖
