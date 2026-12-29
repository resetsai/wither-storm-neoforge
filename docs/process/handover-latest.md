# 最近一次交接

- 分支：`cursor/m63-next-tasks-f64d`
- 提交：`b321e5d`
- 基线：`main` 的 `e1b006d`
- 路线图：从现在到可发布的剩余工作。本次只写计划和待拍板问题，不改玩法代码。

## 本任务

对照 `ROADMAP.md` 写出剩余路线。近期 M6.3、M6.3a、M6.3b 拆成可执行任务。远期写到里程碑。需要用户拍板的问题写在 `docs/process/open-questions.md`。未整条验收的条目保持空框。不碰 `StormTunnelTests`。

## 已完成

- `docs/process/next-tasks/00-index.md` 写完整路线
- 任务 01–21
- `docs/process/open-questions.md`
- `AGENTS.md`、质量手册等改为：需要拍板的问题写入该清单并在报告中提出，不擅自定
- 文档-only：核对相对链接、引用的类/测试/命令，以及 GameTest 基线 358
- 默认构建 `./gradlew build` 已通过
- 柔性构建 `./gradlew -Pflex verifySableRelease build` 与 `python3 -B tools/verify_flex.py --jar build/flex/libs/witherstorm-*.jar` 已通过
- 未改 Java，未跑全量 GameTest

## 未验证

- 全量柔性 GameTest、柔性构建
- 真实客户端、专用服、集成服、双人
- 任务 01–21 尚未开工
- 用户尚未拍板 open-questions 中的问题

## 回退

还原本分支相对 `e1b006d` 的文档提交即可。

## 下一项

先请用户拍板 `docs/process/open-questions.md` 里会挡住近期任务的问题。未挡住的第一波可并行：01、02、03、04。06 必须等第 2 条。`openTunnel` 的偶发失败另开任务处理。
