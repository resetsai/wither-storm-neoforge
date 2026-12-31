## 改动与范围

<!-- 关联 Issue 或 ROADMAP.md 编号（如 M6.5b.3）。说明玩家或工程侧可观察到的变化，区分 0.3.0 双段试验台、-Pflex 柔性主线、文档/CI 治理与独立实验。 -->

## 验证记录

<!-- 写明实际版本、提交 SHA、运行环境、复现命令、GitHub Actions Run 链接。严格区分云端软件光栅（Xvfb + Mesa llvmpipe）、GameTest、离线门禁与 RTX 4070 实机结果。 -->

| 测试场景 | 预期结果 | 实际结果与证据 |
| --- | --- | --- |
| | | |

### 标准化门禁与风险分级核对

- [ ] `git diff --check` 无输出，`python3 -B tools/ci_run.py validate` 通过
- [ ] `python3 -B tools/check_repo_hygiene.py`、`python3 -B tools/check_arch_fitness.py` 与 `python3 -B tools/gen_repo_map.py --check` 通过（零断链、零死分支/幽灵工作流引用、ADR 索引完整、原语地图同步、零新增架构与反熵增违规）
- [ ] 已检索 `docs/REPO_MAP.md` 复用既有原语（无重复造轮子、无泛化 `Manager/Helper/Util(s)/Service/Impl` 命名、无无故全文件重排）
- [ ] 已运行 `python3 -B tools/check_pr_risk.py --base origin/main` 判定风险等级（`Tier A` / `Tier B`）：
  - `Tier A`：已完成 L1 云端 CI 全绿 + L2 独立对抗审查零 P0/P1
  - `Tier B`（命中红区）：已生成 `--audit-packet` 完成 1 轮跨模型异构红队终审并清零全部真缺陷
- [ ] 涉及代码改动：`tools/bind_storm.py`、`tools/test_*.py`、构建与 GameTest 全绿，且发布 JAR 满足 `LEAK_COUNT=0`
- [ ] 涉及视觉/渲染改动：对齐 M6.5a 全身原格（`-Dwitherstorm.detail=EXACT`），并明确区分 `llvmpipe` 与 RTX 4070 硬件验收边界
- [ ] 涉及设计或可玩范围变更：已同步更新 `docs/INDEX.md` / 新增编号 ADR / `README.md`（仅在整项验收通过时勾选 `ROADMAP.md`）

## 风险与未验证项

<!-- 列出未测场景、已知问题、协议/存档兼容与回退办法，并注明下一条可接手的任务（确保下一任意 AI 会话零上下文可直接接手）。 -->
