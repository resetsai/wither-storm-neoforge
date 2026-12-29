# 任务

## 目标
- 路线图编号：M6.3
- Issue：#3
- 这一次只交付：为 3,000 格原稿准备稀疏伤口账本。只有权威维度里真实原格从原稿实心变为空气、且该地址按规则属于可修复组织时，才登记局部缺损。原生空气、玩家后放的方块、未加载或未知格不登记为可修补伤口。本次不向原体写入修补方块。
- 玩家或开发者能观察到的变化：开发者能查询某次真实挖空是否进入伤口账本；显示用的 `StormScars` 仍然只负责缺口外观。

## 基线
- 开发分支：main
- 起始提交：接手时的 `main` HEAD。本任务起草时为 `e1b006d`，全量 GameTest 基线 358。开工前确认 open-questions 第 2 条已由用户拍板；未拍板则停。
- 先核对：git status --short --branch；git log -5 --oneline；git remote -v
- 必读：README.md 可玩范围；ROADMAP.md 顶部；AGENTS.md；docs/process/codex-quality-playbook.md；docs/process/open-questions.md；docs/decisions/0003-wound-lining.md；docs/decisions/0007-authored-model.md；docs/decisions/0009-local-damage.md；docs/flex-tissue.md；docs/flex-tissue-sections.md；docs/flex-storm-scars.md；docs/flex-storm-edits.md；docs/flex-original-world.md；`TissueBook.java`；`StormScars.java`；`StormEdits.java`；`FlexTests.coupledGridLifecycle` 关于 GameTestServer 忽略数据包维度的注释
- 主人原话里的约束、否定和撤回：尺度是约 3,000 格完全体。日常开发以建筑原稿为准。不要把 44 格长臂结果写成全身验收。不要恢复 `09a8e4f`。

## 约束
- 遵守 AGENTS.md 的设计硬规则和决策编号。
- 身体只使用真实方块。不新增控制实体、展示实体库存或第二份可操作库存。
- `StormScars` 保持 display-only，禁止在其中出现 `setBlock`。`StormEdits` 继续只做稀疏投影，不写回世界。
- 不得把工坊 `TissueBook` 的逐格 HashMap 直接套到 4,293,537,655 个原稿实心格上。`docs/flex-tissue-sections.md` 的 `TissueSections` 目前只在测试源集，未接入生产存档。
- 不扩大本次范围。明确不做：余料落格、`StageSupply` 改投、客户端演出、全体积常驻加载、改 `StormTunnelTests`、改原稿体积文件。
- 不开始未授权的重做项：不从玩家施工历史反推旧档身份。旧档无法判别时保守处理，沿用决策 003。
- 拍板：开工前必须等 open-questions 第 2 条。未拍板不得选定稀疏规则，也不得把工坊逐格账本套到全身。`TissueSections` 仍只是测试索引。
- GameTestServer 不能加载 `witherstorm:body_v1`。本次 GameTest 用 `StormAssets` / `StormEdits` 与测试世界中的真实方块对照登记规则。真实原体维证据留给任务 10，不得在本任务宣称已在 `body_v1` 验收。

## 失败条件
- 动手前要先复现的失败：当前原体维没有组织伤口账本。`StormScars` 只根据非空气变空气更新显示。先新增 GameTest 或可重复的服务端对照：真实挖空一格原稿固体后，查询不到可修补伤口登记。该对照在实现前必须失败。失败场次入库。
- 修复后仍须拒绝的反例：原稿原生空气被登记为伤口；未加载或 `UNKNOWN` 格被登记；仅主世界投影变化、原体维未改时登记；把显示缓存当权威；玩家新放的方块获得组织身份；事件取消或挖空失败仍登记。
- 材料或库存必须保持的总量：本任务不移动材料。登记伤口不得生成物品、不得改仓库计数。

## 验收
- 必须新增或保持通过的 GameTest：新稀疏伤口登记成功与拒绝用例；保持 `StormFixtureTests`、`TissueSectionsTests`、`WoundFrontTests`。`tools/check_takeover.py` 必须继续通过，包括 `StormScars` 不得 `setBlock`。
- 必须跑的命令（默认用质量手册第 6 节，与当前 CI 一致）：质量手册第 6 节全套；触及原稿读取时加 `python3 -B tools/bind_storm.py`；若改动疤痕或编辑记录，跑 `python3 -B tools/check_storm_scars.py` 与 `python3 tools/check_storm_edits.py`。
- 需要的客户端 / 专用服 / 双人证据：GameTest 只证明登记规则。真实 `body_v1` 挖空与重载记到任务 10，本任务标未验证。
- 日志标记：新测试自备稳定标记，建议区分 authoredSolid、nativeAir、unloaded、playerPlace。
- 全量 GameTest 通过数必须与当前 HEAD 一致，并写明是全量还是专项子集。

## 文档
- 要更新的 docs/：新实验记录，写清稀疏规则、GameTest 与原体维的差别、未验证项；接手清单若新增守护文件则补一行；GameTest 基线；交接；若实施需要改身份规则，先写入 `docs/process/open-questions.md` 并停下来等用户拍板
- 是否更新 ROADMAP.md（仅整条验收满足才勾选）：否
- 是否更新 README.md（仅可玩范围变化）：否
- 是否追加决策记录：若把“原稿实心默认是组织”写成长期规则，应追加决策记录；在用户拍板前先记入待拍板清单，不把未确认规则写成已采纳决策

## 报告格式
用中文回复，并包含：
1. 分支、提交、PR
2. 改了什么
3. 跑了哪些命令，结果分开写：离线校验、默认构建、柔性构建、GameTest 全量或子集、客户端、专用服
4. 未验证项
5. 失败与反例
6. 回退方式
7. 下一项及其依赖
