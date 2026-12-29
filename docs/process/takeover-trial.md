# 接手试验提案

下面这项只提案，本 PR 不实施。它用来证明接手后的代理能按 Codex 的质量和机械护栏做一件真正的开发，而不是只改文档。

建议任务：Issue #3 / M6.3。先为“原体缺口修补必须走 `WoundFront`、组织账本、玻璃衬里和同化”写出会失败的 GameTest，再改实现。不要恢复回滚前 `09a8e4f` 的写法。

```text
# 任务

## 目标
- 路线图编号：M6.3
- Issue：#3
- 这一次只交付：在测试维度证明一块真实余料能补进已登记伤口，并且拒绝路径保持拒绝
- 玩家或开发者能观察到的变化：成功修补后伤口被真实材料填上，仓库少一份，落格外观符合决策 004

## 基线
- 开发分支：feat/flexible-volume
- 起始提交：接手时的 HEAD
- 先核对：git status --short --branch；git log -5 --oneline；git remote -v
- 必读：README.md 可玩范围；ROADMAP.md 顶部；AGENTS.md；docs/process/codex-quality-playbook.md；docs/process/takeover-inventory.md；docs/decisions/0003-wound-lining.md；docs/decisions/0004-assimilation.md；docs/flex-tissue-repair.md

## 约束
- 遵守 AGENTS.md 的设计硬规则和决策编号。
- 身体只使用真实方块。不新增控制实体、展示实体库存或第二份可操作库存。
- 修复走 WoundFront、组织账本、玻璃衬里和同化外观。
- 不扩大本次范围。明确不做：全身自动修补、客户端演出、改显示缓存去写方块
- 不开始未授权的重做项：不要直接恢复 09a8e4f

## 失败条件
- 动手前要先复现的失败：当前没有覆盖“成功把一块余料补进已登记伤口并扣账”的 GameTest
- 修复后仍须拒绝的反例：玻璃覆盖、预留格、未登记空气、空仓库、写入失败后仓库与世界各留一份
- 材料或库存必须保持的总量：来源与目标不能同时持有同一份材料

## 验收
- 必须新增或保持通过的 GameTest：成功修补、扣账、玻璃拒绝、预留拒绝、重载后不复制
- 必须跑的命令：质量手册第 6 节，含全量柔性 GameTest
- 需要的客户端 / 专用服 / 双人证据：本次至少 GameTest；客户端另记未验证
- 日志标记：新测试自备稳定标记
- 全量 GameTest 通过数必须与更新后的 docs/process/gametest-baseline.txt 一致

## 文档
- 要更新的 docs/：对应修复记录、接手清单、GameTest 基线
- 是否更新 ROADMAP.md：仅整条验收满足才勾选，本次保持空框
- 是否更新 README.md：可玩范围未变则不改
- 是否追加决策记录：不改决策规则则不追加

## 报告格式
用中文回复，并包含分支、提交、命令结果、未验证项、失败与反例、回退方式和下一項。
```
