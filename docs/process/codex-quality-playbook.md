# Codex 质量手册

本文还原 Codex 时期的工作方式，供后续代理按同一质量和同一风格继续开发。第一版只根据 git 历史推断。本版用仓库主人导出的 Codex 云端会话核对并补全。细节在这里；每次接手先读的硬规则在根目录 [AGENTS.md](../../AGENTS.md)。任务怎么下、PR 怎么审，分别见[任务提示模板](task-prompt-template.md)和[审查清单](review-checklist.md)。

调研基线：开发分支在 `6af489d` 已前向回滚到 Codex 最后一次提交 `ba06b9e` 的文件树。`main` 仍停在 `e9033f6`。审计原文见 [2026-12 审计](../audit/2026-12-antigravity-audit.md)和[流程还原](../audit/codex-workflow.md)。审计写于回滚前的 `c9234da`，其中 358/360 计数和 `tools/record_showcase.sh` 描述的是当时 HEAD，不是当前开发线。

会话导出含 33 轮对话、574 条带完整输出的命令，以及 279 条只有标题的补充命令。导出正文不入库。下文只保留能钉住规则的短句，并标明轮次。时间线按滚动位置把命令挂到轮次上，后期轮次的滚动区间互相重叠，所以“第 N 轮有多少条命令”不能当成该轮独占的工作量。对话轮次本身可以按主人原话引用。

作者统计（截至 `6af489d`）：`Codex <codex@users.noreply.github.com>` 346 次；`TH MX <resetsail2024@gmail.com>` 47 次，说明风格与 Codex 同期一致；`resetsai` 5 次，含交接后 4 次和回滚 1 次。Issue 与 PR 评论由 GitHub 用户 `resetsai` 发表；Codex 时期评论带 `chatgpt-codex-connector`，交接后部分评论带 `antigravity-for-github`。git 作者名本身不写工具名。

## 0. 主人意图与偏好

主人常用语音转写的中文，句子长、会重复、会自我修正。先抽出约束，再动手。主人当场否定的方案必须停用，不能因为旧文档还写着就继续做。

### 0.1 不可妥协的产品要求

- **整座凋零风暴都是纯方块，不是实体控制的身体。** 第 3 轮原话要求：“整一个都要纯方块”，“整一个是方块结构，不是实体控制的。” 第 2 轮 Codex 承认当时可玩原型把方块存在控制实体的局部体素里，还不能放原版箱子。后续实现必须把真实 `BlockState` 和方块实体放进世界存储。
- **能走、能爬、弯曲后仍能交互。** 第 3 轮要求沿水平触手走到竖直身体，再搭梯子上去，并调查弯曲后的移动、交互和位置判断。
- **否定轴向插层生长。** 第 3 轮明确否定“触手生长出来几个方块”：表面已有机器时，中间伸出一层会把机器弄坏。生长改为向空闲表面吸附真实材料。
- **跨关节机器必须继续工作。** 第 5、6 轮追问红石、多方块结构和从表面通到内部的机器能否跨过关节。主人要的是连贯的内部空间，不是分段刚体各自为政。
- **全体积一起弯，包括玩家建筑。** 第 8 轮 Codex 曾提出玩家工厂保持刚性。第 9 轮主人反问：独立维度里既然已经连着，为什么还要刚性区域。随后架构改为决策 002：默认不按玩家施工锁直。
- **Sable 能用就用，但不能代替真实方块和统一逻辑网格。** 第 3 轮：弯曲和世界移动若 Sable 支持最好，否则另议。第 8 轮后，Sable 用于工程臂的运动代理；整模后期改用自研姿态。裸物理盒托不住玩家，第 8、15 轮都用对照证明过。
- **尺度是约 3,000 格高的完全体。** 第 19、20 轮否定按 44 格试验臂放大的交接。第 21 轮要求交接只写清高度等硬限制，造型交给建筑会话。第 23 轮确认 3,000 格指整座，并要求保留活动部位分组，不必物理拆开。
- **材料尊重原作，但不把全身做成黑曜石。** 第 26 轮“你就用原版方块做”被第 27 轮撤回。第 28 轮限定建筑会话只用原版方块。第 29 轮要求主工程也走原版风格，原版不够时再加贴近高版本原版风格的方块。第 31 轮纠正“全身黑曜石”的记忆：黑曜石有剧情依据，但不能当成全身材质清单。
- **动作要有重量和接触，不是循环摆动。** 第 31 轮要求研究 3A 级动作。验收看抓取误差、动作突变、穿墙和乘员滑移。

### 0.2 主人怎样纠正代理

| 轮次 | 主人做了什么 | 代理应怎样接 |
| --- | --- | --- |
| 3 | 否定旧生长方案，要求先调查再继续 | 停用被否定的方案，用实验回答，不辩解 |
| 7、8 | “先说出你的架构”；“仔细调查研究，充分思考，明确我们的架构” | 先给可核对的架构和实验，再大规模写代码 |
| 9 | 否定默认刚性区域 | 按主人的问题改决策，并留下被取代的旧规则 |
| 10 | 要求长期路线图和 GitHub 规范，让后续任何 agent 都能接着做 | 把目标、验收和交接写进仓库 |
| 11、12 | 已有仓库就不要再建；找不到时先列出候选 | 先核实远程身份，不改投其他项目，不擅自新建 |
| 16 | 要求用子代理加速 | 子代理可以并行，主会话仍对集成结果负责 |
| 17、25 | 专用服 EULA 先问一次；之后视为后续隔离测试授权 | 未授权不写 `eula=true`；授权范围只限隔离测试服 |
| 19–21 | 交接文字太小、约束太细就重写 | 交接写接口和硬限制，不替对方规定造型 |
| 22 | “你继续专注自己的工作” | 建筑会话进行时，主工程继续自己的验证 |
| 27 | “说错了 上一条当我没说” | 立即撤回被取消的指令 |
| 30、32 | 要进度，要最终目标 | 分开写已验证、未验证和不能换算的完成比例 |

### 0.3 什么叫完成

主人要的完成是：游戏里能按声明的范围走、挖、建、开箱，失败和限制写清楚，后续代理能按仓库继续。第 27、30 轮 Codex 自己写过：路线图勾选统计的是技术实验验收，不能换算成整款模组完成百分比。局部 GameTest 通过、44 格长臂能走、软件渲染能出图，都不等于 3,000 格本体已经可玩。

## 1. 工作流

### 1.1 接手

Codex 把接手写成固定顺序，并写进 `e9033f6` 的 `AGENTS.md`：

1. `git status --short --branch`、`git log -3 --oneline`、`git remote -v`。
2. 读 `README.md` 的可玩范围，读 `ROADMAP.md` 顶部。有 Issue 时按 Issue 验收范围；没有另行指定时，取依赖已满足的第一项未完成条目。
3. 读 `docs/architecture.md`、相关 `docs/decisions/` 和实验记录。旧说明与当前决策冲突时按当前决策。
4. 先写失败条件或对照，再改代码。一次提交保持可独立验证。不把开发实验写成玩家功能。

当前接手还要读[接手清单](takeover-inventory.md)、[会话交接协议](session-handover.md)、[最近一次交接](handover-latest.md)和[待用户拍板的问题](open-questions.md)。

开发线是单分支 `main`。每项工作从 `main` 开短命功能分支，用 PR 合入 `main`，合并后删除功能分支。当前进度以 `main` 为准。历史上集成入口曾是草稿 PR #5，头分支 `feat/flexible-volume`。例：`e9033f6` 确立全体积架构、路线图和交接规范；`65d7f12` 以 `M1.1` 为题接通独立维度机器。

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

行为、命令或验收范围变了，就改对应 `docs/`。只有整条验收满足才勾选 `ROADMAP.md`。部分完成保持空框，并写已做和未做。改变可玩范围才改 `README.md`。重大设计变化追加带编号的决策。遇到需要拍板的设计问题，写入 [待用户拍板的问题](open-questions.md) 并在报告中提出，不擅自定。用户拍板后按惯例写成 `docs/decisions/` 下的编号决策记录。

Issue 评论的 Codex 写法见 #7 在 2026-12-29 04:24 的评论：先给证据链接和提交号，再给数字、反例和离线复核命令，最后写“接下来验证……”和仍未覆盖的范围。PR #5 在 2026-12-28 18:31 至 2026-12-29 04:27 之间有连续进度记录。之后 Codex 仍提交到 05:37 的 `ba06b9e`，PR 评论没有继续更新到最后一次提交。后续代理在推送后要补上这一段，不能把“评论停更”当成可以不写证据。

### 1.6 提交说明与 PR

提交说明用中文短句，写清做了什么和验证了什么。后期提交常带 Issue 号。早期提交例如 `00054a4`、`e9033f6`、`6052ed3` 没有 Issue 号，因为当时仓库和 Issue 还不存在。不写工具宣传，不把未验证路径写成已接通。PR 正文用 [.github/pull_request_template.md](../../.github/pull_request_template.md) 的三节：改动与范围、验证记录、风险与未验证项。草稿 PR #5 的正文把已验证场景和未验证项分开，并指向路线图、架构和交接。IndexedDB 快照显示 PR #5 一直保持 Draft，头分支 `feat/flexible-volume`，基线 `main`。

交接至少写：当前分支和提交、已验证范围、未验证范围、已知失败或反例、下一项及其依赖。

### 1.7 会话里实际看到的工作循环

下面按导出里的命令还原。早期命令能对上第 1、8、9、15 轮；后期大量 `-Pflex` 命令落在滚动重叠区，只能确定做法，不能把每条命令精确派给某一句主人原话。

**先看现场，再读代码。** 第 8、9、15 轮反复出现：

```sh
git status --short --branch
git log -3 --oneline
git remote -v
```

第 15 轮在写路线图前先跑 `python3 tools/check_flex_grid.py` 和 `python3 tools/check_flexible_room.py`，再读 `docs/architecture.md`、`build.gradle` 和现有试验文档。第 23 轮在改弹体表现前执行 `git status --short --branch; git log -10 --oneline; cat AGENTS.md`。

**改之前先复现，改之后按层验证。** 早期典型顺序是：

```sh
./gradlew --offline build
./gradlew --offline -PsableLab runGameTestServer -x downloadAssets
```

日志写到仓库外，再用 `rg` 搜 `failed at`、`BUILD`、`tests passed` 和本次标记。第 8 轮跨关节试验如此；失败后改夹具再跑 `joints2` 到 `joints6`。柔性主线后期改为：

```sh
./gradlew -Pflex verifySableRelease build
./gradlew --offline -Pflex -PsableLab runGameTestServer -x downloadAssets
python3 -B tools/verify_flex.py --pair --gametest <日志> --jar build/flex/libs/witherstorm-0.4.0-alpha.1.jar
```

导出里一份打包脚本把默认构建、柔性构建、Sable GameTest、柔性 GameTest 和 `verify_flex.py` 写成固定顺序。客户端验收另开 `-Pflex -Pshowcase runClient`，只使用专用测试存档。

**失败先找原因，再重跑，并留下记录。** 第 1 轮相关日志里出现过 `walkandclimb failed` 和 `BUILD FAILED`，随后改测试再跑。第 15 轮对话写明：双人测试坐标越出网格后先修正再重跑；爬梯卡在 0.2 格后改贴梯面；回程偏差 0.45 格后改脚底参考点；两个客户端共用 Gradle 缓存导致一方缺类，随后分开缓存。第 16 轮把“仍待修复”的活塞碰撞差异留在通过的测试集里，并写明要改到零差异才算过。第 23 轮附近一次 Showcase 启动失败后，把首次等待从 110 刻延长到 360 刻再复测。第 32 轮两次更正自己刚说错的取景时序，并把跨面前的位置纠正继续记为失败。

**提交勤，推送前核对远程。** 导出能看到的提交命令使用 `git -c user.name=Codex -c user.email=codex@users.noreply.github.com commit`，说明是中文短句。推送前核对 `git remote get-url --push origin` 和当前分支。第 11、12 轮在 GitHub 返回 404 时没有新建仓库，也没有改推其他项目。第 32 轮对话多次写“已推到 GitHub”，并分开写本地 GameTest 与 GitHub 构建。

**进度用短讯，不把中间状态写成完成。** 第 15、16、32 轮的回复通常是：刚观察到的事实、数字、失败、下一步。第 32 轮在报告 348/348 的同时写明观察中心切换仍未通过。这与后来 git 里“专项子集必须标明”的写法一致。

### 1.8 回答设计问题

主人问“现在是什么原理 / 能不能做 / 有多灵活”时，Codex 的合格回答有固定结构。第 1–6 轮都是这种问答，当时多数还没有新的实现命令。

1. 先用一句话给当前结论，并立刻分开已实现和未实现。
2. 按存储、映射、物理、渲染或主人点名的场景拆开讲。
3. 能实测的就报版本、对照和数字；不能实测的标明是几何推算或尚未验证。
4. 指出当前方案做不到的事，不把计划写成已经具备的能力。
5. 若主人否定了旧方案，明确说旧方案停用，并给出替代方向。

第 1 轮在介绍柔性网格时写明：当时触手仍由一个控制实体管理，真实世界方块尚未全部接入。第 2 轮直接说当前没有独立维度，也不能在体素里跑原版箱子。第 4 轮把“每格一个关节”的 372° 写成理论累计角，并声明厚度、自碰和受力尚未实测。第 5 轮报告跨关节召唤实验成功，同时写明 Sable 原生不提供通用跨关节逻辑，通用版本尚未实现。第 6 轮先承认掏空机舱可以工作，再承认机器横跨多个独立刚体时当前架构保证不了。

不合格的回答是：只讲最终愿景、把理论角度写成安全范围、把 0.3.0 试验台说成 3,000 格本体、或在主人已经否定后继续推销旧方案。

### 1.9 导出纠正了哪些只看 git 的推断

1. **提交说明并非从第一天就带 Issue 号。** git 后期如此；会话早期提交发生在建仓和 Issue 之前。
2. **“先写失败条件”在会话里表现为先做对照实验。** 第 8 轮用裸物理盒上的猪下落证明 Sable 代理托不住人；第 15 轮用无支撑跌落作同样对照。git 只能看到后来的测试名。
3. **架构不是一次写成现在这样。** 第 3 轮还接受过表皮与方块分离、机器区域保持刚性。第 9 轮主人否定默认刚性区后才改成全体积变形。只读当前决策会漏掉这次纠正。
4. **“只用原版方块”不是最终规则。** 第 26 轮说过，第 27 轮撤回。最终以第 28、29、31 轮为准。
5. **命令和轮次不是一一对应。** 时间线把大量后期命令挂到第 1 轮，因为滚动区间重叠。引用命令时以命令内容和日志为准。
6. **574 条完整命令不是会话的全部工具调用。** 另有 279 条只有标题。后期柔性 GameTest 的完整命令行在导出界面里常被截成 `-Pflex -PsableLab ru…`。
7. **导出没有覆盖 Codex 的最后几次提交。** 对话捕获到的最新提交是 `8ef2f76`。`ba06b9e` 仍以 git 为准。
8. **PR #5 快照只有状态字段。** 能确认它是 Draft、头分支和基线；没有评论正文。进度评论写法仍以 GitHub 上现存评论为准。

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

材料测试核对来源是否已空、交付是否只有一件、拒绝时物品是否仍在。跨维度或容器操作核对总量。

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

当前 CI 在推送和 PR 上执行的命令如下。本地提交前按同一顺序跑；缺一项就在交接里写未验证。本 PR 之后，推送和 PR 也会跑柔性 GameTest，并用基线核对通过数。手动 `workflow_dispatch` 仍可单独触发同一组测试。

```sh
git diff --check
python3 tools/check_flex_grid.py
python3 tools/check_flexible_room.py
python3 -B -m unittest discover -s tools -p 'test_*.py'
python3 -B tools/verify_flex.py --pair
python3 -B tools/check_storm_escape.py --negatives docs/flex-draft-escape-results.txt docs/flex-draft-escape-controls-results.txt
python3 -B tools/check_storm_pull.py --negatives docs/flex-patrol-pull-results.txt docs/flex-patrol-pull-controls-results.txt
python3 -B tools/check_storm_engage.py --negatives docs/flex-patrol-engage-results.txt docs/flex-patrol-engage-early-results.txt --sides docs/flex-patrol-sides-results.txt --escaped docs/flex-patrol-escape-results.txt --order docs/flex-patrol-order-before-results.txt docs/flex-patrol-order-results.txt
python3 -B tools/check_storm_lead.py --negatives docs/flex-patrol-lead-before-results.txt docs/flex-patrol-lead-results.txt
python3 -B tools/check_height_probe.py docs/flex-height-results.txt
python3 -B tools/check_flex_column.py docs/flex-column-results.txt
python3 -B tools/check_flex_column.py --stream docs/flex-column-stream-results.txt
python3 -B tools/check_flex_column_watch.py docs/flex-column-watch-results.txt
python3 -B tools/check_flex_column.py --stream docs/flex-column-stream-watch-results.txt
python3 -B tools/check_flex_shaft.py docs/flex-shafts-results.txt
python3 -B tools/check_flex_gate.py docs/flex-gate-client-results.txt
python3 -B tools/check_flex_stall.py docs/flex-stall-results.txt
python3 -B tools/check_flex_perf.py docs/flex-tail-arm-results.txt --players 1 --require-controls 5 --table
python3 -B tools/check_flex_perf.py docs/flex-tail-room-results.txt --players 2 --require-controls 3 --table
python3 -B tools/check_flex_perf.py docs/flex-perf-room-results.txt --require-controls 0 3 --table
python3 -B tools/check_flex_perf.py docs/flex-perf-arm-results.txt --require-controls 3 5 9 --wave --table
./gradlew build
./gradlew -Pflex verifySableRelease build
python3 -B tools/verify_flex.py --jar build/flex/libs/witherstorm-*.jar
python3 -B tools/check_storm_light.py
python3 -B tools/check_storm_aim.py
python3 -B tools/check_shot_uv.py docs/flex-shot-uv-makeup-results.txt --negatives --makeup
python3 -B tools/check_shot_uv.py docs/flex-shot-uv-stock-results.txt --negatives
python3 -B tools/check_shot_uv.py docs/flex-shot-pair-results.txt --paired --negatives
python3 -B tools/check_shot_uv.py docs/flex-shot-iris-results.txt --cover --makeup --negatives
./gradlew -PsableLab runGameTestServer
./gradlew -Pflex -PsableLab runGameTestServer
python3 -B tools/verify_flex.py --gametest <本次柔性 GameTest 日志>
python3 -B tools/check_takeover.py
python3 -B tools/check_gametest_baseline.py --gametest <本次柔性 GameTest 日志>
python3 -B tools/check_commit_messages.py
```

触及原稿时加 `python3 -B tools/bind_storm.py`。文档-only 改动至少做 `git diff --check`、打开相对链接，并确认文中数字与当前树一致；完整构建仍要能通过。

Codex 在已有缓存的开发机上经常加 `--offline` 和 `-x downloadAssets`，并把日志写到仓库外的 scratch 目录。那是当时环境的做法。当前 CI 不使用 `--offline`。第一次构建需要联网。

## 6.1 机械护栏与外部惯例

书面规则不够。Antigravity 时期已有 `AGENTS.md`，仍出现绕过伤口判定、测试计数漂移和残留脚本。本仓库把能自动检查的规则放进 CI：

- [AGENTS.md](https://agents.md/) 作为代理入口；GitHub 对 2500 份样本的总结要求写清 never-touch 边界：[How to write a great agents.md](https://blog.github.com/ai-and-ml/github-copilot/how-to-write-a-great-agents-md-lessons-from-over-2500-repositories/)。
- 稳定规则与一次任务的现场分开。交接笔记只提供线索，接手方必须再核对 git：[session handoff notes](https://handover.sh/guides/preserve-context-across-ai-coding-agents)。
- 能被静态检查抓住的规则，不要只写在说明里：[Keeping Knowledge Current](https://baohua.ai/books/ai_software_engineering_guide/en/04_architecture/4.3_repo_knowledge.html)。
- [CODEOWNERS](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/about-code-owners) 会请求所有者审查；要真正挡住合并，还需在 `main` 上设置分支保护：required checks 和禁止 force-push：[protected branches](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches)。本仓库不在本 PR 里改这些设置。

本仓库新增的机械检查：`tools/check_takeover.py`、`tools/check_gametest_baseline.py`、`tools/check_commit_messages.py`。GameTest 基线在 `docs/process/gametest-baseline.txt`。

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
