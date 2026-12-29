# 任务

## 目标
- 路线图编号：M6.3
- Issue：#3
- 这一次只交付：在测试末地工坊夹具上，用仓库余料依次补上两处已登记伤口。每成功一块，仓库少一份，落格外观符合决策 004。第二块必须等第一块进入下一张有效网格快照后才能成为修复源。
- 玩家或开发者能观察到的变化：两处伤口都被真实材料填上，仓库按成功次数扣账；中途拒绝时两处伤口与仓库都保持可核对。

## 基线
- 开发分支：main
- 起始提交：接手时的 `main` HEAD。本任务起草时为 `e1b006d`，全量 GameTest 基线 358。
- 先核对：git status --short --branch；git log -5 --oneline；git remote -v
- 必读：README.md 可玩范围；ROADMAP.md 顶部；AGENTS.md；docs/process/codex-quality-playbook.md；docs/process/takeover-inventory.md；docs/process/open-questions.md；docs/decisions/0003-wound-lining.md；docs/decisions/0004-assimilation.md；docs/decisions/0005-full-size-intake.md；docs/flex-tissue-repair.md；docs/flex-tissue-identity.md
- 主人原话里的约束、否定和撤回：身体必须是真实方块；否定轴向插层生长；修复不得封玩家通道、不得改机器地址。不要恢复 `09a8e4f`。

## 约束
- 遵守 AGENTS.md 的设计硬规则和决策编号。
- 身体只使用真实方块。不新增控制实体、展示实体库存或第二份可操作库存。
- 修复走 WoundFront、组织账本、玻璃衬里和同化外观。
- 写入后核对快照、事件、复查和回滚。禁止只靠一次比较就宣布成功并扣账。
- 不扩大本次范围。明确不做：全身自动修补、`/flex swallow` 接线、`StageSupply` 改投、原体维写入、客户端演出、改 `StormScars`、改 `StormTunnelTests`、恢复 `09a8e4f`。
- 不开始未授权的重做项：不改决策 003/004/005 的规则正文。不把 `peekNatural` 的取材顺序改成别的策略，除非先写入待拍板清单。
- 拍板：见 open-questions 第 11 条。用户确认维持现有做法前，本任务只沿用当前树上的单块提交、眼睛选伤口和 `peekNatural` 字典序，不改这些规则。若用户改选，先停。一次只提交一块、第二处等新快照，沿用现有修补文档，不另开新规则。
- 新增独立测试类，不要改 `TissueStockRepairTests` 的既有两则用例，除非为共用夹具做了不影响原断言的提取。

## 失败条件
- 动手前要先复现的失败：当前树没有覆盖“两块余料依次补上两处已登记伤口”的 GameTest。先新增测试：准备两处 `WoundFront.Reason.READY` 伤口和两块天然余料，连续两次 `healFromStock`。当前 `healFromStock` 每次只提交一块，两处互不相邻的伤口连续调用后**可能已经成功**；若成功，把这次通过记为对照，不要为了制造失败去改选面。仍须让下列缺口在实现前失败或缺少断言：一次调用不得连补两格；相邻第二层必须等第一块进入新快照后才能成为修复源；同一份余料不能成功两次。把失败或对照的用例名和日志要点写入实验文档。
- 修复后仍须拒绝的反例：空仓库；未登记空气；玻璃盖住的伤口；预留格；玩家已填上的伤口；放置事件否决后回滚；第一块尚未进入新快照时不得把第二处不相邻伤口之外的隔层一次补完；同一份余料不能成功两次。既有 `TissueStockRepairTests.stockWoundRepaired` 与 `stockRepairRejected` 必须继续通过。
- 材料或库存必须保持的总量：开始时仓库 N 块、世界伤口为空。每成功一次，仓库减一、世界上多一格真实材料。拒绝时仓库与世界不得同时持有同一份余料。NBT 往返后不得复制。来源与目标不能同时持有同一份材料。

## 验收
- 必须新增或保持通过的 GameTest：新增多处余料修补成功用例与对应拒绝用例；保持 `TissueStockRepairTests`、`TissueRepairTests`、`TissueIdentityTests.deliveredGrassStartsNextLayer`、`WoundFrontTests`。
- 必须跑的命令（默认用质量手册第 6 节，与当前 CI 一致）：
  - `git diff --check`
  - `python3 tools/check_flex_grid.py`
  - `python3 tools/check_flexible_room.py`
  - `python3 -B -m unittest discover -s tools -p 'test_*.py'`
  - `./gradlew build`
  - `./gradlew -Pflex verifySableRelease build`
  - `python3 -B tools/verify_flex.py --jar build/flex/libs/witherstorm-*.jar`
  - `./gradlew -PsableLab runGameTestServer`
  - `./gradlew -Pflex -PsableLab runGameTestServer`
  - `python3 -B tools/check_takeover.py`
  - `python3 -B tools/check_gametest_baseline.py --gametest <本次柔性 GameTest 日志>`
  - `python3 -B tools/check_commit_messages.py`
- 需要的客户端 / 专用服 / 双人证据：本次以 GameTest 为最低证据。客户端、专用服、双人记未验证。
- 日志标记：新测试自备稳定标记，建议包含两处伤口坐标、仓库前后计数、同化与重载结果。
- 全量 GameTest 通过数必须与当前 HEAD 一致，并写明是全量还是专项子集。增删测试时同一提交更新 `docs/process/gametest-baseline.txt`。

## 文档
- 要更新的 docs/：`docs/flex-tissue-repair.md`；必要时接手清单中的守护测试行；`docs/process/gametest-baseline.txt`；`docs/process/handover-latest.md`
- 是否更新 ROADMAP.md（仅整条验收满足才勾选）：否，M6.3 保持空框，可在条目下补一句已做/未做
- 是否更新 README.md（仅可玩范围变化）：否
- 是否追加决策记录：不改决策规则则不追加。若改变选伤口或取材规则，先追加待拍板清单，不擅自写新决策编号冒充用户已拍板

## 报告格式
用中文回复，并包含：
1. 分支、提交、PR
2. 改了什么
3. 跑了哪些命令，结果分开写：离线校验、默认构建、柔性构建、GameTest 全量或子集、客户端、专用服
4. 未验证项
5. 失败与反例
6. 回退方式
7. 下一项及其依赖
