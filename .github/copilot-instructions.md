# 仓库约定

开始前阅读根目录的 [AGENTS.md](../AGENTS.md)、[README](../README.md)、[路线图](../ROADMAP.md)和[质量手册](../docs/process/codex-quality-playbook.md)。以[当前架构](../docs/architecture.md)及[决策 002](../docs/decisions/0002-unified-volume.md)为准。用中文记录进度、测试和局限。开发线是单分支 `main`。每项工作用短命功能分支，经 PR 合入 `main`，合并后删除功能分支。

以 `-Pflex` 的 3,000 格原稿为主。保留连续方块地址与唯一库存。玩家建筑、机器、空气和内外壁一起弯曲。不要因玩家施工自动锁直或在机器中间插入新层。Sable 负责工程臂运动代理。整模使用自研姿态和按需接触，不创建身体控制实体。主动索敌遵守[名单和管理权限](../docs/storm-targeting.md)，命中和实际破坏另验。

按[决策 011](../docs/decisions/0011-storm-protection.md)，任何攻击都不得锁定或伤害风暴自身和当前配对玩家。连带爆破、牵引、载具和换绑要分别复核。宠物也不能被主动锁定。不得阻止其他来源的正常伤害或采掘。

PR 关联路线图编号并遵循[贡献指南](../CONTRIBUTING.md)。区分 0.3.0 试验台、离线几何、服务器实验和真实玩家验收。
