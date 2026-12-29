# 任务

## 目标
- 路线图编号：M6.3a
- Issue：#3
- 这一次只交付：在测试末地工坊里，对一块已经同化的修补格分别做精准采集和普通拆取。精准采集取回原来的方块和能安全保存的数据。普通拆取只掉风暴方块，并销毁其中内容。
- 玩家或开发者能观察到的变化：同一格用两种拆法，掉落不同；玩家自己放的箱子不适用这套销毁规则。

## 基线
- 开发分支：main
- 起始提交：接手时的 `main` HEAD。开工前确认 01 已合入。本任务起草时为 `e1b006d`，全量 GameTest 基线 358。
- 先核对：git status --short --branch；git log -5 --oneline；git remote -v
- 必读：README.md 可玩范围；ROADMAP.md 顶部；AGENTS.md；docs/process/codex-quality-playbook.md；docs/process/open-questions.md；docs/decisions/0004-assimilation.md；docs/flex-tissue-identity.md；`TissueHarvest.java`；`TissueIdentityTests`；`TissueStockRepairTests`
- 主人原话里的约束、否定和撤回：同化后外观是完整风暴方块。不要按方块种类推断组织身份。

## 约束
- 遵守 AGENTS.md 的设计硬规则和决策编号。
- 身体只使用真实方块。不新增控制实体、展示实体库存或第二份可操作库存。
- 采集规则只适用于已同化材料。玩家放置物、原生通道和普通地形不适用销毁规则。
- 不扩大本次范围。明确不做：真身体采集（任务 14）、拦截争抢、改 `StormTunnelTests`、改决策 004。
- 不开始未授权的重做项：不把普通拆取改成掉原物。
- 新增独立测试类。保持既有 `TissueIdentityTests` 断言。

## 失败条件
- 动手前要先复现的失败：当前同化采集主要覆盖吸附来的容器和身份对账，没有覆盖“余料修补后的格子再被两种方式拆开”。先新增 GameTest：补上一格后精准采集与普通拆取。若现有采集入口已经对修补格生效，记为对照；若修补格仍按普通方块掉落或精准采集拿不到原物，测试必须失败。失败场次入库。
- 修复后仍须拒绝的反例：玩家自己放的箱子被当成同化材料销毁；拒绝、无权限或目标变化时仍移除方块；普通拆取掉出原容器内容；一次操作产生两次掉落。
- 材料或库存必须保持的总量：精准采集后原物只出现一次。普通拆取后内容物总量按决策 004 销毁，不得在别处再出现一份。拒绝时世界与掉落都不变。

## 验收
- 必须新增或保持通过的 GameTest：新修补格采集用例；保持 `TissueIdentityTests`、`TissueTransferTests`、`TissueStockRepairTests`。
- 必须跑的命令（默认用质量手册第 6 节，与当前 CI 一致）：质量手册第 6 节全套，含全量柔性 GameTest 与基线核对。
- 需要的客户端 / 专用服 / 双人证据：本次以 GameTest 为最低证据。真实客户端采集记未验证。
- 日志标记：新测试自备稳定标记，建议区分 precise、ordinary、playerChest。
- 全量 GameTest 通过数必须与当前 HEAD 一致，并写明是全量还是专项子集。

## 文档
- 要更新的 docs/：`docs/flex-tissue-identity.md` 或新实验记录；GameTest 基线；交接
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
