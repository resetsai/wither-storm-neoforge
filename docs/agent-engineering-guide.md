# 本机与云端 Agent 工程风格与三原则高质量开发指南

本文档补充 [AGENTS.md](../AGENTS.md) 与 [CONTRIBUTING.md](../CONTRIBUTING.md)，沉淀本仓库在 Codex 与后续 Agent 协作中形成的**工程风格、代码规范、验证门禁与实战避坑清单**。无论在本机（Windows / PowerShell 5.1 / RTX 4070）还是云端（Linux / CI），接手前均应先读 [文档权威索引](INDEX.md)、本文档与 [ROADMAP.md](../ROADMAP.md)。

> 本文档不覆盖既有架构决策（`docs/decisions/`）。若与旧说明冲突，以最新决策记录和实际通过测试的代码为准。

---

## 1. 三项核心原则与硬性红线

所有设计、重构、测试与交付都必须同时满足以下三原则：

| 原则 | 执行标准 | 硬性红线 |
| --- | --- | --- |
| **接手延续性**（Takeover continuity） | 中文撰写文档、提交信息与面向用户的 `require(...)` 异常文案；保留失败轮次与被拒替代方案记录；分支谱系清晰、每个提交可独立回退；保留 Java API、路径、标识符与命令原文。 | 禁止删除或掩盖失败日志；禁止在未满足整条验收条件时提前勾选 [ROADMAP.md](../ROADMAP.md)；禁止篡改他人活跃分支或 worktree。 |
| **架构一致性**（Architectural consistency） | 物理、碰撞、调度走统一原格与统一接口；渲染、选取、碰撞与支撑共享来源格和姿态版本；冷区未知状态绝不强载或按空气放行；发行包严格隔离开发与测试代码。 | 禁止按实体/生物注册名写特例；禁止全局放宽距离/时间/碰撞阈值；禁止用跨维传送、复制库存或隐形踏板掩盖接缝；禁止发布 JAR 泄漏 `NoGrabMixin` / `WindowNoFocusMixin` / `showcase`（必须 `LEAK_COUNT=0`）。 |
| **后续开发性**（Future maintainability） | 修根因而非堆补丁；用**安全黑名单 + 能力检查**代替窄白名单；单一权威规则复用（避免双端各写一份判定）；测试遵循正例 + 强负例成对设计。 | 禁止模组 ID 硬编码；禁止在测试中使用反射绕过可见性（统一用包内私有测试）；突破已有测试契约（例如 `StormPatchTests` `paired=deny`）前**必须先与用户充分讨论确认**。 |

---

## 2. 代码与架构风格规范

### 2.1 实体与会话身份
- **禁止用 `WeakHashMap<ServerPlayer, ...>` 缓存玩家状态**（重生或重连可能复用网络 ID 引发撞号）。一律使用 `StormSupport.actorMap()`。
- **跨维菜单代理**：通过 `StormNativeMenu.bind(player, containerId, body, pos, be, validPredicate)` 绑定作用域受限会话，由 `mixin/NativeMenuBlock.java` 与 `mixin/NativeMenuEntity.java` 在精确匹配的 `(player, containerId, body, pos, entity)` 下重跑 `validPredicate`。绝不全局放大原版 reach。
- **非加载区块校验**：`StormNativeMenu`、`StormNativeAction`、`StormWorkset` 等服务端热路径必须使用 `getChunkSource().getChunkNow(cx, cz)`，绝不调用会触发同步强载的 `level.getBlockState(pos)` 或 `level.getBlockEntity(pos)`。

### 2.2 服务端与客户端边界
- 纯数学、路由与判定逻辑必须放在**服务端安全类**中（例如 `StormChart.affineBasis(Vector3d[])`、`StormNativePress.resolveHand(...)`、`StormNativeAction.breakable(Level, ...)`），禁止服务端测试或逻辑调用 `StormFixtureView` 等含 `Minecraft` / `MultiBufferSource` 引用的客户端类静态方法。
- 客户端输入层只负责拾取与发包，不得重复维护第二套服务端规则（例如 `StormNativeInput` 直接复用 `StormNativePress.resolveHand(...)` 与 `StormNativeAction.breakable(...)`）。
- 动态方块实体渲染统一走 `StormFixtureView.drawAnimated(...)` 局部 8 角点仿射 BER 代理：无服务端 NBT，退化或翻转基（`determinant() <= 1e-6f`）直接返回 `null` 跳过。

### 2.3 原子事务与邻格失效
- **多格放置**：`StormNativeAction.place()` 使用 `body.captureBlockSnapshots` 捕获 `setBlock` + `setPlacedBy` 产生的 `1..8` 格快照，逐格核对驻留、支持、存活、权限、碰撞、空 BE、`StormChart.positive` 及事件；任一格拒绝即按快照逆序安全回滚至 `AIR`（跳过已被回调改动或写入内容的格）。
- **破坏与交互失效**：破坏（`destroy()`）检查 6 个正交邻格状态变化并逐个调用 `StormSupport.invalidate(...)`；非容器交互（`useWithoutItem`）检查 `at` 与上下格变化并同步失效，防止双格门/双高植物残留脏切片。
- **校验顺序**：先通过 `authorized(point)` 核实 `chunk` 仍驻留且身份一致，再读取 `chunk.getBlockState(at)` 或 `chunk.getBlockEntities().get(at)`。

### 2.4 性能与去重习惯
- 单次热点检查内禁止重复扫描或二次分配（参考 `StormFloor.cornerMasks(sample)` 同时服务 `joinedWindow` 与 `material` 的 `overhang` 归属检查）。
- 相同 8 角点权重采集抽出辅助方法（参考 `StormFixtureView.cellSkins(...)`）。
- 相同菜单校验/日志样板收口到统一入口（参考 `StormNativeAction.stillValidStorage(...)` 与 `storageMenu(...)`）。
- 注释用简洁英文说明**约束与不变量（why）**，避免复述代码本身；面向用户的 `require(...)`、文档与提交信息使用准确中文。

### 2.5 测试编写规范
- 测试类放在 `src/flexTests/java/io/github/resetsai/witherstorm/flex/`，利用同包 `package-private` 可见性直接断言，**零反射**。
- 每个新能力必须同时包含：
  1. **正例**：真实 1∶1 原稿窗口、`LIVE` 跨切片配对、变形帧 `StormChart.positive(...)`；
  2. **强负例**：越界、翻转、未加载冷区、黑名单/篡改组件、他玩家或同网络 ID 重生玩家、替换目标方块、回调翻转拒绝、含水态与边界 `overhang`。
- 测试结束必须在 `finally` 中恢复测试场地、清空容器内容物并清理 `StormNativeMenu.clear(player)`。

---

## 3. 标准验证流水线

### 3.1 五项必检门禁（每次代码提交前）
1. **全量柔性 GameTest**（先清空 `run/gametest-flex`，必须带 `-PsableLab`）：
   - Windows PowerShell 5.1：
     ```powershell
     if (Test-Path run\gametest-flex) { Remove-Item -Recurse -Force run\gametest-flex }
     cmd.exe /c "<gradle.bat> -I <sable-init.gradle> -Pflex -PsableLab runGameTestServer --no-daemon --no-configuration-cache > <gt.log> 2>&1"
     ```
   - Linux / CI：
     ```sh
     rm -rf run/gametest-flex
     ./gradlew -Pflex -PsableLab runGameTestServer --no-daemon --no-configuration-cache > gt.log 2>&1
     ```
   - 必须看到 `All <N> required tests passed :)`（以第 4 节及 CI 实时基线为准，当前 `main` 基线 `374/374`）。
2. **发布包构建**：
   ```sh
   ./gradlew -Pflex verifySableRelease build --no-daemon --no-configuration-cache
   ```
   产物：`build/flex/libs/witherstorm-0.4.0-alpha.1.jar`。
3. **发布包与日志交叉校验**：
   ```sh
   python3 -B tools/verify_flex.py --jar build/flex/libs/witherstorm-0.4.0-alpha.1.jar --gametest <gt.log>
   ```
   核对生存重开审计、GameTest 通过数及生产类数量（当前 `257` 顶层生产类）。
4. **原稿绑定核验**：
   ```sh
   python3 -B tools/bind_storm.py
   ```
   必须输出 `SVOL_BIND_OK db8a4fdcaac5a79eaa72ffd497c8e7c229ea21724130cc35911f8cce43146555 13 3`。
5. **发布包泄漏检查与空白检查**：
   - `jar tf build/flex/libs/witherstorm-0.4.0-alpha.1.jar` 中匹配 `NoGrabMixin|WindowNoFocusMixin|showcase` 的条目数必须为 **`0`**（`LEAK_COUNT=0`）。
   - `git diff --check` 退出码必须为 **`0`**。

### 3.2 1∶1 RTX 4070 客户端实机验收（本机）
- 启动 `runClient` **必须**传入 `-PnoMouseGrab=true`，严禁抢占用户鼠标或窗口焦点。
- 生成 `run/flex-showcase/director.txt` 时，**禁止使用 PowerShell `Set-Content -Encoding UTF8`**（会写入 BOM 导致首行 `\uFEFForigin` 失效）。请用：
  ```powershell
  [System.IO.File]::WriteAllText("$dir\director.txt", $script, (New-Object System.Text.UTF8Encoding($false)))
  ```
- 箱子保存 + 冷重开必须经 `python3 tools/check_storm_chest.py <save.log> <reopen.log>` 输出 `single → 17 → unload → cold reopen → 0, player 17, cursor 0`。
- 新增渲染代理或模型改动必须用 `shot <Name>` 产出真实截图并人工/视觉复核（不得仅凭日志断言画面正常）。
- 临时 `run/flex-showcase/director.txt` 跑完即删，禁止提交任何 `run/` 目录产物或完整私人日志。

### 3.3 Git 纪律与环境隔离
- 并行会话各自使用独立 `git worktree`，**严禁触碰其他活跃会话的工作目录**。
- 提交前检查 `git status -s` 只包含本次预期文件；**严禁强制推送或直接推送 `main`**，PR 合并前须运行 `python3 -B tools/check_pr_risk.py --base origin/main`，严格按 [`docs/industrial-standards.md#5-无状态-ai-会话接手与风险分级合并契约session-agnostic-zhcr`](industrial-standards.md#5-无状态-ai-会话接手与风险分级合并契约session-agnostic-zhcr) 的 ZHCR Tier A/B 契约执行（Tier A 满足 L1 CI 全绿 + L2 独立对抗审查零 P0/P1 后可按授权自动 `Squash and merge`；Tier B 须完成跨模型红队终审与人工确认）。
- 本机无全局 Git 身份时，沿用前序提交作者信息提交（`git -c user.name=... -c user.email=... commit`）。
- 禁止修改 `models/`（除非专门进行建筑交付更新并重跑完整接面审计）。

### 3.4 云端声明式构建与无 `workflow` 权限 MCP 协作机制
- [`.github/workflows/build.yml`](../.github/workflows/build.yml) 作为薄壳入口，所有可调测试策略下沉至普通文件 [`tools/ci_config.json`](../tools/ci_config.json) 与执行器 [`tools/ci_run.py`](../tools/ci_run.py)（含单元测试 [`tools/test_ci_run.py`](../tools/test_ci_run.py)）。
- 后续仅具备普通 `repo` 写权限、无 `workflow` 权限的纯 GitHub MCP 会话，可在各自功能分支上直接修改 `tools/ci_config.json` 与 `tools/recipes/*.txt`（无需修改 `.github/workflows/`）：
  - `extra_python_checks`：追加位于 `tools/` 下的 `.py` 校验命令（零 shell 拼接，禁止目录穿越与绝对路径）。
  - `gametests`：控制是否运行基础（`-PsableLab`）与柔性（`-Pflex -PsableLab`）GameTest 及 PR 评论摘要匹配正则。
  - `cloud_client`：填写 `tools/recipes/*.txt` 剧本路径与可选 `detail`（通过 `build.gradle` 原生 `-Pdetail=<tier>` 透传 `OVERVIEW`/`STANDARD`/`FINE`/`EXACT`）及 `post_check` 后置校验脚本，在 GitHub Actions 上通过 `Xvfb` + Mesa `llvmpipe` 软件光栅自动执行无头客户端走查并上传日志/截图 Artifact。
- 云端在 `main` 推送与所有 `pull_request` 上自动触发构建与 GameTest；工作流遵循最小权限（顶层 `contents: read`、`persist-credentials: false`、零 shell 表达式插值），并在同仓库 PR 上通过隐藏标记 `<!-- witherstorm-ci-summary:<kind> -->` 原地更新（sticky comment）`build`/`gametest`/`client` 摘要，避免重复刷屏；纯 MCP 会话可直接用 `pull_request_read(method="get_check_runs")` 与 `pull_request_read(method="get_comments")` 验收。
- **失败诊断与评论保护**：失败时 `tools/ci_run.py` 自动全量扫描日志中段 Java 异常堆栈（`Exception`/`Error:`/`Caused by:`/`at io.github.resetsai.`、`LogTestReporter`）与 `compileJava` 报错块输出至 `--- FAILURE DIAGNOSTICS ---`，并强制 60,000 字符上限截断（避免触及 GitHub PR 评论 65,536 字符 HTTP 422 限制）。
- **仓库结构变更记录**：自 `a9d0c64` + `e592946` 起新增 `tools/ci_config.json`、`tools/ci_run.py`、`tools/test_ci_run.py`，`.github/workflows/build.yml` 收敛为薄壳入口（不再承载具体 Python 参数列表）。
- **诚实边界**：云端 `Xvfb` + Mesa `llvmpipe` 结果仅作功能、交互与日志契约验收，必须单列设备边界，绝不冒充 RTX 4070 硬件渲染帧率或光影实机验收。

### 3.5 仓库规范卫生与常驻视觉基线（SSOT 机械门禁）
- **文档权威与机械巡检**：[`docs/INDEX.md`](INDEX.md) 为全库唯一文档权威索引。每次提交前及云端 `ci_run.py offline` 自动运行 `python3 -B tools/check_repo_hygiene.py` 与 `python3 -B tools/check_arch_fitness.py`，机械拦截必需治理文件缺失、失效相对链接、死分支名（如 `feat/flexible-volume`）、幽灵工作流路径引用、ADR 编号断层或未登记，以及工程指南内相互矛盾的基线数字；仓库内定稿文档为最高优先级，不得对外部网盘草稿形成强制规范依赖。
- **M6.5a 全身原格渲染常驻基线**：所有后续视觉、渲染与展示开发均以 **M6.5a 全身原格渲染・逐格表面（`-Dwitherstorm.detail=EXACT`）** 为权威几何与视觉标准（`OVERVIEW` / `STANDARD` / `FINE` 仅作过渡降级），离线不变量由 `python3 -B tools/check_storm_exact.py` 与 `python3 -B tools/check_storm_stream.py` 校验。

---

## 4. 当前基线速览（`main` 合入 `hygiene` + `M6.5a` + `M6.5b part2`）

- **版本基线**：Minecraft `1.21.1` / NeoForge `21.1.269` / Sable `2.0.7` / JDK `21`。
- **GameTest / 离线 / 发布门禁**：基础 `12/12` + 柔性 `374/374` GameTest 全量通过；`tools/test_*.py` 全量通过（以 CI 摘要为准，含卫生与架构适应度单测）；`verifySableRelease` 通过；`LEAK_COUNT=0`。
- **云端 CI 基线**（`a9d0c64`、`e592946`）：`main` 推送与全部 PR 自动触发薄壳工作流 + 声明式配置 + 原地 Sticky PR 摘要回传。
- **已完成并验证的核心能力（B1–B9 + 审计修复 + M6.5b 第 2 条闭环）**：
  - `f0417f1`（阶段 A）：`StormSupport.actorMap()` 防重生撞号，双人共开与跨已对齐切片维持容器菜单。
  - `0fcee24`（阶段 B）：放开 `LIVE` 附着物切片交接，扩展漏斗/红石/梯子支持。
  - `003dbe1`（B1）：安全黑名单 + 变形局部系 `LocalPlacement` + 单格容器/熔炉/发射器/比较器能力化。
  - `3811c17`（B2）：`StormRig.joinedMask` 打通全身连续接缝，仅隔离两条铰链侧颌缝（`10↔11`、`14↔15`）。
  - `f3167bb`（B3）：左键破坏（遵守决策 009，`body_v1` 掉落物迁回主世界）+ 运动第 2 臂猪/村民/物品通用接触测试。
  - `cf323c1`（B4）：`StormNativeMenu` 跨维通用方块实体与工作台菜单会话代理（移除 BE 白名单）。
  - `84c6e4b`（B5）：`1..8` 格快照原子放置与逆序回滚事务，放开 `DoorBlock` 与 `DoublePlantBlock`。
  - `756bd48`（B6）：放开非黑名单 `EntityBlock`（含 `ENTITYBLOCK_ANIMATED` 与默认 `INVISIBLE`）并接入 `StormFixtureView.drawAnimated` 仿射 BER 代理 + `overhang` 超格碰撞。
  - `de119bd`（B7）：`StormWorkset.CAP` 从 `4` 扩至 `16`，补齐冷区未加载不强载与 `TTL=40` 零残留测试。
  - `c95f9a1`（审计重构）：封堵 `StormNativeMenu` 冷区强载、补齐邻格失效、复用 `breakable` / `cornerMasks` / `cellSkins` / `storageMenu`。
  - `5f2512c`（B8）：原版潜行放置与持物右键交互分流，不劫持本体格非方块物品。
  - `5bee7b5`（实机验收）：RTX 4070 `-PnoMouseGrab=true` 通过单箱冷重开 `check_storm_chest.py`、工作台持镐跨维菜单（租约到期自动关闭）、潜影盒 BER 截图、橡木栅栏 `overhang` 截图及双格门持镐开关。
  - `ddc0982` + `baac4d1`（B9）：配对双箱完整支持（54 格共享菜单、`DOUBLE_CHEST_LEFT/RIGHT` 局部变形渲染、`canPlace()` 合并前校验与伴生升级），并通过 RTX 4070 双箱合并与双客户端 TCP 回环联机验收。
  - `0abd427` + `2e21922`（云机独立离线专用服验收）：经仓库主人批准在云机软件光栅（Mesa `llvmpipe`）下完成 `-Pflex runServer` 离线局域网双客户端联机、弯折共开取物与冷重开持久性闭环（**M6.5b 第 2 条已完成**；父项 `M6.5b` 因第 1/3/4 条仍待实机测量保持 `[ ]`）。
  - 合并前审计修复：根治 `StormNativeAction.place()` 双重事务回滚漏洞（内层 `finally` 立即填充 `byPos`，绝不对原有非 `AIR` 伴生单箱写 `AIR`）并补齐第 372 项强负例 GameTest；`open()` 对齐 `destroy()` 的 6 邻格快照失效；收口非加载区块读取并清理 `StormStorage` 死代码。
  - M6.5b 第 1 条代码闭环：补齐 1∶1 本体梯子攀爬（`StormFloor.ladder` + `FlexBodies.ladder`）、跨臂根连续接缝观察票据顺延（`StormLandingLease.Watch` 携带属主组并经 `StormRig.joinedMask` 核验，保持原列集合、`24/6` 格距离、`1200` 刻时限与侧颌铰链硬拒绝），并新增 `armRootLadderHoleRefillAndJumpOff` 与 `armRootLeaseHandoffAndHingeReject` 两项零反射 GameTest（`374/374`）。
- **相对 `ba06b9e` 基线的两处已批准契约边界（勿误判为回归）**：
  1. `StormPatchTests` 已由 `paired=deny` 正式演进为 `unpaired=deny`（允许严格配对双箱，仍拒绝孤立半箱与错配）。
  2. `StormJoinTests` 已按 `StormRig.joinedMask` 正式放开臂根/颈部/躯干连续接缝（如 `group 2 ↔ 0`），仅保留两条铰链侧颌缝（`10↔11`、`14↔15`）隔离。
- **当前明确后续项**：
  1. M6.5b 第 1 条的 1∶1 无悬停连续走查云端重跑及跨列/多人共享/高延迟实机测量，以及第 3、4 条的原格居民 AI 与多人远隔/高速跨区实机测量（第 2 条已完成，第 1 条已完成生产梯子/跨臂根顺延与 374/374 GameTest；父项 `M6.5b` 保持 `[ ]`）。
  2. 动态方块实体客户端轻量化渲染 NBT / 开盖状态同步。

---

## 5. 实战避坑速查表（均来自真实踩坑）

| # | 现象 / 坑点 | 根因 | 正确做法 |
| ---: | --- | --- | --- |
| 1 | `No test functions were given!` | 漏传 `-PsableLab` | GameTest 必须同时传 `-Pflex -PsableLab` |
| 2 | `ShowcaseDirector` 报未知指令或把玩家传进虚空 | PowerShell `Set-Content -Encoding UTF8` 带 BOM，首行变成 `\uFEFForigin` | 用 `New-Object System.Text.UTF8Encoding($false)` 写无 BOM 文件 |
| 3 | `decorated_pot` / `sign` / `banner` 被判为不支持 | `BaseEntityBlock.getRenderShape()` 在 MC 1.21.1 默认返回 `RenderShape.INVISIBLE` | 用 `state.getRenderShape() == RenderShape.MODEL \|\| state.getBlock() instanceof EntityBlock`，仍拒绝非 `EntityBlock` 的 `INVISIBLE`（如结构空位） |
| 4 | `minecraft:conduit` 物品准入被拒 | `ConduitBlock` 构造默认注册 `WATERLOGGED = true` | `allowedBlock(Block)` 校验前将 `WATERLOGGED` 置 `false`；`supported(BlockState)` 仍严格拒绝真实含水状态 |
| 5 | 负例 `catch (IllegalArgumentException e)` 未捕获拒绝 | `GrowthRules.require(...)` 抛出 `IllegalStateException` | 负例捕获 `IllegalArgumentException \| IllegalStateException` |
| 6 | `ContainerLevelAccess.evaluate` 抛 NPE | 原版内部用 `Optional.of(callbackResult)`，返回 `null` 即炸 | 在回调内写 `Boolean[] hit = {null}` 并固定返回 `Boolean.TRUE` |
| 7 | `InvalidInterfaceMixinException` | Mixin 不能直接 `@Mixin(Container.class)` 接口 | 定位真实调用方普通类（如 `Player.canInteractWithBlock`），用 `javap` 核实字节码 |
| 8 | `Attempted to load class MultiBufferSource for invalid dist DEDICATED_SERVER` | 服务端 GameTest 调用了客户端渲染类静态方法 | 将纯数学逻辑下沉至服务端安全类（如 `StormChart.affineBasis`） |
| 9 | `ShowcaseDirector` 打开菜单后“卡住”直到租约过期 | `ShowcaseDirector` 在 `mc.screen != null` 时暂停推进脚本 | 菜单验证脚本单独安排或确保超时前无阻塞屏幕；并确认租约到期能自动关菜单 |
| 10 | 跨维 `stillValid` 暗中卡服/强载区块 | 直接调用 `level.getBlockState` / `level.getBlockEntity` | 一律改为 `getChunkSource().getChunkNow(...)` 非加载查询 |
