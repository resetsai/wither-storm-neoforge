# 任务

## 目标
- 路线图编号：M6.3
- Issue：#3
- 这一次只交付：在测试末地工坊夹具上，证明余料修补遵守连通。承重断开后，未连到根部的伤口得到 `WoundFront.Reason.DISCONNECTED`，`healFromStock` 拒绝且不扣账。用真实方块接回并连根后，该伤口才能被余料补上。
- 玩家或开发者能观察到的变化：断开的远端缺口不会隔空长好；接回后才能修补。两侧库存仍各有一份归属。

## 基线
- 开发分支：main
- 起始提交：接手时的 `main` HEAD。本任务起草时为 `e1b006d`，全量 GameTest 基线 358。
- 先核对：git status --short --branch；git log -5 --oneline；git remote -v
- 必读：README.md 可玩范围；ROADMAP.md 顶部；AGENTS.md；docs/process/codex-quality-playbook.md；docs/process/open-questions.md；docs/decisions/0003-wound-lining.md；docs/flex-connectivity.md；`ConnectivityTests.severAndRepair`；`WoundFrontTests.excludePlayerAndMachine`；`TissueRepair.java`；`GrowthLedger.healFromStock`
- 主人原话里的约束、否定和撤回：跨关节机器必须继续工作。断开后保留分离部分的原始逻辑地址。不要恢复 `09a8e4f`。

## 约束
- 遵守 AGENTS.md 的设计硬规则和决策编号。
- 身体只使用真实方块。不新增控制实体、展示实体库存或第二份可操作库存。
- 修复走 WoundFront、组织账本、玻璃衬里和同化外观。`connected` 只作用于修复源，见 `WoundFront` 注释：切断的臂可以从仍连根的一半向外长。
- 不扩大本次范围。明确不做：把分离部分拆成新载具、原体维断开、自动重连算法、改 `StormTunnelTests`、改 `ConnectivityTests.severAndRepair` 的既有库存断言。
- 不开始未授权的重做项：不在机器中间插层来“接回”。
- 约束：接回必须用真实方块。按决策 003、004，玩家普通石头不能自动成为组织源。远端伤口在重新连根之前保持拒绝。这不是新的玩法选择。
- 新增独立测试类。

## 失败条件
- 动手前要先复现的失败：当前没有 GameTest 把 `healFromStock` 和断开/接回放在同一场景。`ConnectivityTests.severAndRepair` 只验证质量、支撑、库存和驾驶恢复，接回用的是测试放入的石头，没有余料修补。先新增测试：断开后远端伤口不得被余料填上。当前 `WoundFront` 已对未连根修复源给出 `DISCONNECTED`，`healFromStock` 只选 `READY`，这条拒绝**可能已经成立**；若成立，记为对照。接回后远端才能被余料补上，当前没有覆盖，实现前该成功断言必须失败或缺失。失败场次入库。
- 修复后仍须拒绝的反例：`DISCONNECTED` 伤口；未连根的修复源；玻璃；预留；空仓库；写入否决。连根一侧若另有合格伤口，允许按现有选面规则修补，但不得借此修补未连根的远端。
- 材料或库存必须保持的总量：拒绝时仓库余料仍在。成功修补只扣一份。断开前后箱子里的物品总量保持，沿用 `ConnectivityTests` 的守恒意识，不在主世界复制库存。

## 验收
- 必须新增或保持通过的 GameTest：新断开拒绝与接回后再修补用例；保持 `ConnectivityTests`、`WoundFrontTests`、`TissueStockRepairTests`。
- 必须跑的命令（默认用质量手册第 6 节，与当前 CI 一致）：质量手册第 6 节全套，含全量柔性 GameTest 与基线核对。
- 需要的客户端 / 专用服 / 双人证据：本次以 GameTest 为最低证据。客户端断开实录记未验证。
- 日志标记：新测试自备稳定标记，建议区分 severed、rerooted、stock。
- 全量 GameTest 通过数必须与当前 HEAD 一致，并写明是全量还是专项子集。

## 文档
- 要更新的 docs/：`docs/flex-tissue-repair.md` 或新实验记录；必要时 `docs/flex-connectivity.md` 只加“余料修补仍待/已在工坊验证”的边界句；GameTest 基线；交接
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
