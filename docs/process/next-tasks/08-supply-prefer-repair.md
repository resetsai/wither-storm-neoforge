# 任务

## 目标
- 路线图编号：M6.3
- Issue：#3
- 这一次只交付：整模 `StageSupply` 在一份材料完成入轨之后，若任务 07 的原体修补入口判定存在合格伤口，则把该份天然材料用于修补，而不是立刻 `reserve.add`。没有合格伤口时，保持现有入仓，`StageSupplyTests.stageSwallowAfterOrbit` 继续通过。材料何时离开环流，必须等 open-questions 第 4 条拍板；当前树是环流满 `StageSupply.CIRCULATE`（400）后一律入仓。
- 玩家或开发者能观察到的变化：有伤口时，环流结束后伤口被补上，仓库不增加这一份；无伤口时仍按原规则入仓。拦截仍只在入仓或修补提交前有效。

## 基线
- 开发分支：main
- 起始提交：接手时的 `main` HEAD。开工前确认 05 与 07 已合入，且 open-questions 第 3、4、6 条已由用户拍板；未拍板则停。本任务起草时为 `e1b006d`，全量 GameTest 基线 358。
- 先核对：git status --short --branch；git log -5 --oneline；git remote -v
- 必读：README.md 可玩范围；ROADMAP.md 顶部；AGENTS.md；docs/process/codex-quality-playbook.md；docs/process/open-questions.md；docs/process/next-tasks/05-workshop-prefer-repair.md；docs/process/next-tasks/07-body-one-cell-repair.md；docs/decisions/0005-full-size-intake.md；docs/decisions/0006-interception.md；docs/flex-stage-supply.md；docs/flex-stage-hand.md；`StageSupply.tick`；`StageSupplyTests.stageSwallowAfterOrbit`；`StormWork.tick`
- 主人原话里的约束、否定和撤回：持续吸引、优先修补、余料带 NBT 入仓。拦截后原状态与 NBT 在同化前保持。不要恢复 `09a8e4f`。

## 约束
- 遵守 AGENTS.md 的设计硬规则和决策编号。
- 身体只使用真实方块。不新增控制实体、展示实体库存或第二份可操作库存。
- 修复走 WoundFront、组织账本、玻璃衬里和同化外观。
- 所有能辨认的大块必须共用唯一真实来源。不得为修补再生成一份飞行实体。
- 不扩大本次范围。明确不做：客户端朝缺口分流演出、M6.3b、真实 `body_v1` 实测（任务 10）、改 `StormTunnelTests`、把工坊仓库与整模仓库合并。
- 不开始未授权的重做项：未拍板第 4 条前，不改环流时长，也不提前离环。拍板后按所选方案改本任务目标，不得把推荐方案当成已拍板。
- 拍板：开工前必须等 open-questions 第 3、4、6 条。未拍板不得选定无人值守、离环时机或取材范围。无伤口时必须继续让现有入仓测试通过。拦截仍只在提交前有效。
- 无伤口路径的日志与守恒必须继续能对上 `FLEX_STAGE_SUPPLY ingress=... stored=1`。

## 失败条件
- 动手前要先复现的失败：当前 `StageSupply.tick` 在环流结束后一律入仓。先新增 GameTest：夹具登记一处合格伤口，送入一份天然材料并等到当前树的入仓时刻；实现前仓库加一、伤口仍空。该测试必须失败。同时复跑 `stageSwallowAfterOrbit`，确认无伤口基线仍是入仓。失败场次入库。第 4 条未拍板时只保留这份对照，不改实现。
- 修复后仍须拒绝的反例：无伤口却去改世界；玻璃或预留伤口仍修补；拦截成功后仍修补或仍入仓；同一 ID 修补与入仓都发生；违反第 4 条拍板结果提前离环；重放已确认收据再次付款；普通物品进入修补。`stageSwallowAfterOrbit`、`stageHandDelivery`、拦截相关测试必须继续通过。
- 材料或库存必须保持的总量：已收 ID 数 = 在途 + 手持 + 已吞入 + 已确认放回 + 已成功修补落格。最后一项若尚未单独计数，必须在文档里给出等价核对法，且同一 ID 只能出现一次。重开后不复制。

## 验收
- 必须新增或保持通过的 GameTest：新“环流后优先修补”与“无伤口仍入仓”用例；保持全部既有 `StageSupplyTests`、`CarryTests`、`CarryStageTests`、任务 07 测试。
- 必须跑的命令（默认用质量手册第 6 节，与当前 CI 一致）：质量手册第 6 节全套。
- 需要的客户端 / 专用服 / 双人证据：本次以 GameTest 为最低证据。客户端环流外观与真实 `body_v1` 记未验证。
- 日志标记：新测试自备稳定标记，建议区分 preferRepair、storedNoWound、interceptWins。
- 全量 GameTest 通过数必须与当前 HEAD 一致，并写明是全量还是专项子集。

## 文档
- 要更新的 docs/：`docs/flex-stage-supply.md` 的调用顺序与守恒式；新实验记录；GameTest 基线；交接
- 是否更新 ROADMAP.md（仅整条验收满足才勾选）：否
- 是否更新 README.md（仅可玩范围变化）：否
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
