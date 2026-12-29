# Codex 质量手册

本文从 `feat/flexible-volume` 的真实历史还原 Codex 时期的工作方式，供后续代理按同一质量和同一风格继续开发。细节在这里；每次接手先读的硬规则在根目录 [AGENTS.md](../../AGENTS.md)。任务怎么下、PR 怎么审，分别见[任务提示模板](task-prompt-template.md)和[审查清单](review-checklist.md)。

调研基线：开发分支在 `6af489d` 已前向回滚到 Codex 最后一次提交 `ba06b9e` 的文件树。`main` 仍停在 `e9033f6`。审计原文见 [2026-12 审计](../audit/2026-12-antigravity-audit.md)和[流程还原](../audit/codex-workflow.md)。审计写于回滚前的 `c9234da`，其中 358/360 计数和 `tools/record_showcase.sh` 描述的是当时 HEAD，不是当前开发线。

作者统计（截至 `6af489d`）：`Codex <codex@users.noreply.github.com>` 346 次；`TH MX <resetsail2024@gmail.com>` 47 次，说明风格与 Codex 同期一致；`resetsai` 5 次，含交接后 4 次和回滚 1 次。Issue 与 PR 评论由 GitHub 用户 `resetsai` 发表；Codex 时期评论带 `chatgpt-codex-connector`，交接后部分评论带 `antigravity-for-github`。git 作者名本身不写工具名。

## 1. 工作流

### 1.1 接手

Codex 把接手写成固定顺序，并写进 `e9033f6` 的 `AGENTS.md`：

1. `git status --short --branch`、`git log -3 --oneline`、`git remote -v`。
2. 读 `README.md` 的可玩范围，读 `ROADMAP.md` 顶部。有 Issue 时按 Issue 验收范围；没有另行指定时，取依赖已满足的第一项未完成条目。
3. 读 `docs/architecture.md`、相关 `docs/decisions/` 和实验记录。旧说明与当前决策冲突时按当前决策。
4. 先写失败条件或对照，再改代码。一次提交保持可独立验证。不把开发实验写成玩家功能。

开发线是 `feat/flexible-volume`，集成入口是草稿 PR #5。不要把 `main` 的 README 当成当前进度。例：`e9033f6` 确立全体积架构、路线图和交接规范；`65d7f12` 以 `M1.1` 为题接通独立维度机器。

### 1.2 一次只做一件可回退的事

后期 Codex 提交说明都是一句中文，写清做了什么、验证了什么，并带 Issue 号。抽查正文为空，证据放在同提交的文档、日志摘录和 Issue/PR 评论里。

| 例子 | 说明 | 同提交文件 |
| --- | --- | --- |
| `ba06b9e` | 第二臂松键前按九格界拆分两次真实输入，验证上升与过期拒绝 (#7) | `StormSupport.java`、`StormJoinTests.java`、`docs/flex-storm-lease-handoff.md`、实机摘录 |
| `29e07e8` | 以真实足迹处理逻辑钟重复时的连续四段，保留过期拒绝 (#7) | 3 个文件，86 行新增 |
| `6c34f2e` | 实拍双侧卡颌再试与撤去支撑，核验两次止点和零扣格 (#6) (#1) | 文档、失败/对照摘录、截图、离线校验脚本 |
| `993b22a` | 拦住方弹擦过半砖角点与同刻侧撞，保留同面平墙授权 (#2) (#1) | 实现、测试、文档 |

最近 80 个 Codex 提交的中位规模是 5 个文件、176 行新增；其中 68 个同时改了 `docs/`、`ROADMAP.md`、`AGENTS.md` 或 `README.md`。早期里程碑提交更大，例如 `65d7f12` 一次 22 个文件，但仍同步路线图、交接和生命周期日志。

一次提交只覆盖一个失败条件。专项 GameTest 通过、全量 GameTest 通过、客户端实录通过，要分开写。`docs/flex-storm-lease-handoff.md` 多次写明“隔离副本 42/49 项通过”和“下面命令在完整工程会运行所有已启用的柔性测试。本次仅报告实际跑过的专项子集。”

### 1.3 先写失败条件

动手前写下：路线图编号、这次要让哪条失败条件变成可复现、修复后仍须拒绝的反例、这次不做什么。

典型顺序：

1. 先补会失败的 GameTest、离线脚本或对照日志。
2. 再改实现。
3. 保留修复前失败、修复后仍拒绝的反例。
4. 失败场次入库，不改写成通过。

例：`docs/flex-scan.md` 记录连续加载同一 GameTest 世界时 `coatRoomGuard` 两次失败，随后定位残留梯子物品，并保留同坐标反例。`docs/flex-storm-lease-handoff.md` 把第十四、十五、十七、十八、十九、二十、二十一档的失败实录留下来，验收命令预期非零退出。`a386963` 的说明是“按原交接点与逐刻落脚重验同姿态边界，记录第二十档重复时钟 (#7)”。

### 1.4 验证分层

Codex 把结果拆开写，不拼成一次端到端验收：

| 层 | 典型命令或场景 | 记录方式 |
| --- | --- | --- |
| 离线几何 | `python3 tools/check_flex_grid.py`、`python3 tools/check_flexible_room.py` | 通过或失败 |
| 离线工具与入库日志 | `python3 -B -m unittest discover -s tools -p 'test_*.py'`，以及本次改动对应的 `tools/check_*.py` | 项数、反例数 |
| 默认构建 | `./gradlew build` | 0.3.0 JAR |
| 柔性构建 | `./gradlew -Pflex verifySableRelease build`，再 `python3 -B tools/verify_flex.py --jar build/flex/libs/witherstorm-*.jar` | JAR 内容、类数 |
| 柔性 GameTest | `./gradlew -Pflex -PsableLab runGameTestServer` | `All N required tests passed`、失败名、日志标记 |
| Sable GameTest | `./gradlew -PsableLab runGameTestServer` | 审计在 `ba06b9e` 记为 12/12 |
| 原稿绑定 | 触及原稿时 `python3 -B tools/bind_storm.py` | 源码、体积、绑定一致 |
| 真实客户端 / 专用服 / 双人 | Showcase 脚本、独立服、双客户端 | 版本、命令、机位、刻数、失败条件 |

GitHub Actions 在推送和 PR 上跑几何脚本、离线校验、默认构建和柔性构建。GameTest 只在手动 `workflow_dispatch` 时跑。推送构建通过只说明构建和离线校验通过。Codex 在 PR #5 评论里反复把“本地 GameTest”和“GitHub Build”分开写，例如 2026-12-28 23:01 的评论写明默认构建与柔性构建通过，Sable 12/12、柔性 267/267，并写“此次未另开双人游戏”。

`tools/verify_flex.py --gametest` 只要求不少于 28 项必过测试，并核对接力标记。它不能代替报告当前全量通过数。全量数字以当次日志的 `All N required tests passed` 为准。

### 1.5 文档、路线图、Issue

行为、命令或验收范围变了，就改对应 `docs/`。只有整条验收满足才勾选 `ROADMAP.md`。部分完成保持空框，并写已做和未做。改变可玩范围才改 `README.md`。重大设计变化追加带编号的决策。

Issue 评论的 Codex 写法见 #7 在 2026-12-29 04:24 的评论：先给证据链接和提交号，再给数字、反例和离线复核命令，最后写“接下来验证……”和仍未覆盖的范围。PR #5 在 2026-12-28 18:31 至 2026-12-29 04:27 之间有连续进度记录。之后 Codex 仍提交到 05:37 的 `ba06b9e`，PR 评论没有继续更新到最后一次提交。后续代理在推送后要补上这一段，不能把“评论停更”当成可以不写证据。

### 1.6 提交说明与 PR

提交说明用中文短句，带 Issue 号，不写工具宣传，不把未验证路径写成已接通。PR 正文用 [.github/pull_request_template.md](../../.github/pull_request_template.md) 的三节：改动与范围、验证记录、风险与未验证项。草稿 PR #5 的正文把已验证场景和未验证项分开，并指向路线图、架构和交接。

交接至少写：当前分支和提交、已验证范围、未验证范围、已知失败或反例、下一项及其依赖。

## 2. 代码风格

抽样范围：`ba06b9e` 树上的 `src/flex`（250 个 Java 文件）。中位 115 行，九成不超过 290 行，最大 `StormStage.java` 769 行。类按职责切开，不为“好看”做大重构。

### 2.1 布局与命名

- 包根是 `io.github.resetsai.witherstorm.flex`。运动在 `flex.motion`，表皮在 `flex.skin`，体积在 `flex.volume`，Mixin 在 `flex.mixin`。没有单独的 `client` 包。
- 客户端类用 `@EventBusSubscriber(modid="witherstorm", value=Dist.CLIENT)`，例如 `BeamOverlay`、`FlexRenderer`、`FlexInput`、`CartRenderer`。服务端逻辑留在默认订阅或显式服务端路径。专用服不得加载客户端类。
- 类型名是职责名词：`WoundFront`、`TissueBook`、`TissueRepair`、`GrowthLedger`、`StormSupport`、`StormPacket`。测试类以 `Tests` 结尾，方法名是行为短语：`independentFaces`、`damagedArmRepaired`、`reservedArmNotRepaired`、`sameTickOffer`。
- 数据驱动部分放在 `src/flex/resources`：维度、标签、战利品、原创方块模型、着色器和 `data/witherstorm/rig/storm-v1.json`。原稿体积由 `models/storm-v1` 在 `-Pflex` 时打包。

### 2.2 注释、空值、日志

- 文档和玩家可见拒绝理由用中文。Java 注释、日志标记和断言消息以英文短句为主，说明不变量。例：`WoundFront` 的类注释写 “One local decision against one immutable material snapshot”；`TissueRepair.install` 写 “A veto on the chosen cell never authorizes a fallback placement elsewhere.”
- Javadoc 用在类型和不变量上，不给每个 getter 写空注释。`src/flex` 约 241 个文件里有约 527 处 `/**`。
- 不用 `@Nullable`。缺失用 `Optional`、提前 `return null`/`false`，或 `GrowthRules.require` 抛出带中文理由的 `IllegalStateException`。
- 日志用 `LogUtils.getLogger()` 或 `com.mojang.logging.LogUtils`。测试在 `h.succeed()` 前打稳定标记，例如 `WOUND_FACES`、`PATCH_VISIT`、`FLEX_REPAIR_TEST`。文档和离线脚本按这些标记复核。

### 2.3 服务端权威、网络、存档

- 服务端改真实方块和库存。客户端只收姿态、窗口和显示所需数据。`StormPacket` 在紧凑构造器里拒绝互相冲突的模式、比例和时钟，注释写明不向客户端发送材料、认领者或方块编辑。
- 网络包实现 `CustomPacketPayload`，自带 `TYPE` 与 `StreamCodec`。现有包包括 `StormPacket`、`StormSupportPacket`、`StormWindowPacket`、`ActionPacket`、`FlowPacket` 等。协议版本变化要写进交接，避免新旧端混用。PR #5 的 K 快照评论写过 `flow2` 与 `flex10` 必须同步更新双端。
- 持久状态走 `SavedData`：`FlexRig`、`GrowthLedger`、`StormEyeLedger`、`StormStage`。登记表保存 UUID、地址、台账和恢复信息，不再另存一份可操作库存。`FlexRig` 注明反序列化后的记录不能直接获准重建机器。
- 管理命令与游玩命令分开。`StormConfig` 的注释是 “Separate command tree: a delegation never grants permission to use /flex.” 权限检查用 `hasPermission(2)`，受托人不能因此获得生成、试射或破坏地形的权限。

### 2.4 写入、比较、失败回滚

`TissueRepair.place` 是材料落格的对照实现：

1. 先确认目标是空气且 `canSurvive`。
2. 用 `captureBlockSnapshots` 捕获本次写入。
3. 放置事件被取消、复查失败、或邻格材料被第三方改掉，则返回失败。
4. 只有自己写下的那一格才回滚；注释写 “Never undo a third party's replacement, even on veto.”
5. 成功后才 `item.discard()`，再通知邻居并保存台账。

这里的 `grid.getBlockState(at)!=state` 比较的是原版 intern 的 `BlockState`。`WoundFrontTests` 里也有 `result.reason()==WoundFront.Reason.GLASS_FACE` 这种枚举引用比较。禁止的是：写入后只用一次比较就宣布成功并扣账，却不走伤口判定、组织账本、同化外观和失败回滚。`BlockState` 内容是否相同，应用 `equals` 或 `is`；不要把“碰巧拿到另一个相等实例”当成没写上。

`StormSupport.actorMap` 的注释写明：`Entity.equals` 比较可复用的网络编号，接触或材料收据必须属于同一个实例，重生后也不能复用。

### 2.5 性能习惯

- 先做局部判定，再考虑全卷扫描。`WoundFront.inspect` 只看目标和六邻；测试断言组织查询次数不超过 7。
- 热路径避免每角点读世界。`StormSupport` 的注释是 “No entity classification and no world reads per corner.”
- 文档里的耗时写清机器、核数、是否软件渲染、测的是哪一段。软件光栅帧率不能写成 RTX 4070 Laptop 的结论。例：PR #5 在 2026-12-29 04:27 的评论。

## 3. 测试风格

### 3.1 结构

柔性测试在 `src/flexTests`，由 `-Pflex -PsableLab` 编进开发运行。类上使用：

```java
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class WoundFrontTests {
    @GameTest(template = "joint")
    public static void independentFaces(GameTestHelper h) { ... }
}
```

`ba06b9e` 的 `src/flexTests` 有 343 个 `@GameTest` 方法。全量 `./gradlew -Pflex -PsableLab runGameTestServer` 还会跑 `src/blockTests` 与 `src/sableLab` 里启用的测试。审计在该提交上本地得到柔性 355/355、Sable 12/12。报告时写命令和 `All N required tests passed`，不要用某一个源集的注解个数代替全量结果。

夹具模板是 `joint`。需要更长时间的用例显式写 `timeoutTicks`。测试世界是测试末地，不能代替正式的 `witherstorm:workshop` 或 `witherstorm:body_v1`。

### 3.2 正例、反例、守恒

一个行为通常同时有成功路径和拒绝路径。`TissueRepairTests.damagedArmRepaired` 与 `reservedArmNotRepaired` 成对出现；后者在预留格上断言材料仍活着、伤口仍空。`WoundFrontTests.independentFaces` 穷举 64 种邻面，玻璃完整时必须得到 `GLASS_FACE`。`StormJoinTests.sameTickOffer` 在接受同刻观察的同时，拒绝跳跃、位移、过期版本和错误 UUID。

材料测试核對来源是否已空、交付是否只有一件、拒绝时物品是否仍在。跨维度或容器操作核對总量。

### 3.3 什么叫已验证

| 说法 | 最低证据 |
| --- | --- |
| 某 GameTest 通过 | 当次日志里的用例名和 `All N required tests passed` |
| 专项子集通过 | 写明启用了哪些类、多少项；并声明完整工程会跑全量 |
| 全量回归通过 | 当前提交上的全量命令和通过数 |
| 客户端通过 | 版本、命令、机位、刻数、失败条件；截图与文字一致 |
| 离线反例通过 | 校验脚本拒绝了哪些改写；这不是游戏内反例 |

失败必须记录：失败用例名、日志要点、是否复跑、复跑环境、是否仍失败。`docs/flex-scan.md` 和 `docs/flex-storm-lease-handoff.md` 是合格写法。手动 GameTest CI 失败后不记录，是交接后审计指出的问题。

## 4. 文档与决策风格

### 4.1 实验文档

Codex 实验文档通常按这个顺序写：

1. 这篇记录什么、不记录什么。
2. 命令、版本、夹具、机位。
3. 实测数字和日志标记。
4. 反例和失败场次。
5. 明确未验证项。

`docs/flex.md`、`docs/flex-tissue.md`、`docs/flex-tissue-repair.md`、`docs/flex-storm-lease-handoff.md` 都是这种结构。`flex-tissue-repair.md` 在 Codex 基线上写明：未验证真实客户端、完整进程重启或多主体共享物料。

### 4.2 决策记录

`docs/decisions/` 用四位编号。`0002` 标题是 “ADR 002 · 玩家建筑与内腔默认一起弯曲”，含状态、要解决的问题、决策表、其他方案与代价、哪些结果会要求重新评审。`0003`、`0004` 以“已采纳”开头，写原因、规则、验证与边界。`0009`、`0011` 把禁止项写成可测试的句子，例如创造模式持钻石剑不能挖海晶灯。实现和测试引用这些编号，不在代码注释里另起一套规则。

### 4.3 路线图与 README

`ROADMAP.md` 顶部是当前轨道和已知限制。勾选代表该条注明范围内的证据已入库。部分完成保留空框。`README.md` 的“现在能做什么”表把已验证范围和还缺什么分成两列。局部夹具结果不能写成 3,000 格全身已可玩。

数字必须能在当前提交上复查。历史文档可以保留“当次 33 项测试通过”这种带环境的旧计数；路线图和 README 若写“当前全量”，必须对应当前 HEAD。

## 5. 交接后必须禁止的做法

下列条目来自回滚前 4 个非 Codex 提交的审计，以及这些提交自己的 Issue 评论。`6af489d` 已把代码恢复到 `ba06b9e`。禁令仍然有效，防止同一类做法再出现。

1. **用一次比较代替写入协议。** `09a8e4f` 的 `StormScars.applyRepair` 在 `setBlock` 后用 `==` 判断成功。比较失败时世界里可能已经放上方块，仓库却不扣账。落格必须走与 `TissueRepair` 同类的快照、事件、复查和回滚，再更新台账。
2. **绕过 `WoundFront`、玻璃衬里、组织账本或同化。** 决策 003、004 要求修复只接受仍为空、有损伤记录、允许施工且有裸露组织邻居的地址；落格后外观是完整风暴方块。`findRepairable` 只找空气缺口和完整碰撞邻居，不能当作修复判定。
3. **让显示缓存直接改权威维度。** `StormScars` 在 Codex 基线上负责缺口显示。审计指出后来的写入没有同步组织账本，类注释仍写只负责显示。
4. **成功路径没有 GameTest 和实机记录，提交说明却写成链路已接通。** `09a8e4f` 新增的测试覆盖空仓库拒绝和计数，没有覆盖把一块余料补进原体缺口。
5. **提交说明和截图超出证据。** `69df2d9` 把预览立方体写成“严格内接” `SweepGuard`，几何上不成立；随后被 `c9234da` 回退。
6. **不记录失败的 GameTest。** `09a8e4f` 的手动 GameTest CI 中 `opentunnel` 失败，Issue 没有记下这次失败和复跑。
7. **文档计数与当前 HEAD 不一致。** 回滚前 `ROADMAP.md` 和 `docs/flex-tissue-lining.md` 仍写 358 项，实际已是 360 项。
8. **回退不清理残留脚本。** `tools/record_showcase.sh` 会删除展示存档，演出回退后仍留在树上。
9. **把日志字符串替换写成游戏内反例。** 回滚前所谓 16 项反例是对已保存日志做替换。
10. **Issue 评论在回退后不更正。** #3 在 07:39 的评论仍把已撤回的翻滚和粒子写成当前进度。
11. **直接在开发分支上堆不可独立回退的提交，或 force-push。** 回滚使用前向提交 `6af489d`，这是正确方向；日常仍应按可独立验证的单元提交。
12. **把专项子集、软件渲染或夹具结果写成全尺寸、全量或目标硬件验收。**

另外：Issue 评论的 GitHub App 显示交接后部分进度由 Antigravity 发表。审计当时只根据 git 作者切换判断工具，这一点以评论里的 App 名为准。`TH MX` 的 47 次提交仍未逐条做代码审计。

## 6. 每次提交前的最低动作

按改动类型执行，缺一项就在交接里写未验证：

```sh
git diff --check
python3 tools/check_flex_grid.py
python3 tools/check_flexible_room.py
python3 -B -m unittest discover -s tools -p 'test_*.py'
./gradlew build
./gradlew -Pflex verifySableRelease build
python3 -B tools/verify_flex.py --jar build/flex/libs/witherstorm-*.jar
```

柔性玩法、测试或资源有改动时，再跑：

```sh
./gradlew -PsableLab runGameTestServer
./gradlew -Pflex -PsableLab runGameTestServer
```

触及原稿时加 `python3 -B tools/bind_storm.py`。触及某条已入库日志时，跑对应的 `tools/check_*.py`。文档-only 改动至少做 `git diff --check`、打开相对链接，并确认文中数字与当前树一致。

## 7. 本手册的自检演示

任务原稿建议的演示是：把 `ROADMAP.md` 第 112 行和 `docs/flex-tissue-lining.md` 第 44 行的 358 改成 360，并删除 `tools/record_showcase.sh`。这三项只存在于回滚前的 `c9234da`。当前 `feat/flexible-volume` 在 `6af489d`，文件树与 `ba06b9e` 一致，没有 `flex-tissue-lining.md`，也没有 `record_showcase.sh`。按“先核对现场”的规则，不能在已经消失的文件上做演示，也不能为了演示把已回滚的代码加回来。本次不启动 `09a8e4f` 的原体修补重做。

当前树上真实存在的同类问题是：Codex 最后几次提交已经把第十三至二十一档的观察交接、失败实录和专项测试写进 `docs/flex-storm-lease-handoff.md`，最后一次提交是 `ba06b9e`；`README.md` 的“踩上活动触手”和 `ROADMAP.md` 的 M6.5b 第 1 条仍停在更早的跨界与超距记录，没有指向这份末期证据。按本手册，这是文档与当前证据不同步，而且 M6.5b 仍未整条验收，不能勾选。

演示步骤：

1. 核对分支是基于 `feat/flexible-volume` 的 `6af489d`，工作树无玩法改动。
2. 失败条件：读者只看 README/路线图时，会以为第 2 臂通行证据停在 `flex-storm-handoff.md` 与 `flex-storm-ground.md`，看不到 `ba06b9e` 已记录的失败档和“松键上升没有通过”。
3. 只改 `README.md` 与 `ROADMAP.md` 的对应句子，补上链接和未通过结论。不改 Java，不改 GameTest，不把 M6.5b 勾选。
4. 文档检查：`git diff --check`，确认新链接指向现存文件。
5. 本次不跑 GameTest，因为没有改代码。构建仍按仓库要求执行，结果写在 PR 里。

演示完成后，下一项仍是路线图里依赖已满足的未完成玩法，而不是把这次文档同步写成交互验收完成。
