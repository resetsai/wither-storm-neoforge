# 仓库约定

开始前阅读根目录的 [AGENTS.md](../AGENTS.md)、[文档权威索引](../docs/INDEX.md)、[核心原语地图](../docs/REPO_MAP.md)、[工程指南](../docs/agent-engineering-guide.md)、[README](../README.md) 和[路线图](../ROADMAP.md)。以[当前架构](../docs/architecture.md)及[决策 002](../docs/decisions/0002-unified-volume.md)为准。用中文记录进度、测试和局限。

主线位于 `main`，以 `-Pflex` 的 3,000 格原稿为主，常驻视觉与几何基线为 M6.5a 全身原格渲染（`-Dwitherstorm.detail=EXACT`）。保留连续方块地址与唯一库存。玩家建筑、机器、空气和内外壁一起弯曲。不要因玩家施工自动锁直或在机器中间插入新层。Sable 负责工程臂运动代理。整模使用自研姿态和按需接触，不创建身体控制实体。主动索敌遵守[名单和管理权限](../docs/guides/storm-targeting.md)，命中和实际破坏另验。

按[决策 011](../docs/decisions/0011-storm-protection.md)，任何攻击都不得锁定或伤害风暴自身和当前配对玩家。连带爆破、牵引、载具和换绑要分别复核。宠物也不能被主动锁定。不得阻止其他来源的正常伤害或采掘。

PR 须从 `main` 切短命分支、关联路线图编号、遵循[贡献指南](../CONTRIBUTING.md)与[声明式 CI 配置](../tools/ci_config.json)，新建类前先查[核心原语地图](../docs/REPO_MAP.md)避免重复造轮子（不无故全文件重排格式），提交前通过 `tools/check_repo_hygiene.py`、`tools/check_arch_fitness.py`、`tools/gen_repo_map.py --check` 与离线门禁，且 CI 全绿后保持 Open 等待维护者人工审阅合并（禁止自动合并）。区分 0.3.0 试验台、离线几何、云端软件光栅（`llvmpipe`）、服务器实验和 RTX 4070 真实玩家验收。
- **无状态会话与风险分级合并**：任何新会话均须按 [`docs/industrial-standards.md`](../docs/industrial-standards.md) §5 运行 `python3 -B tools/check_pr_risk.py --base origin/main`（Tier A 须 L1 CI 全绿 + L2 独立对抗审查；Tier B 须额外完成 `--audit-packet` 跨模型红队终审）。
