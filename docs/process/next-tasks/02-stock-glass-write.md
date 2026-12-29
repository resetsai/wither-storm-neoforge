# 任务

## 目标
- 路线图编号：M6.3
- Issue：#3
- 这一次只交付：在测试末地工坊夹具上，证明余料修补的真实落格遵守玻璃衬里。半包覆时只从仍裸露的组织面补；完全包覆时不补；拆掉一格玻璃后只能从该开口向内补；重载后玻璃仍阻断。
- 玩家或开发者能观察到的变化：玻璃盖住的伤口保持空气或玻璃，仓库不扣账；拆开的那一面可以补上一块真实材料。

## 基线
- 开发分支：main
- 起始提交：接手时的 `main` HEAD。本任务起草时为 `e1b006d`，全量 GameTest 基线 358。
- 先核对：git status --short --branch；git log -5 --oneline；git remote -v
- 必读：README.md 可玩范围；ROADMAP.md 顶部；AGENTS.md；docs/process/codex-quality-playbook.md；docs/process/open-questions.md；docs/decisions/0003-wound-lining.md；docs/creative-body.md 的“玻璃衬里与自愈”；docs/flex-tissue-repair.md；`WoundFrontTests.linerBreach`；`WoundFrontTests.bentOuterWall`；`TissueTests.identityAndLining`；`TissueStockRepairTests.stockRepairRejected`
- 主人原话里的约束、否定和撤回：玩家挖开的组织可以自愈；要保留房间就铺普通玻璃。不要恢复 `09a8e4f`。

## 约束
- 遵守 AGENTS.md 的设计硬规则和决策编号。
- 身体只使用真实方块。不新增控制实体、展示实体库存或第二份可操作库存。
- 修复走 WoundFront、组织账本、玻璃衬里和同化外观。
- 玻璃必须是真实 `minecraft:glass`，只阻断实际覆盖的面。不得隔空、对角或借投影靠近穿过屏障。
- 不扩大本次范围。明确不做：原体维玻璃、客户端演出、弯曲中的真实落格（`bentOuterWall` 已覆盖判定，本次不把弯曲落格绑进同一 PR）、改 `StormTunnelTests`、恢复 `09a8e4f`。
- 不开始未授权的重做项：不改决策 003。初版屏障仍是普通玻璃。
- 拍板：玻璃规则已由决策 003 定案，本任务不改规则。写入玻璃后等到下一张有效网格快照再调用 `healFromStock`，与现有 `stockRepairRejected` 相同。半包覆至少一面玻璃、一面裸露组织。玻璃清单算进 M6.3 还是 M6.3a，见 open-questions 第 13 条，只影响何时勾选。
- 新增独立测试类。不要削弱 `TissueStockRepairTests` 里“玻璃覆盖伤口则拒绝”的断言。

## 失败条件
- 动手前要先复现的失败：当前 `TissueStockRepairTests` 只证明伤口格本身被玻璃占据时拒绝。`WoundFrontTests.linerBreach` 只做快照判定，没有余料落格。先新增 GameTest：完全玻璃空腔、半包覆、拆一格玻璃。当前 `healFromStock` 已走 `WoundFront`，这些写入路径**可能已经按判定拒绝或放行**；若新测试在实现前就通过，记为对照，任务改为把证据写入文档，不改决策 003。若半包覆误补封闭面、拆玻璃后仍拒绝、或玻璃被余料替换，按失败场次入库后再改写入路径。
- 修复后仍须拒绝的反例：完全包覆的空腔内部；玻璃仍在的覆盖面；拆玻璃前的半包覆封闭面；未登记空气；预留；写入否决回滚。对角相邻的玻璃不得被当成覆盖。空气和玻璃都不能传递修复源。
- 材料或库存必须保持的总量：拒绝时仓库余料仍在、伤口不被填。成功时只消耗与落格相同的一份。玻璃本身不是修补材料，也不能被余料替换。重载后计数不变。

## 验收
- 必须新增或保持通过的 GameTest：新玻璃写入成功/拒绝用例；保持 `WoundFrontTests`、`TissueTests.identityAndLining`、`TissueStockRepairTests`。
- 必须跑的命令（默认用质量手册第 6 节，与当前 CI 一致）：质量手册第 6 节全套，含全量 `./gradlew -Pflex -PsableLab runGameTestServer` 与基线核对。
- 需要的客户端 / 专用服 / 双人证据：本次以 GameTest 为最低证据。弯曲中的真实余料落格、客户端、专用服记未验证。
- 日志标记：新测试自备稳定标记，建议区分 sealed、half、breach、reload。
- 全量 GameTest 通过数必须与当前 HEAD 一致，并写明是全量还是专项子集。

## 文档
- 要更新的 docs/：`docs/flex-tissue-repair.md` 或新的玻璃写入实验记录；GameTest 基线；交接
- 是否更新 ROADMAP.md（仅整条验收满足才勾选）：否
- 是否更新 README.md（仅可玩范围变化）：否
- 是否追加决策记录：否，除非实施中改了决策 003

## 报告格式
用中文回复，并包含：
1. 分支、提交、PR
2. 改了什么
3. 跑了哪些命令，结果分开写：离线校验、默认构建、柔性构建、GameTest 全量或子集、客户端、专用服
4. 未验证项
5. 失败与反例
6. 回退方式
7. 下一项及其依赖
