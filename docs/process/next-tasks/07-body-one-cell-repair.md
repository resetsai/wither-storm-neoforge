# 任务

## 目标
- 路线图编号：M6.3
- Issue：#3
- 这一次只交付：在任务 06 的稀疏伤口账本之上，用该整模 `StageSupply` 仓库里的一块天然余料，补上夹具中的一处已登记原体伤口。写入走与 `TissueRepair` 同类的快照、放置事件、复查和回滚，成功后才扣仓库，并按决策 004 同化。本次夹具必须使用原稿坐标和真实方块状态，但 GameTest 仍在测试末地，不得写成 `body_v1` 已验收。
- 玩家或开发者能观察到的变化：夹具伤口被真实材料填上，整模仓库少一份；拒绝时仓库与世界不同时持有该材料。`StormScars` 仍不写方块。

## 基线
- 开发分支：main
- 起始提交：接手时的 `main` HEAD。开工前确认 06 已合入，且 open-questions 第 2、5、6 条已由用户拍板；未拍板则停。本任务起草时为 `e1b006d`，全量 GameTest 基线 358。
- 先核对：git status --short --branch；git log -5 --oneline；git remote -v
- 必读：README.md 可玩范围；ROADMAP.md 顶部；AGENTS.md；docs/process/codex-quality-playbook.md；docs/process/open-questions.md；docs/process/next-tasks/06-body-sparse-wounds.md；docs/decisions/0003-wound-lining.md；docs/decisions/0004-assimilation.md；docs/decisions/0009-local-damage.md；docs/flex-tissue-repair.md；docs/flex-stage-supply.md；`TissueRepair.java`；`GrowthLedger.healFromStock`；`StageSupply.java`；`StormReserve.java`；`StormWindowEditor.java`；`StormScars.java`
- 主人原话里的约束、否定和撤回：不要恢复 `09a8e4f` 那种显示缓存写方块、一次比较就扣账的路径。

## 约束
- 遵守 AGENTS.md 的设计硬规则和决策编号。
- 身体只使用真实方块。不新增控制实体、展示实体库存或第二份可操作库存。
- 修复走 WoundFront、组织账本、玻璃衬里和同化外观。
- `VolumeAccess` 目前绑定工坊 `FlexRig`。不得假装工坊修补已经等于原体修补。需要单独的原体写入入口，但仍复查伤口、玻璃、预留、占用、权限和活动区块。
- 整模仓库继续由 `StageSupply` 持有。不得把材料复制进工坊 `GrowthLedger` 再补。
- 不扩大本次范围。明确不做：环流结束自动改投（任务 08）、真实 `body_v1` 集成服实测（任务 10）、多处与玻璃全套（任务 09）、客户端演出、改 `StormTunnelTests`。
- 不开始未授权的重做项：不让 `StormScars` 或 `StormEdits` 写世界。
- 拍板：开工前必须等 open-questions 第 2、5、6 条。未拍板不得选定操作者模型、取材范围或伤口身份。写入必须落在权威原格，不在主世界投影上放第二份方块。
- 当前管理命令的原格窗口不代表全体积已可正常采掘，本任务也不得这样宣传。

## 失败条件
- 动手前要先复现的失败：06 合入后，夹具可以登记一处原体伤口，但没有任何路径能把 `StageSupply` 余料写进该原格。先新增 GameTest：登记伤口并放入一块仓库余料后调用新入口，伤口仍空。实现前必须失败。失败场次入库。
- 修复后仍须拒绝的反例：空仓库；未登记空气；玻璃；预留；玩家填料；未加载区块；过期姿态或无法确认的原格；放置否决；权限不足；重复提交；用 `StormScars` 显示缺口直接当写入授权。工坊 `TissueStockRepairTests` 必须继续通过。
- 材料或库存必须保持的总量：`StageSupply` 守恒式仍成立：已收 ID 数 = 在途 + 手持 + 已吞入 + 已确认放回。本任务成功修补后，已吞入减少一份，世界上该原格出现同一份材料。拒绝时已吞入不变。不得在工坊仓库再记一份。

## 验收
- 必须新增或保持通过的 GameTest：新原体单格余料修补成功与拒绝用例；保持 `StageSupplyTests`、`TissueStockRepairTests`、`StormFixtureTests`。`python3 -B tools/check_takeover.py` 通过。
- 必须跑的命令（默认用质量手册第 6 节，与当前 CI 一致）：质量手册第 6 节全套；触及原稿时 `python3 -B tools/bind_storm.py`。
- 需要的客户端 / 专用服 / 双人证据：GameTest 证明夹具协议。真实 `body_v1` 写入留给任务 10，本任务必须写未验证。
- 日志标记：新测试自备稳定标记，建议包含原稿局部坐标、仓库前后、同化外观、回滚。
- 全量 GameTest 通过数必须与当前 HEAD 一致，并写明是全量还是专项子集。报告必须写明 GameTest 使用测试末地，不是正式 `body_v1`。

## 文档
- 要更新的 docs/：新原体修补实验记录；`docs/flex-stage-supply.md` 若增加取用接口则补守恒说明；接手清单；GameTest 基线；交接
- 是否更新 ROADMAP.md（仅整条验收满足才勾选）：否
- 是否更新 README.md（仅可玩范围变化）：否
- 是否追加决策记录：否，除非改变决策 003/004/009

## 报告格式
用中文回复，并包含：
1. 分支、提交、PR
2. 改了什么
3. 跑了哪些命令，结果分开写：离线校验、默认构建、柔性构建、GameTest 全量或子集、客户端、专用服
4. 未验证项
5. 失败与反例
6. 回退方式
7. 下一项及其依赖
