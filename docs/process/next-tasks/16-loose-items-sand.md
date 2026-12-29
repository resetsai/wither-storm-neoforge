# 任务

## 目标
- 路线图编号：M6.3a
- Issue：#3
- 这一次只交付：普通掉落物和装备继续随气流移动，仍可拾取、钓回、被漏斗收纳，但不能拿去修补伤口。落沙保持原来的落地和掉落，不因为靠近风暴就改成修补材料。
- 玩家或开发者能观察到的变化：掉在地上的物品还能捡回来；伤口不会被这些物品填上；沙子仍会落下。

## 基线
- 开发分支：main
- 起始提交：接手时的 `main` HEAD。本任务起草时为 `e1b006d`，全量 GameTest 基线 358。
- 先核对：git status --short --branch；git log -5 --oneline；git remote -v
- 必读：README.md 可玩范围；ROADMAP.md 顶部；AGENTS.md；docs/process/codex-quality-playbook.md；docs/process/open-questions.md；docs/decisions/0005-full-size-intake.md；docs/decisions/0006-interception.md；docs/flex-orbit-lab.md；`LooseItemFlowTests`；`OrbitFieldTests.wallsAndSand`；`OrbitFieldTests.nativeLifetimeAndIntake`
- 主人原话里的约束、否定和撤回：普通物品受气流影响但不作修补材料。吸引不能靠强载远区或重建实体延寿。

## 约束
- 遵守 AGENTS.md 的设计硬规则和决策编号。
- 身体只使用真实方块。不新增控制实体、展示实体库存或第二份可操作库存。
- 保留物品原来的寿命和落沙原来的落地时间。不得反复生成替身延寿。
- 不扩大本次范围。明确不做：整格拦截、修补改投、改 `StormTunnelTests`、为搜寻掉落物加载新区块。
- 不开始未授权的重做项：不把普通物品写进修补仓库。
- 可与任务 13、15 并行。

## 失败条件
- 动手前要先复现的失败：现有 `LooseItemFlowTests` 和 `OrbitFieldTests.wallsAndSand` 已覆盖部分气流与落沙。先核对这些测试是否已经禁止“普通物品补伤口”和“落沙被收成修补材料”。若缺少与伤口或仓库的对照，先补会失败的测试。若现有测试已覆盖，记为对照，只补缺口。失败场次入库。
- 修复后仍须拒绝的反例：普通物品进入修补；装备被收进物料仓当方块；落沙被改成飞行修补材料后不再落地；用重建实体延长寿命；为吸物品强载远区。
- 材料或库存必须保持的总量：普通物品数量不因气流增加或减少，除非原版拾取、漏斗或烧毁。落沙落地后仍是原来的那一份。修补仓库不因普通物品增加。

## 验收
- 必须新增或保持通过的 GameTest：缺口用例；保持 `LooseItemFlowTests`、`OrbitFieldTests`。
- 必须跑的命令（默认用质量手册第 6 节，与当前 CI 一致）：质量手册第 6 节全套，含全量柔性 GameTest 与基线核对。
- 需要的客户端 / 专用服 / 双人证据：本次以 GameTest 为最低证据。真实客户端捡拾记未验证。
- 日志标记：新测试自备稳定标记，建议区分 looseItem、sandLand、notRepair。
- 全量 GameTest 通过数必须与当前 HEAD 一致，并写明是全量还是专项子集。

## 文档
- 要更新的 docs/：必要时补实验记录中的边界句；GameTest 基线；交接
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
