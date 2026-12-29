# 会话交接协议

稳定规则在 [AGENTS.md](../../AGENTS.md)。一次任务的现场写在 [handover-latest.md](handover-latest.md)。新会话不得把交接笔记当成比当前 git 更新的事实。

## 开工前必须确认

1. `git status --short --branch`、`git log -5 --oneline`、`git remote -v`。
2. 当前分支、HEAD 与交接笔记是否一致。不一致时先停，核对后再做。开发线是单分支 `main`；工作分支应是从 `main` 开出的短命功能分支，PR 指向 `main`。
3. 读 `AGENTS.md`、[接手清单](takeover-inventory.md)、[质量手册](codex-quality-playbook.md)、[待用户拍板的问题](open-questions.md)、`README.md` 可玩范围、`ROADMAP.md` 顶部。
4. 读最新交接笔记，复述本任务目标和下一步，再改文件。
5. 保留已有未提交工作。远程对不上时不要改投其他仓库。

## 结束前必须写下

更新 `docs/process/handover-latest.md`，至少包括：

- 分支和提交
- 本任务目标与实际改动
- 跑过的命令和结果，分开写离线检查、构建、GameTest、客户端、专用服
- 失败与反例
- 未验证项
- 回退方式
- 下一项及其依赖

没有新的验证就不要改写“已验证”结论。不要把导出原文、凭据或完整私人日志写进交接。
