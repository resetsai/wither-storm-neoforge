# 任务

## 目标
- 路线图编号：M6.3a
- Issue：#3
- 这一次只交付：两名创造玩家同时空手去抓同一份还在飞的整格材料时，至多一人得到它。另一人被拒绝，材料不会复制，也不会同时进仓库。
- 玩家或开发者能观察到的变化：只有一个人手里出现那一格；另一个人抓空。放回后原状态还在。

## 基线
- 开发分支：main
- 起始提交：接手时的 `main` HEAD。本任务起草时为 `e1b006d`，全量 GameTest 基线 358。
- 先核对：git status --short --branch；git log -5 --oneline；git remote -v
- 必读：README.md 可玩范围；ROADMAP.md 顶部；AGENTS.md；docs/process/codex-quality-playbook.md；docs/process/open-questions.md；docs/decisions/0006-interception.md；docs/flex-stage-hand.md；`CarryTests.catchAndReturn`；`CarryStageTests`；`StageSupply.pick` / `intercept`
- 主人原话里的约束、否定和撤回：空手右键拦截后可以带走和放回。原状态与 NBT 在同化前保持。

## 约束
- 遵守 AGENTS.md 的设计硬规则和决策编号。
- 身体只使用真实方块。不新增控制实体、展示实体库存或第二份可操作库存。
- 抓住的材料不进玩家背包。持有中不能再抓第二格。
- 不扩大本次范围。明确不做：修补改投、普通物品采集细则、改 `StormTunnelTests`、真实双客户端画面（可标未验证）。
- 不开始未授权的重做项：不放宽距离、遮挡或过期拒绝来换一次通过。
- 可与任务 13、16 并行，只要不改修补入口和同一批拦截实现文件。

## 失败条件
- 动手前要先复现的失败：当前拦截测试以单人抓住并放回为主。先新增对照：两名创造玩家对同一飞行 ID 提交拦截。若实现前两人都能拿到，或一人拿到后仓库仍加一，测试必须失败。失败场次入库。
- 修复后仍须拒绝的反例：非创造模式；主手有物品；超距；遮挡；过期点击；同一人持有中再抓第二格；断线后材料被清空；已入仓材料再次被抓。既有 `CarryTests.catchAndReturn` 必须继续通过。
- 材料或库存必须保持的总量：同一 ID 只能处于在途、一人手持、已放回、已入仓之一。两人不能同时持有。拒绝后材料仍在原去向。

## 验收
- 必须新增或保持通过的 GameTest：新双人争抢用例；保持 `CarryTests`、`CarryStageTests`、`StageSupplyTests`。
- 必须跑的命令（默认用质量手册第 6 节，与当前 CI 一致）：质量手册第 6 节全套，含全量柔性 GameTest 与基线核对。
- 需要的客户端 / 专用服 / 双人证据：GameTest 可构造两名玩家。真实双客户端争抢记未验证。
- 日志标记：新测试自备稳定标记，建议区分 winner、loser、replay。
- 全量 GameTest 通过数必须与当前 HEAD 一致，并写明是全量还是专项子集。

## 文档
- 要更新的 docs/：`docs/flex-stage-hand.md`；GameTest 基线；交接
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
