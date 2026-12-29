# Codex 时期开发流程（可复用）

本文从 `resetsai/wither-storm-neoforge` 的 git 历史、`AGENTS.md`、`CONTRIBUTING.md`、路线图、决策记录、Issue 与草稿 PR #5 的评论还原。范围是作者为 `Codex <codex@users.noreply.github.com>` 的提交，以及同一时期穿插的 `TH MX` 提交。后者的提交说明、证据写法和 Codex 提交一致，但 git 身份是仓库主人的个人邮箱，工具归属见审计报告。

后续 Grok Build 代理按下列步骤工作。每一步都要留下可复查的证据。

## 1. 核对现场

1. 运行 `git status --short --branch`、`git log -5 --oneline`、`git remote -v`。
2. 确认当前开发线。本仓库的可玩主线在 `feat/flexible-volume`，`main` 停在早期 `e9033f6`。不要把 `main` 的 README 当成当前进度。
3. 保留已有未提交改动。远程对不上时先停，不要改投其他仓库。

## 2. 限定这一次只做一件事

1. 读 `README.md` 的当前可玩范围，读 `ROADMAP.md` 顶部的下一项。
2. 有 Issue 时按 Issue 的验收范围工作。没有另行指定时，选依赖已满足、尚未完成的第一项。
3. 读 `docs/architecture.md`、相关 `docs/decisions/` 和对应实验记录。旧说明和当前决策冲突时，按当前决策。
4. 在动手前写下：路线图编号、失败条件、必须继续被拒绝的反例、这次不做什么。

Codex 后期提交几乎都是单一主题，说明里带 Issue 号，例如 `第二臂松键前按九格界拆分两次真实输入，验证上升与过期拒绝 (#7)`。一次提交的中位规模约为 5 个文件、268 行新增。

## 3. 先写失败条件，再改代码

1. 先补能复现问题的 GameTest、离线脚本或对照日志。
2. 再改实现。保留修复前会失败、修复后仍须拒绝的反例。
3. 身体只使用真实方块。不新增控制实体、展示实体库存或第二份可操作库存。
4. 渲染、选取、碰撞和支撑使用同一来源格和姿态版本。服务端复查遮挡、距离、权限、过期目标和重复提交。
5. 材料必须守恒。来源和目标不能同时持有同一份材料。拒绝、撤销和重载不得复制或吞掉库存。

## 4. 按改动类型跑检查

使用 JDK 21 和仓库内的 Gradle Wrapper。柔性主线的最低集合：

```sh
python3 tools/check_flex_grid.py
python3 tools/check_flexible_room.py
python3 -B -m unittest discover -s tools -p 'test_*.py'
./gradlew build
./gradlew -Pflex verifySableRelease build
python3 -B tools/verify_flex.py --jar build/flex/libs/witherstorm-*.jar
./gradlew -PsableLab runGameTestServer
./gradlew -Pflex -PsableLab runGameTestServer
git diff --check
```

再按 `CONTRIBUTING.md` 和 `.github/workflows/build.yml` 补本次改动对应的离线校验。涉及原稿时加 `python3 -B tools/bind_storm.py`。

记录时分开写：

- 离线几何或日志校验
- 默认构建与柔性构建
- GameTest 的通过数、失败名和日志标记
- 真实客户端、专用服、双人连接

这些结果不能拼成一次端到端验收。没跑的项目写成未验证。

## 5. 客户端和实机证据

1. 只用专用测试存档。Showcase 脚本会执行命令。
2. 截图、录像和日志写明版本、命令、机位、刻数和失败条件。
3. 截图必须能对上文字。修复前、飞行中、修复后要能看出差别；对不上就重拍，并改文档。
4. 软件渲染的帧率不能写成目标显卡的性能结论。
5. 日志入库前去掉个人路径、地址和令牌。完整私人日志不提交。

## 6. 提交

1. 一个提交只包含一个可独立回退的工作单元。
2. 说明用中文，写清做了什么、验证了什么，并带上 Issue 号。Codex 提交的正文为空，证据放在同提交的文档、日志和 Issue/PR 评论里。
3. 作者身份保持可追溯。不要把未验证的实验写成玩家功能。
4. 不提交测试世界、凭据、缓存、第三方 JAR。

## 7. 更新文档，但不提前勾选

1. 行为、命令或验收范围变了，就更新对应 `docs/`、必要时更新 `README.md`。
2. 重大设计变化追加带编号的决策，写原因、替代方案、验证和后果。
3. 只有整条验收满足时才勾选 `ROADMAP.md`。部分完成就保持空框，并写已做和未做。
4. 数字必须和当前提交一致。测试数、协议版本、未完成项过期后要改。

## 8. 推送并记录

1. 在已授权的开发分支上普通推送。被拒绝时先核对远端，不强制覆盖。
2. 开发分支权限不包含合并 `main`。
3. 在关联 Issue 或草稿 PR #5 写：提交号、改了什么、跑了哪些命令、结果、未验证项、回退方式、下一项。
4. 推送构建通过只说明构建和离线校验通过。GameTest 要单独跑，并写明是本地还是手动触发的工作流。
5. 后续提交改变了结论时，回到同一条 Issue 或 PR 更正，不留过期声明。

## 9. 交接时写清边界

交接说明至少包括：

- 当前分支和提交
- 已验证范围
- 未验证范围
- 已知失败或反例
- 下一项任务及其依赖

Codex 时期的 PR 评论反复区分了本地 GameTest、GitHub 构建、客户端实测和仍未验收的范围。后续代理沿用这种写法。
