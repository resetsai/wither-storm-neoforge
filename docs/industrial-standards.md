# 软件工业化工程标准与发布契约

本文件定义 `resetsai/wither-storm-neoforge` 的**自动化架构门禁、协议与存档兼容契约、三层验收发布矩阵以及 GitHub 仓库保护规范**，作为 [`docs/INDEX.md`](INDEX.md) Tier 1 活跃治理标准执行。

## 1. 架构适应度机械门禁（`tools/check_arch_fitness.py`）

所有涉及 `src/flex` 或 `src/flexTests` 的 PR 均须通过 `python3 -B tools/check_arch_fitness.py`（已接入 [`tools/ci_config.json`](../tools/ci_config.json) 自动运行）：

- **零例外硬禁令**：
  1. `src/flex` 严禁调用 `setupNoFog(` 或使用 `DEBUG_LINES` / `LINE_STRIP`。
  2. 服务端安全子包 `src/flex/.../motion/` 与 `volume/` 严禁导入 `net.minecraft.client.*` 或 `com.mojang.blaze3d.*`。
  3. 服务端冷区热路径（`StormNativeMenu`、`StormNativeAction`、`StormWorkset`）严禁直接调用会触发同步强载的 `level.getBlockState(` / `level.getBlockEntity(`，一律走 `getChunkSource().getChunkNow(...)`。
- **历史遗留棘轮（Ratchet）治理**：
  - 既有历史例外（如 `EscapeRoute.java` 的 `WeakHashMap<ServerPlayer>`、`FlexRenderer.java` 的 `RenderType.lines`、`FlowRenderer.java` 的 `LightTexture.pack(4, 15)`、`ViewProbe.java` 客户端导入、`LatticeCostTests` / `NativePatternTests` 反射）被冻结在只减不增的白名单中。
  - 禁止向白名单新增条目；每清理一处遗留代码，须在同一 PR 中从白名单删除对应文件。

## 2. 网络协议与持久化 Schema 兼容契约

### 2.1 网络数据包协议演进
- 任何修改 `src/flex/.../*Packet.java` 线格式（如 `FlowPacket` 新增位标志与字段、`StormWindowPacket` 等）的 PR，**必须在 PR 描述的“风险与未验证项”中显式声明是否为破坏性协议变更**。
- 长期目标：在网络通道注册层维护显式整数 `PROTOCOL_VERSION`，当服务端与客户端版本不一致时于握手阶段拒绝连接并输出清晰的中文版本提示，禁止同版本号静默解码错位。

### 2.2 存档与账本持久化（Golden Fixture 规范）
- 任何修改 `StormEdits`、`StormScars`、`StormReserve`、`StageSupplyFile`、`StormStorage` 等持久化 NBT / 二进制格式的 PR，必须成对提供：
  1. **旧版兼容正例**：读取历史基线样本后状态无损恢复；
  2. **篡改/缺损强负例**：字段缺失、越界或未知类型时安全停账/拒绝，不静默回填空气或复制物品。

## 3. 三层验收与发布流水线矩阵

| 验收层级 | 触发时机 | 执行环境 | 必过门禁与产出 |
|---|---|---|---|
| **L1 · PR 级门禁**（分钟级） | 每次 `pull_request` / `push(main)` | GitHub Actions `ubuntu-latest` | `ci_run.py validate`、`check_repo_hygiene.py`、`check_arch_fitness.py`、`bind_storm.py`、全量 `tools/test_*.py`、常规与 `-Pflex` 构建、`LEAK_COUNT=0`、基础 + 柔性全量 GameTest |
| **L2 · 里程碑级走查**（按需） | 重大交互/视觉里程碑合入前 | GitHub Actions `Xvfb + Mesa llvmpipe` | 通过 `tools/ci_config.json` `cloud_client` 执行无头导演剧本与后置校验脚本，归档日志与实拍截图（**仅验功能与契约，不代表 GPU 帧率**） |
| **L3 · 硬件发版签收** | 正式里程碑 Tag / GitHub Release 前 | 本机 RTX 4070 Laptop 8GB（`-PnoMouseGrab=true`） | 原版 + Sodium + Iris/MakeUp 9.6b 固定机位帧率与阴影实测；按 Tag 打 GitHub Release，附带 JAR、SHA-256、Sable 依赖链接与 [`CHANGELOG.md`](../CHANGELOG.md) 摘要 |

## 4. `main` 分支保护推荐配置（需仓库管理员在 GitHub UI 一次性启用）

由于 GitHub Rulesets / Branch Protection 属于仓库管理设置，需仓库所有者在 `Settings → Rules → Rulesets`（或 `Branches → Branch protection rules`）对 `main` 开启以下规则：

1. **Require a pull request before merging**：禁止任何账号或脚本直接向 `main` 推送；勾选 *Dismiss stale pull request approvals when new commits are pushed*。
2. **Require status checks to pass before merging**：强制勾选 `build` 与 `Dedicated GameTests`（建议开启 *Require branches to be up to date before merging*）。
3. **Block force pushes & Restrict deletions**：永久禁止对 `main` 强推或删除。
4. **Automatically delete head branches**（`Settings → General → Pull Requests`）：合并短命分支后自动清理远端旧分支，避免分支堆积。
