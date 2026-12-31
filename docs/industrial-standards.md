# 软件工业化工程标准与发布契约

本文件定义 `resetsai/wither-storm-neoforge` 的**自动化架构与反熵增门禁、核心原语地图、协议与存档兼容契约、三层验收发布矩阵、GitHub 仓库保护规范，以及无状态 AI 会话接手与风险分级合并契约**，作为 [`docs/INDEX.md`](INDEX.md) Tier 1 活跃治理标准执行。

## 1. 架构适应度、反熵增门禁与原语地图（`check_arch_fitness.py` + `gen_repo_map.py`）

所有涉及 `src/flex` 或 `src/flexTests` 的 PR 均须通过 `python3 -B tools/check_arch_fitness.py` 与 `python3 -B tools/gen_repo_map.py --check`（均已接入 [`tools/ci_config.json`](../tools/ci_config.json) 自动运行，纯 Python 标准库离线执行，避免引入高内存 Gradle 格式化插件破坏 `-Xmx1G` / `configuration-cache` 构建链）：

- **零例外硬禁令**：
  1. `src/flex` 严禁调用 `setupNoFog(` 或使用 `DEBUG_LINES` / `LINE_STRIP`。
  2. 服务端安全子包 `src/flex/.../motion/` 与 `volume/` 严禁导入（含 `import static`）或全限定引用 `net.minecraft.client.*` / `com.mojang.blaze3d.*`。
  3. 服务端冷区热路径（`StormNativeMenu`、`StormNativeAction`、`StormWorkset`）严禁直接调用会触发同步强载的 `level` / `serverLevel` / `world` / 强转后的 `.getBlockState(` 或 `.getBlockEntity(`，一律走 `getChunkSource().getChunkNow(...)`。
  4. `src/flex` 严禁泛化废话命名后缀（`Manager` / `Helper` / `Util` / `Utils` / `Service` / `Impl`），迫使新增逻辑先检索 [`docs/REPO_MAP.md`](REPO_MAP.md) 并按领域名词建模。
  5. `src/flex` 严禁非 `static` 通配符导入（`import foo.*;`，保留合法的 `import static ...*;`）、单文件重复 `import`、CRLF（`\r\n`）换行与行首制表符（`\t`）缩进。
- **历史遗留棘轮（Ratchet）治理与自动收缩**：
  - 既有历史例外（`EscapeRoute.java` 的 `WeakHashMap<ServerPlayer>`、`FlexRenderer.java` 的 `RenderType.lines`、`FlowRenderer.java` 的硬编码天空满光 `LightTexture.pack(4, 15)`、5 个超 600 行历史大文件 `StormStage`/`StormFloor`/`StormNativeAction`/`StormSupport`/`StormExactRenderer`、`ViewProbe.java` 客户端导入、`LatticeCostTests` / `NativePatternTests` 反射）被冻结在只减不增的白名单中。
  - 禁止向白名单新增条目；每清理一处遗留代码（或将大文件拆分降至 `<= 600` 行），须在同一 PR 中从白名单删除对应文件。若白名单条目已不再触发违规或文件已删除，门禁会自动报错强制收缩白名单，防止回归静默重新进入。
- **防重复造轮子地图（[`docs/REPO_MAP.md`](REPO_MAP.md)）**：
  - 由 [`tools/gen_repo_map.py`](../tools/gen_repo_map.py) 自动维护 45 个核心可复用底层原语卡片与 `src/flex` 全量类清单；任意新增、重命名或删除 `src/flex` 源码文件后须执行 `python3 -B tools/gen_repo_map.py --write`，否则 CI `--check` 失败。
  - 改码时严格遵循相邻文件既有风格，**禁止无故全文件重排格式**，保持 diff 最小可审计。

## 2. 网络协议与持久化 Schema 兼容契约

### 2.1 网络数据包协议演进
- 任何修改 `src/flex/.../*Packet.java` 线格式（如 `FlowPacket` 新增位标志与字段、`StormWindowPacket` 等）的 PR，**必须在 PR 描述的“风险与未验证项”中显式声明是否为破坏性协议变更**。
- 长期目标：在网络通道注册层维护显式整数 `PROTOCOL_VERSION`，当服务端与客户端版本不一致时于握手阶段拒绝连接并输出清晰的中文版本提示，禁止同版本号静默解码错位。

### 2.2 存档与账本持久化（Golden Fixture 规范）
- 任何修改 `StormEdits`、`StormScars`、`StormReserve`、`StageSupplyFile`、`StormStorage` 等持久化 NBT / 二进制格式的 PR，必须成对提供：
  1. **旧版兼容正例**：读取历史基线样本后状态无损恢复；
  2. **篡改/缺损强负例**：字段缺失、越界或未知类型时安全停账/拒绝，不静默回填空气或复制物品。

## 3. 三层验收、发布标签与 Issue 治理矩阵

| 验收层级 | 触发时机 | 执行环境 | 必过门禁与产出 |
|---|---|---|---|
| **L1 · PR 级门禁**（分钟级） | 每次 `pull_request` / `push(main)` | GitHub Actions `ubuntu-latest` | `ci_run.py validate`、`check_repo_hygiene.py`、`check_arch_fitness.py`、`gen_repo_map.py --check`、`bind_storm.py`、全量 `tools/test_*.py`、常规与 `-Pflex` 构建、`LEAK_COUNT=0`、基础 + 柔性全量 GameTest |
| **L2 · 里程碑级走查**（按需） | 重大交互/视觉里程碑合入前 | GitHub Actions `Xvfb + Mesa llvmpipe` | 通过 `tools/ci_config.json` `cloud_client` 执行无头导演剧本与后置校验脚本，归档日志与实拍截图（**仅验功能与契约，不代表 GPU 帧率**） |
| **L3 · 硬件发版签收** | 正式里程碑 Tag / GitHub Release 前 | 本机 RTX 4070 Laptop 8GB（`-PnoMouseGrab=true`） | 原版 + Sodium + Iris/MakeUp 9.6b 固定机位帧率与阴影实测；按 Tag 打 GitHub Release，附带 JAR、SHA-256、Sable 依赖链接与 [`CHANGELOG.md`](../CHANGELOG.md) 摘要 |

- **标签与发版命名规范**：硬件实机签收基线采用语义里程碑标签（如 `m65a-rtx4070-verified`）；对外可下载发行版采用 SemVer 预发布/正式标签（如 `v0.4.0-alpha.1`），所有 Tag 必须指向经 L3 验收的 `main` 提交 SHA。
- **里程碑父 Issue 闭环规范**：子项合入后在父 Issue（如 `#7`）评论记录真实提交 SHA 与验收范围并勾选子条目，仅在全部子项均满足 L1–L3 验收条件后才关闭父 Issue 与勾选 [`ROADMAP.md`](../ROADMAP.md)。

## 4. `main` 分支保护推荐配置（需仓库管理员在 GitHub UI 一次性启用）

由于 GitHub Rulesets / Branch Protection 属于仓库管理设置（当前 `main` 默认未开启保护），需仓库所有者在 `Settings → Rules → Rulesets` 对 `main` 开启以下规则（已针对单人维护者 + AI 协作仓库避坑校准）：

1. **Require a pull request before merging**：禁止任何账号或脚本直接向 `main` 推送；**单人仓库将 `Required approvals` 设为 `0`**（GitHub 禁止仓库所有者批准自己提交的 PR，设 `1` 会锁死合并流程），由下方必过状态检查握住硬否决权。
2. **Require status checks to pass before merging**：强制勾选 `build` 与 `Dedicated GameTests`，并开启 *Require branches to be up to date before merging*。
3. **Block force pushes & Restrict deletions**：永久禁止对 `main` 强推或删除。
4. **Automatically delete head branches**（`Settings → General → Pull Requests`）：合并短命分支后自动清理远端旧分支，避免分支堆积。
5. *(多人协作扩展项)*：若未来引入其他人类贡献者，再将 `Required approvals` 调整为 `1` 并勾选 *Require review from Code Owners* 使 [`.github/CODEOWNERS`](../.github/CODEOWNERS) 强拦截生效。

## 5. 无状态 AI 会话接手与风险分级合并契约（Session-Agnostic ZHCR）

本仓库不依赖任何单一 AI 会话的历史记忆。任何新 AI 会话（无论何种模型或平台）接手仓库时，必须严格遵守以下**零口头传承（Zero-Tribal-Knowledge）**与**零人工审码（Zero-Human-Code-Review）**流程：

1. **冷启动自举（Zero-Tribal-Knowledge）**：任何新会话首轮仅凭仓库内 [`AGENTS.md`](../AGENTS.md) → [`docs/INDEX.md`](INDEX.md) → [`docs/REPO_MAP.md`](REPO_MAP.md) → 本文件、当前 Open PRs 与 Open Issues 即可恢复全部工程上下文与可复用原语清单；禁止假设历史聊天存在未落盘约定。
2. **机械风险分级（`tools/check_pr_risk.py`）**：合入任何 PR 前，必须运行 `python3 -B tools/check_pr_risk.py --base origin/main` 机械判定风险等级，禁止凭主观感觉分类：
   - **Tier A（低风险：文档、卫生/架构门禁、单元测试、CI 配置、非红区小修复）**：
     - 必过条件：**L1 云端 CI 全绿**（`build` + `Dedicated GameTests` + `LEAK_COUNT=0`） + **L2 隔离视角独立对抗审查零 P0/P1**。
     - 合并策略：满足上述全部条件后，**无需人类逐行审码**；按当轮用户授权（或仓库既定策略）执行 `Squash and merge` 并清理源分支。
   - **Tier B（高危红区：命中持久化/守恒账本、网络协议、区块强载/租约/多人同步、核心渲染/光影、受保护原稿、构建链、CI 工作流、ADR 或 `ROADMAP.md`）**：
     - 必过条件：**L1 云端 CI 全绿** + **L2 独立对抗审查零 P0/P1** + **1 轮跨模型异构红队审计**。
     - 审计包生成：由当前 AI 会话运行 `python3 -B tools/check_pr_risk.py --base origin/main --audit-packet` 自动输出单轮高密度审计包，交由仓库所有者用异构高档位模型跑 **1 轮** 并贴回原始结论；当前 AI 会话须逐条对照源码核实真伪、修复全部真缺陷并重跑 L1 CI 全绿后方可合入。
3. **自包含交接闭环**：每次合并或暂停交接时，必须在 PR 描述或对应里程碑 Issue 中写明：最终提交 SHA、GitHub Actions Run 链接、风险等级（`Tier A`/`Tier B`）、已闭环审查项与下一条可接手任务，确保下一会话零成本无缝接力。
