# 最近一次交接

- 分支：`cursor/main-single-branch-0caa`
- 基线：`main` 的 `649bffb`
- 路线图：无玩法编号。本次只改开发线约定。

## 本任务

从现在起只在单分支 `main` 上集成。每项工作用短命功能分支，经 PR 合入 `main`，合并后删除功能分支。把仓库里仍把 `feat/flexible-volume` 当作当前开发线的规范改到 `main`。历史记录里描述过去事实的文字保留原意。

## 已完成

- 更新工作流：指向 `main` 的 PR 触发构建与柔性 GameTest
- 更新 `AGENTS.md`、`.cursor/rules`、`docs/process/*` 现行规范、PR 模板、README、ROADMAP、CONTRIBUTING
- 未改 `StormTunnelTests.openTunnel`
- 本地柔性 GameTest：`All 358 required tests passed`

## 未验证

- 真实客户端、专用服、双人
- GitHub 分支保护设置未改，只把建议改到 `main`

## 回退

还原本分支相对 `649bffb` 的提交即可。

## 下一项

M6.3 仍缺持续吸引后的优先修补、多处战损和原体维证据。`openTunnel` 的偶发失败另开任务处理。
