# 任务

## 目标
- 路线图编号：M6.3a
- Issue：#3
- 这一次只交付：采集或修补被拒绝、玩家撤销、断线或读取旧档时，不误清空玩家自己的容器。同化容器的保护继续有效。
- 玩家或开发者能观察到的变化：自己的箱子还在，里面的东西还在。失败的操作不会把箱子变空。

## 基线
- 开发分支：main
- 起始提交：接手时的 `main` HEAD。开工前确认 13 已合入。本任务起草时为 `e1b006d`，全量 GameTest 基线 358。
- 先核对：git status --short --branch；git log -5 --oneline；git remote -v
- 必读：README.md 可玩范围；ROADMAP.md 顶部；AGENTS.md；docs/process/codex-quality-playbook.md；docs/process/open-questions.md；docs/decisions/0004-assimilation.md；docs/flex-tissue-identity.md；`TissueIdentityTests.playerChestCannotClaimTissue`；`TissueIdentityTests.sameStateForeignChest`；任务 13 的实验记录
- 主人原话里的约束、否定和撤回：拒绝、撤销、断线和旧档不误清空玩家容器。

## 约束
- 遵守 AGENTS.md 的设计硬规则和决策编号。
- 身体只使用真实方块。不新增控制实体、展示实体库存或第二份可操作库存。
- 玩家后来放置的箱子不会自动同化。
- 不扩大本次范围。明确不做：真身体采集（任务 14）、改存档格式、改 `StormTunnelTests`。
- 不开始未授权的重做项：不把旧档里无法判别的容器强制改成同化或强制清空。
- 新增独立测试类。保持既有身份测试。

## 失败条件
- 动手前要先复现的失败：现有身份测试已覆盖换箱、权限中改库存等反例。先核对这些测试是否覆盖任务 13 的修补格采集被拒绝、断线或旧档重读。缺少的对照先补上；若拒绝路径会清空玩家箱子，测试必须失败。失败场次入库。
- 修复后仍须拒绝的反例：玩家箱子被当成同化容器销毁；换入的同名箱子沿用旧身份被拆；取消事件后仍掉落或仍清空；旧档重读后库存对不上。
- 材料或库存必须保持的总量：玩家容器内物品总量在拒绝、撤销、断线和重读后保持不变。同化容器按决策 004 处理，不得波及旁边的玩家箱子。

## 验收
- 必须新增或保持通过的 GameTest：新拒绝/旧档用例；保持 `TissueIdentityTests`、`TissueTransferTests` 与任务 13 测试。
- 必须跑的命令（默认用质量手册第 6 节，与当前 CI 一致）：质量手册第 6 节全套，含全量柔性 GameTest 与基线核对。
- 需要的客户端 / 专用服 / 双人证据：GameTest 为最低证据。真实断线客户端记未验证。完整进程重启若未跑，标未验证。
- 日志标记：新测试自备稳定标记，建议区分 rejectKeep、reloadKeep、playerChest。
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
