# 接手清单

本文列出 Codex 留下的子系统、不变量、守护测试，以及未经决策记录不得改动的规则。新会话先读 [AGENTS.md](../../AGENTS.md) 和本文，再改代码。机械检查见 `python3 -B tools/check_takeover.py` 与 `python3 -B tools/check_gametest_baseline.py`。

当前开发线是单分支 `main`。每项工作用短命功能分支，经 PR 合入 `main`，合并后删除功能分支。玩法基线曾是 `ba06b9e` 的文件树，经 `6af489d` 前向恢复。

## 决策记录

| 编号 | 文件 | 不得擅自改掉的规则 |
| --- | --- | --- |
| 002 | [0002-unified-volume.md](../decisions/0002-unified-volume.md) | 统一逻辑网格；玩家建筑默认一起弯，不自动锁直 |
| 003 | [0003-wound-lining.md](../decisions/0003-wound-lining.md) | 玻璃衬里阻断覆盖面；修复要有裸露组织邻居 |
| 004 | [0004-assimilation.md](../decisions/0004-assimilation.md) | 同化后显示风暴方块；精准采集与普通拆取分开 |
| 005 | [0005-full-size-intake.md](../decisions/0005-full-size-intake.md) | 完整体出场；材料只有一份真实来源 |
| 006 | [0006-interception.md](../decisions/0006-interception.md) | 历史拦截条款；空手抓取携带已被 013 替代，其余普通物品规则仍有效 |
| 007 | [0007-authored-model.md](../decisions/0007-authored-model.md) | 开发以建筑原稿为准 |
| 008 | [0008-motion-and-reach.md](../decisions/0008-motion-and-reach.md) | 触手从根部带动；攻击可达域允许重叠 |
| 009 | [0009-local-damage.md](../decisions/0009-local-damage.md) | 只有实际原格破坏才记局部缺口；无总血条 |
| 010 | [0010-pack-lighting.md](../decisions/0010-pack-lighting.md) | 关包不改原版受光；不接管天空雾天气 |
| 011 | [0011-storm-protection.md](../decisions/0011-storm-protection.md) | 不锁定、不伤害自身和当前配对玩家 |
| 012 | [0012-sparse-wound-ledger.md](../decisions/0012-sparse-wound-ledger.md) | 原稿固定底稿 + 稀疏伤口清单；未加载视为未知且保留已核实伤口；畸形 NBT 不清空原账本 |
| 013 | [0013-ring-lifecycle-and-no-hand-grab.md](../decisions/0013-ring-lifecycle-and-no-hand-grab.md) | 双源入环、五处唯一归属、仅超 `N_max` 淘汰；停用空手抓取；仓库不修补身体 |
| 014 | [0014-ring-knockdown-and-disk.md](../decisions/0014-ring-knockdown-and-disk.md) | 击落才生成下坠实体；落地产物区分；防秒吸；五层环盘与天体动态 |
| 015 | [0015-ring-waves-and-tuning.md](../decisions/0015-ring-waves-and-tuning.md) | 受击地震波与外臂拨浪有界衰减；空闲包保持旧线格式；美术参数集中且越界拒绝 |

决策 001 已被 002 取代。改上表任何一条规则，先追加新的决策记录，再改代码。需要用户拍板的设计问题记在 [待用户拍板的问题](open-questions.md)，拍板前不能写成已采纳决策。

## 子系统

| 子系统 | 主要文件 | 守护测试或检查 | 不得在无决策时改掉 |
| --- | --- | --- | --- |
| 统一体积与登记表 | `FlexRig.java`、`Workshop.java`、`Lattice.java` | `FlexTests`、`LatticeTests`、`tools/check_flex_grid.py`、`tools/check_flexible_room.py` | 身体改回控制实体；另存一份可操作库存 |
| Sable 工程臂 | `SableMotor.java`、`GridLease.java` | `DriveTests`、`SupportTests`；Sable GameTest | 用物理代理代替玩家脚下的真实表面 |
| 伤口判定 | `WoundFront.java` | `WoundFrontTests`、`TissueSectionsTests`、`InvariantGuardTests` | 删掉 `GLASS`/`GLASS_FACE`/`PROTECTED`；让空气或玻璃传递修复源 |
| 组织账本 | `TissueBook.java`、`GrowthLedger.java` | `TissueTests`、`TissueIdentityTests` | 按方块种类或外观推断组织身份 |
| 修复落格 | `TissueRepair.java`、`StormIntake.java` | `TissueRepairTests`、`TissueStockRepairTests`、`TissueStockGlassTests`、`TissueStockMultiWoundTests`、`TissueDisconnectRepairTests`、`TissuePlayerFillTests`、`TissueSwallowRepairTests` | 绕过 `WoundFront.Reason.READY`；去掉快照与回滚；仓库与世界同时持有同一份余料 |
| 同化与采集 | `TissueHarvest.java`、`TissueBook.java` | `TissueIdentityTests`、`TissueTransferTests`、`TissueHarvestRepairTests`、`TissueContainerSafetyTests` | 普通拆取掉出原容器内容；未同化材料走销毁规则；拒绝、撤销、断线或旧档清空玩家容器 |
| 玻璃衬里 | `WoundFront.java`、决策 003 | `WoundFrontTests.linerBreach`、`bentOuterWall`、`TissueStockGlassTests` | 玻璃只改外观、不阻断修复 |
| 缺口显示 | `StormScars.java` | `tools/check_takeover.py` 禁止其中出现 `setBlock` | 让显示缓存改权威维度 |
| 原体稀疏伤口账本 | `BodyWoundBook.java`、`BodyWoundWatch.java`、`BodyWoundStore.java` | `BodyWoundBookTests`、`BodyWoundWatchTests` | 把工坊逐格账本套到全身；未加载猜成空气或清除已核实伤口；原生空气或玩家新放方块获得组织身份；未核实破坏写入伤口 |
| 材料守恒 | `StormIntake.java`、`StageSupply`、`StormReserve.java`、`RingDispatch.java`、`RingDisk.java` | `StormIntakeTests`、`StageSupplyTests`、`RingLifecycleTests`、`RingPhase2Tests`、`RingPhase3Tests`、`ReserveTests`、`CarryTests`、`CarryContendTests` | 来源与目标同时持有同一份材料；仓库修补身体；空手抓取环流块；击落后环流与下坠双持有 |
| 主世界支撑与交接 | `StormSupport.java`、`StormJoinTests` | `StormJoinTests`、`StormRideTests`、`docs/flex-storm-lease-handoff.md` | 放宽距离、时限或过期拒绝来换一次通过 |
| 局部损伤 | 决策 009、`StormEdits.java`、`BodyWoundWatch.java` | `StormTunnelTests`、`BodyWoundWatchTests` | 把命中或挥剑直接变成采掘；未核实的原格变化登记为伤口 |
| 配对保护 | 决策 011、`StormPolicy.java` | `StormPolicyTests`、`StormMarkTests` | 显式名单绕过自身或配对玩家保护 |
| 原稿绑定 | `models/storm-v1/`、`tools/bind_storm.py` | 构建时打包体积文件 | 原地改写美术交接或重置建筑分支 |
| 验证基线 | `docs/process/gametest-baseline.txt` | `tools/check_gametest_baseline.py` | 删除或改名测试却不改基线 |

## 改这些地方时

1. 先读对应决策和本表的守护测试。
2. 先补会失败的对照，再改实现。
3. 增删或改名 GameTest 时，同一提交更新 `docs/process/gametest-baseline.txt`。
4. 触及上表文件时，PR 写明是否改变决策规则。改变规则必须有新决策编号。
