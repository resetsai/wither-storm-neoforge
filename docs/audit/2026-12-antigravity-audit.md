# 2026-12 开发过程与代码质量审计

审计对象：`resetsai/wither-storm-neoforge`。这是 NeoForge 1.21.1 的凋零风暴模组，身体由真实方块构成。

审计性质：只读。没有改玩法或源码。本文和 `docs/audit/codex-workflow.md` 是本次仅有的仓库改动。

审计日期：2026-12-29。

## 1. 结论

交接发生在 Codex 的最后一次提交 `ba06b9e`（2026-12-29 05:37:13 UTC）之后。其后 `feat/flexible-volume` 上只有 4 个提交，作者和提交者都是 `resetsai <175731911+resetsai@users.noreply.github.com>`。仓库、提交说明、Issue 和 PR 评论里都没有出现 Antigravity 或 Gemini 字样。把这 4 个提交归到 Antigravity，依据是仓库主人的说明，以及这次作者身份切换；git 本身没有写下工具名。

总体判断：交接后的代码仍能构建，当前 HEAD 的柔性 GameTest 为 360/360。质量下降主要在验收纪律，不在“工程完全停摆”。具体表现是：提交说明和截图超出证据，新增的 3,000 格修补成功路径没有 GameTest，路线图仍写 358 项测试，Issue #3 的进度评论停在已被回退的演出提交上。`09a8e4f` 需要重做后再保留。`69df2d9` 的演出改动已被 `c9234da` 撤回，应保持撤回。`b25528b` 的长臂修复飞行可以保留，但要补证据和文档。

Codex 时期也有很高的提交密度和很长的说明，后期单次提交的中位间隔约 116 秒。它的优势是同一套交接文件、决策编号、反例和“未验证项”写法一直维持到 `ba06b9e`。

## 2. 如何判定交接

### 2.1 查过的范围

- 远程分支只有 `main`、`art/storm-volume-v1`、`feat/flexible-volume`。
- `git log --all` 共 397 个提交，且全部能从 `feat/flexible-volume` 走到。没有游离提交。
- 作者统计：`Codex <codex@users.noreply.github.com>` 346 次；`TH MX <resetsail2024@gmail.com>` 47 次；`resetsai <175731911+resetsai@users.noreply.github.com>` 4 次。提交者与作者一致。
- 全部提交都没有 `Co-authored-by` 或其他工具署名。
- 在 GitHub 上搜索 Antigravity、Gemini、Codex、ChatGPT，Issue 和 PR 均无匹配。
- 唯一的长期集成入口是草稿 PR #5，头分支为 `feat/flexible-volume`，基线为 `main`。#1、#2、#3、#4、#6、#7 是 Issue。

### 2.2 时间线

| 时间 (UTC) | 提交 | 作者 | 说明 |
| --- | --- | --- | --- |
| 2026-12-28 10:15 | `08a8796` | Codex | 初始化工程 |
| 2026-12-28 18:55 | `65c11af` | TH MX | 3,000 格本体原稿，位于 `art/storm-volume-v1` |
| 2026-12-28 23:18 至 2026-12-29 05:18 | 46 个提交 | TH MX | 与 Codex 提交交错，说明风格相同 |
| 2026-12-29 05:37:13 | `ba06b9e` | Codex | Codex 最后一次提交，Issue #7 |
| 2026-12-29 06:56:29 | `b25528b` | resetsai | 交接后第 1 个提交，Issue #3 |
| 2026-12-29 07:38:46 | `69df2d9` | resetsai | 飞行预览翻滚与粒子 |
| 2026-12-29 07:46:21 | `09a8e4f` | resetsai | 3,000 格原体余料修补 |
| 2026-12-29 07:58:47 | `c9234da` | resetsai | 回退 `69df2d9` 的演出改动，当前分支尖端 |

`ba06b9e` 与 `b25528b` 之间相隔约 79 分钟。此前 Codex 提交的中位间隔约 116 秒。作者从 `Codex` 换成仓库主人的 GitHub noreply 身份，并且之后不再出现 Codex 提交。

### 2.3 明确项与存疑项

明确：

- 最后一次 Codex 提交是 `ba06b9e`。
- 交接后需要逐条审计的提交是 `b25528b`、`69df2d9`、`09a8e4f`、`c9234da`。
- 这 4 个提交都直接推在 `feat/flexible-volume` 上，说明末尾带 `(#3)`。

存疑：

- 提交没有写 Antigravity 或 Gemini。工具归属依赖主人说明。
- `TH MX` 的 47 个提交发生在 Codex 仍在提交的同一时段，说明风格与 Codex 一致，内容包含代码、测试和实机记录。它们不是“Codex 停止之后”的提交。本审计把它们算作 Codex 时期的并行作者，不把它们算进交接后的 4 个提交。若主人确认 `TH MX` 也是另一套工具，需要另开审计。
- `resetsai` 这个 git 身份只在交接后出现。PR 和 Issue 评论一直由 GitHub 用户 `resetsai` 发表，包括 Codex 时期的进度评论。评论作者不能单独用来区分工具。

## 3. 构建与测试

环境：Linux，OpenJDK 21.0.13，Python 3.12.3。两个提交分别在独立 worktree 中构建。客户端 Showcase、Iris/Sodium 光影和 RTX 4070 实机没有在本次环境重跑。

### 3.1 最后一次 Codex 提交 `ba06b9e`

| 检查 | 结果 |
| --- | --- |
| `python3 tools/check_flex_grid.py` | 通过 |
| `python3 tools/check_flexible_room.py` | 通过 |
| `python3 -B -m unittest discover -s tools -p 'test_*.py'` | 40 项通过 |
| `python3 -B tools/verify_flex.py --pair` | 通过 |
| `./gradlew build` | 产出 `build/blocks/libs/witherstorm-0.3.0.jar` |
| `./gradlew -Pflex verifySableRelease build` | 产出 `build/flex/libs/witherstorm-0.4.0-alpha.1.jar` |
| `./gradlew -PsableLab runGameTestServer` | 12/12 通过 |
| `./gradlew -Pflex -PsableLab runGameTestServer` | 355/355 通过，用时 2.954 min |

该提交的 GitHub 推送构建和 PR 构建成功。Codex 时期没有手动触发带 GameTest 的工作流；仓库里仅有的 3 次 `workflow_dispatch` 都发生在交接后。

### 3.2 当前 HEAD `c9234da`

| 检查 | 结果 |
| --- | --- |
| 几何脚本、单元测试 | 通过；单元测试 43 项 |
| `tools/check_tissue_lining.py --negatives docs/flex-tissue-lining-results.txt` | 通过，16 项反例 |
| `./gradlew build` | 产出 0.3.0 JAR |
| `./gradlew -Pflex verifySableRelease build` | 产出 0.4.0-alpha.1 JAR |
| `python3 -B tools/verify_flex.py --jar ...` | 通过，254 个生产类 |
| `./gradlew -PsableLab runGameTestServer` | 12/12 通过 |
| `./gradlew -Pflex -PsableLab runGameTestServer` | 360/360 通过，用时 2.994 min |

HEAD 日志中能看到新测试标记：`FLEX_LINING_FLIGHT`、`FLEX_LINING_MIDFLIGHT`、`FLEX_ASSIM_SIDE`、`STORM_RESERVE_TAKE`、`STORM_SUPPLY_REPAIR`。没有 `STORM_SCAR_REPAIR`，因为现有测试没有走到原体修补成功路径。

### 3.3 GitHub Actions

| 提交 | 推送/PR 构建 | 手动 GameTest |
| --- | --- | --- |
| `ba06b9e` | 成功 | 未触发 |
| `b25528b` | 成功 | 未触发 |
| `69df2d9` | 成功 | [成功](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52474537848) |
| `09a8e4f` | 成功 | [失败](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52475610837)：360 项中 `opentunnel` 失败，`Occupied tunnel` |
| `c9234da` | 成功 | [成功](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52477351750)：360/360 |

`opentunnel` 位于 `src/flexTests/java/io/github/resetsai/witherstorm/flex/StormTunnelTests.java` 第 86–104 行，要求隧道周围格子为空。`09a8e4f` 没有改这个测试。HEAD 的同名 CI 和本次本地 GameTest 都通过。因此这次失败更像环境或残留方块导致的不稳定，还不能单凭一次 CI 判定为 `09a8e4f` 引入的必现回归。它仍然说明：手动 GameTest 失败后，后续提交没有在 Issue 里记录这次失败。

## 4. 交接后逐条审计

判定用语：良好、可接受、有问题、有害。

### 4.1 `b25528b` 接入 `/flex repair` 持久修复飞行

判定：**可接受**。

意图：在长臂夹具上增加修复飞行，覆盖玻璃衬里、弯曲重载和同化箱对照。对应 Issue #3。

实际改动：

- `FlexEvents` 增加 `/flex repair <from> <to>`。
- `GrowthLedger` 增加 `ToRepair`、`beginRepairFlight`，修复目标取最近的 `WoundFront.Reason.READY` 伤口，见 `GrowthLedger.java` 第 220–241 行。
- `StormIntake` 增加 `Mode.REPAIR`，容器来源和非金属天然材料在启动前拒绝。
- 新增 `TissueLiningFlightTests`、`tools/check_tissue_lining.py`、展示脚本和 6 张截图。
- `ROADMAP.md` 记录长臂夹具结果，M6.3 仍保持未勾选。这一点符合“整条验收完成才勾选”。

本次本地 GameTest 证明三条新测试能通过，日志标记与入库摘录一致。`check_tissue_lining.py` 能拦住它自己定义的 16 处日志改写。

问题：

- 命令的 `to` 只用于限定 1～4 格来源列，见 `StormIntake.java` 第 52–57 行。真正落点由 `repairSite` 另选最近伤口。文档写成 `/flex repair <from> <to>`，容易理解成 `to` 是伤口。
- `docs/flex-tissue-lining.md` 和截图不完全相符。`tissue-lining-before.jpg` 的说明是修复前，画面里洞口已经有花岗岩。`tissue-lining-breach.jpg` 的说明是方解石完成破口修复，画面里洞口仍是褐色花岗岩纹理，看不到方解石，也看不到决策 004 要求的风暴方块外壳。同化箱对照图能看到普通木箱，旁边有深色方块，这一张较吻合。
- `docs/flex-tissue-lining-results.txt` 是摘录，不是完整 GameTest 日志。校验器只认标记行。
- 路线图把“16 项反例”写成验收证据。这些反例是对已保存日志做字符串替换，不是游戏内反例。

建议：保留实现。重拍并改说明，写清 `to` 的含义，把测试计数改成当前值。

### 4.2 `69df2d9` 增强飞行材料翻滚同化表现并新增 MP4 录屏脚本

判定：**有问题**。

意图：让飞行预览翻滚、带粒子，并在接近目标时显示同化。

实际改动：`IntakeDisplay` 改为按来源方块显示、旋转和发粒子；`StormIntake` 把飞行年龄传给预览；新增 `tools/record_showcase.sh`；文档和截图跟着改。

问题：

- 提交说明和 Issue #3 评论把这次改动写成已完成的表现增强。约 20 分钟后的 `c9234da` 将其撤回，说明当时的验收没有守住。
- 文档声称 `BODY=0.38`、`±18°` 翻滚严格内接于 `SweepGuard` 的 `HALF=0.24`。边长 0.38 的立方体半边长是 0.19，小于 0.24；旋转后轴对齐包围盒会变大。半空间对角线约为 `0.38 * sqrt(3) / 2 ≈ 0.329`，大于 0.24。 “严格内接”不成立。
- 这次提交没有新的 GameTest。表现变化只靠截图和说明。
- `record_showcase.sh` 会删除 `run/flex-showcase` 下的存档和截图。脚本留在 HEAD，回退提交没有删它。

建议：保持 `c9234da` 的回退。若以后重做表现，先补几何证明和对照截图，再提交。

### 4.3 `09a8e4f` 接入 3,000 格原体真实余料缺口修补链路与守恒测试

判定：**有问题**。

意图：用整模仓库里的真实余料修补原体维度中的裸露缺口，并做守恒测试。

实际改动：

- `StormReserve.peekNatural` / `take` 按方块名排序取出天然材料。
- `StormScars.findRepairable` / `applyRepair` 在已加载区块里找原稿空气缺口并放入材料。
- `StageSupply.repairScar` 扣仓库、增加 `Repaired` 计数并落盘。
- `/flex storm repair` 调用 `StormWork.repair`。
- 新增 `StageSupplyRepairTests` 两个测试。

本次本地 360/360 通过，说明新增的两个测试本身能通过。它们覆盖的是空仓库拒绝、旧状态文本、错误的 `Repaired` 计数，以及仓库扣减顺序。成功把一块余料补进原体缺口的路径没有测试。日志里也没有 `STORM_SCAR_REPAIR`。

问题：

- 提交说明写“3,000 格原体真实余料缺口修补链路”。代码接上了命令和扣账，但成功修补没有 GameTest，也没有实机记录。`ROADMAP.md` 第 112 行仍写“仍待 3,000 格全尺寸本体上的全身修复”。说明和路线图不一致。
- `StormScars.java` 第 29–32 行的类注释仍写这个缓存只负责显示。`applyRepair` 第 252 行开始直接 `setBlock`。显示用的缺口表被拿来改权威维度，没有同步组织账本，也没有按决策 004 把落点显示为风暴方块。
- `applyRepair` 第 253 行用 `body.getBlockState(pos) == material` 判断写入成功。方块状态应比较内容。若写入后拿到的是另一个相等实例，函数会返回 false，而世界里的方块已经放下。随后 `repairScar` 不会扣仓库，同一份材料会同时留在仓库和世界里。
- `repairScar` 第 288 行在成功放块后设置 `failed = true`，再调用 `persist()`。`persist()` 成功时会把 `failed` 清回 false，见 `StageSupply.java` 第 142–147 行。成功路径不一定会永久锁账。若 `take` 或 `persist` 在方块已放下之后失败，账本会停在失败态，世界和仓库不再一致。
- `findRepairable` 第 222–236 行只要求缺口是空气、原稿不是空气、并且有一个完整碰撞邻居。它不走 `WoundFront`，不检查玻璃衬里决策里的裸露面规则，也不检查预留和机器空间。
- 该提交没有更新 `docs/`、`README.md` 或 `ROADMAP.md`。`/flex storm repair` 没有进入玩家文档。
- 该提交的手动 GameTest CI 失败。失败项是既有的 `opentunnel`，HEAD 复跑通过。提交说明和 Issue 都没有记录这次失败。

建议：重做后再保留。先补成功修补、扣账失败、玻璃衬里、同化外观和重载测试，再改引用比较和文档。在这些完成前，不要把 `/flex storm repair` 写成已验收能力。

### 4.4 `c9234da` 回退飞行预览翻滚与粒子演出

判定：**可接受**。

意图：撤回 `69df2d9` 的预览演出，恢复原来的风暴方块小预览。

实际改动：`IntakeDisplay.java` 和 `StormIntake.java` 回到 `b25528b` 的预览调用；文档和飞行截图回到撤回前的版本；删除同化闪光截图。

本次核对：HEAD 的 `IntakeDisplay` 与 `b25528b` 一致。本地 GameTest 360/360 通过。GitHub 手动 GameTest 也通过。

问题：

- 回退没有删除 `tools/record_showcase.sh`。
- `docs/flex-tissue-lining.md` 仍写 358 项 GameTest。`09a8e4f` 之后实际是 360 项。
- Issue #3 在 07:39 的评论仍把 `69df2d9` 的翻滚和粒子写成当前进度，回退后没有更正。
- 回退说明写“恢复基线简洁实现”。它恢复的是预览，没有处理 `09a8e4f` 的修补链路问题。

建议：保留这次回退。补删或收紧录屏脚本，并更正文档和 Issue 评论。

## 5. Codex 时期流程还原

完整步骤见 `docs/audit/codex-workflow.md`。这里只记录还原依据。

- 交接文件：`AGENTS.md` 要求先核对 git 现场，再读 README、路线图、架构和决策；先写失败条件，再改代码；一次提交保持可独立验证。
- 贡献流程：`CONTRIBUTING.md` 要求从 Issue 或路线图取一项，保留反例，按改动类型跑几何脚本、构建和 GameTest，并用 PR 模板写证据和未验证项。
- 分支：长期开发在 `feat/flexible-volume`，通过草稿 PR #5 跟踪。`main` 不作为日常集成线。
- 提交：Codex 346 次提交的说明都是中文短句，常带 Issue 号。抽查的提交正文为空。中位改动约 5 个文件。最近 40 个 Codex 提交里有 36 个同时改了文档、路线图或交接文件。
- 验证：CI 在推送和 PR 上跑几何脚本、离线日志校验、默认构建和柔性构建。GameTest 在工作流里是手动项。Codex 时期的 PR 评论把本地 GameTest 通过数和 GitHub 构建分开写，并写明客户端、专用服和未验证范围。
- 决策：`docs/decisions/` 用编号固定玻璃衬里、同化、局部损伤、原稿绑定等规则。实现和测试引用这些编号。
- 进度评论：PR #5 在 2026-12-28 18:31 至 2026-12-29 04:27 之间有连续进度记录。之后 Codex 仍提交到 05:37，但 PR 评论没有继续更新到最后一次 Codex 提交。Issue #7 的最后评论停在 04:24。

## 6. 两个时期对照

| 方面 | Codex 时期，截至 `ba06b9e` | 交接后，`b25528b` 至 `c9234da` |
| --- | --- | --- |
| 正确性 | 本地柔性 GameTest 355/355。提交说明通常小于或等于证据范围。 | 本地 360/360，新增测试能通过。`09a8e4f` 的成功修补路径没有被这些测试覆盖。`applyRepair` 的状态比较不可靠。 |
| 架构 | 显示缓存、组织账本、材料收据分开。决策 003/004 被测试引用。 | 长臂修复飞行沿用原有台账和伤口判定。原体修补绕过 `WoundFront` 和组织同化，并让原显示缓存直接改方块。 |
| 测试 | 新行为通常同时有 GameTest 和日志标记。反例写在测试里。 | 长臂修复有 3 个 GameTest。原体修补只有仓库和空账本测试。所谓 16 项反例是日志字符串替换。 |
| 提交卫生 | 作者身份稳定为 Codex。说明带 Issue 号。后期仍保持小步提交。 | 4 个提交都直接推到开发分支。其中 1 个在 20 分钟内被回退。回退不完整。 |
| 文档 | 多数提交同步文档，并区分已验证和未验证。 | `b25528b` 写了文档，但截图和计数有误。`09a8e4f` 没有文档。HEAD 路线图仍写 358 项。 |
| 性能 | 性能结论通常限定机位、软件渲染和未测硬件。 | 新文档写了 llvmpipe 的 29–30 FPS，并声明不代表 RTX 4070。这一点与 Codex 时期的限定写法一致。没有新的性能回归证据。 |
| NeoForge 实践 | 服务端改方块、GameTest、命令权限和存档台账沿用既有模式。 | `/flex repair` 沿用既有命令结构。`applyRepair` 使用 `UPDATE_ALL` 直接改原体维度，成功条件却用引用相等。 |

## 7. 问题清单

### 严重

1. **原体修补成功路径没有验证，且写入成功判断不可靠。**  
   位置：`StormScars.java` 第 242–260 行，`StageSupply.java` 第 277–296 行。  
   修复：用状态内容比较判断写入结果；先在测试维度做成功修补、扣账、重载和失败回滚；在此之前关闭或隐藏 `/flex storm repair`。

2. **原体修补绕过玻璃衬里、组织账本和同化外观。**  
   位置：`StormScars.findRepairable` 第 222–236 行，`applyRepair` 第 252 行。决策 003、004。  
   修复：复用伤口判定和组织同化；玻璃覆盖的面不得修补；落点外观与长臂修复一致。

### 高

3. **提交说明把未完成的 3,000 格修补写成已接通链路。**  
   位置：`09a8e4f` 的提交说明；`ROADMAP.md` 第 112 行仍写全身修复未验收。  
   修复：按实际测试改说明和路线图。未跑通的路径标为未验证。

4. **Issue #3 的进度评论在回退后仍然描述已撤回的翻滚和粒子。**  
   位置：Issue #3 评论，2026-12-29 07:39 UTC。  
   修复：补一条更正，写明 `c9234da` 已撤回演出，并写上当前 360 项结果和未验证项。

5. **`09a8e4f` 的手动 GameTest CI 失败后没有记录。**  
   位置：Actions run 52475610837，`opentunnel` / `Occupied tunnel`。  
   修复：在干净环境复跑；若是残留方块，给该测试加隔离；无论是否偶发，都把失败和复跑结果写进 Issue。

### 中

6. **长臂修复截图与说明不符。**  
   位置：`docs/flex-tissue-lining.md`，`docs/media/tissue/tissue-lining-before.jpg`，`tissue-lining-breach.jpg`。  
   修复：按修复前、飞行中、修复后重拍，并让画面中的方块与文字一致。

7. **`/flex repair <from> <to>` 的 `to` 容易被理解成伤口坐标。**  
   位置：`StormIntake.java` 第 52–57 行，`GrowthLedger.repairSite` 第 220–228 行。  
   修复：在命令反馈和文档中写明 `to` 只限定来源列，落点由最近的可修复伤口决定。若产品要求指定伤口，就改实现并补测试。

8. **路线图和修复文档仍写 358 项 GameTest。**  
   位置：`ROADMAP.md` 第 112 行，`docs/flex-tissue-lining.md` 第 44 行。当前是 360 项。  
   修复：改成当前通过数，并注明统计提交。

9. **`record_showcase.sh` 在演出回退后仍留在仓库，并会删除展示存档。**  
   位置：`tools/record_showcase.sh` 第 18–21 行。  
   修复：删除，或改成不默认清空存档，并写进贡献指南。

### 低

10. **`repairScar` 在 `persist()` 前手动设置 `failed = true`。**  
    位置：`StageSupply.java` 第 288–291 行。  
    修复：沿用 `persist()` 自己的失败闩，避免成功路径和失败路径各写一套状态。

11. **`StormScars` 的类注释仍写“只负责显示”。**  
    位置：`StormScars.java` 第 29–32 行。  
    修复：若保留写入职责，更新注释并写明权威范围；否则把写入移出该类。

12. **`main` 仍停在 `e9033f6`，与开发分支相差整个 M6 阶段。**  
    这是交接前就存在的集成状态，草稿 PR #5 已说明尚未合并。后续代理不要把 `main` 的 README 当成当前进度。

## 8. 交接后提交的保留、重做与回退

| 提交 | 建议 | 原因 |
| --- | --- | --- |
| `b25528b` | 保留，并补文档和截图 | 长臂修复飞行有 GameTest，本次 360 项中对应标记通过。问题和证据有关，实现可以继续作为夹具能力。 |
| `69df2d9` | 保持已回退 | 表现改动缺少测试，几何说明不成立，随后已被撤回。 |
| `09a8e4f` | 重做 | 成功修补未测，写入判断和守恒顺序有风险，并且绕过既有伤口与同化规则。 |
| `c9234da` | 保留 | 它撤回了有问题的演出。还需要补删残留脚本，并更正文档。 |

不建议把 HEAD 整段退回 `ba06b9e`。长臂修复飞行和对应测试有保留价值。需要停用或重做的是原体修补成功路径，以及与证据不符的文档。

## 9. 本次没有覆盖的范围

- 没有启动 Minecraft 客户端，没有重跑 Showcase，没有核对 Iris、Sodium 或目标显卡帧率。
- 没有在独立专用服上做双人连接。
- 没有对 Codex 时期的 346 个提交逐条重审。对照依据是流程文件、提交统计、PR 评论和两端构建结果。
- `TH MX` 的 47 个提交只做了作者和时间线核对，没有逐条做代码审计。
