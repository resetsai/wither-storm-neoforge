# 任务

## 目标
- 路线图编号：M6.3
- Issue：#3
- 这一次只交付：在测试末地工坊夹具上证明三件事。玩家用普通方块填上的已登记伤口不会被余料覆盖，也不会自动变成同化组织。该填料被再挖开后，伤口重新可修。仓库无天然余料、或现场没有任何可修补伤口时，空手或无来源状态不能自愈。
- 玩家或开发者能观察到的变化：自己补上的石头还在；再挖开后才可能被真实余料补上；没有材料时伤口保持缺口。

## 基线
- 开发分支：main
- 起始提交：接手时的 `main` HEAD。本任务起草时为 `e1b006d`，全量 GameTest 基线 358。开工前确认 open-questions 第 12 条已由用户拍板；未拍板则停。
- 先核对：git status --short --branch；git log -5 --oneline；git remote -v
- 必读：README.md 可玩范围；ROADMAP.md 顶部；AGENTS.md；docs/process/codex-quality-playbook.md；docs/process/open-questions.md；docs/decisions/0003-wound-lining.md；docs/decisions/0004-assimilation.md；docs/decisions/0009-local-damage.md；docs/flex-tissue.md；`TissueTests.identityAndLining`；`WoundFrontTests.excludePlayerAndMachine`；`TissueStockRepairTests`
- 主人原话里的约束、否定和撤回：创造模式持钻石剑不能挖海晶灯。修补另排队。不要把命中或挥剑当成采掘。不要恢复 `09a8e4f`。

## 约束
- 遵守 AGENTS.md 的设计硬规则和决策编号。
- 身体只使用真实方块。不新增控制实体、展示实体库存或第二份可操作库存。
- 修复走 WoundFront、组织账本、玻璃衬里和同化外观。
- 玩家放入的方块不能被覆盖，也不会自动成为修复源。普通施工不会永久关闭伤口。
- 不扩大本次范围。明确不做：全体积常规采掘、M6.3a 精准采集细则、原体维、自动每刻修补、改 `StormTunnelTests`。
- 不开始未授权的重做项：不按方块种类推断组织身份。
- 拍板：见 open-questions 第 12 条。未拍板则停，不新增空手指令，也不把推荐写法当成已定验收。用户拍板后再写验收。
- 新增独立测试类。

## 失败条件
- 动手前要先复现的失败：`TissueTests.identityAndLining` 已证明玩家石头使判定为 `OCCUPIED`，但没有余料写入路径上的覆盖反例，也没有“再挖开后余料可再修”。先新增 GameTest 覆盖这三条。当前 `healFromStock` 已拒绝非 `READY` 伤口，玩家填料仍在时的拒绝**可能已经成立**；若成立，记为对照。再挖开后余料可再修、以及无天然余料时伤口保持缺口，当前没有覆盖，实现前这些成功或拒绝断言必须失败或缺失。失败场次入库。
- 修复后仍须拒绝的反例：玩家石头仍在时 `healFromStock`；把玩家石头标成同化；无余料时伤口被填；未登记空气；玻璃；预留；把普通掉落物或装备当修补材料。既有到口实物路径里，无关掉落物仍须被 `TissueRepairTests` 拒绝。
- 材料或库存必须保持的总量：玩家填料不是仓库材料，覆盖失败时仓库计数不变。再挖开后成功修补才扣一份余料。玩家填料被挖掉后的掉落按原版与既有采集规则处理，本任务不改采集。

## 验收
- 必须新增或保持通过的 GameTest：新玩家填补/再受击/无材料拒绝用例；保持 `TissueTests`、`TissueStockRepairTests`、`TissueRepairTests`、`WoundFrontTests.excludePlayerAndMachine`。
- 必须跑的命令（默认用质量手册第 6 节，与当前 CI 一致）：质量手册第 6 节全套，含全量柔性 GameTest 与基线核对。
- 需要的客户端 / 专用服 / 双人证据：本次以 GameTest 为最低证据。真实客户端空手挖掘记未验证。决策 009 的全体积常规采掘仍未交付，不得写成已完成。
- 日志标记：新测试自备稳定标记，建议区分 playerFill、rehit、noStock。
- 全量 GameTest 通过数必须与当前 HEAD 一致，并写明是全量还是专项子集。

## 文档
- 要更新的 docs/：`docs/flex-tissue-repair.md` 或新实验记录；GameTest 基线；交接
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
