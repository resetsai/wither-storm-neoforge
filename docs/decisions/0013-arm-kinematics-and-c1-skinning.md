# 013 · 触手耦合曲率求解与 C¹ 蒙皮连续性

**状态**　已采纳。适用于完整原稿十三条触手的运动学求解、蒙皮插值、包围盒裁剪与审计工具；补充并细化[决策 007](0007-authored-model.md)（不可变原稿与弧长驱动）和[决策 008](0008-motion-and-reach.md)（无中段尖折、无永久瞄准禁区）。

## 问题与量化证据（`ARM-NOTCH-01`）

- 现状全链路源码审计与实测定位到巨臂折弯处周期性 V 型缺口伪影（`ARM-NOTCH-01`）：
  - `StormFrame` 旋转限幅器与中心线脱节，全动作普遍饱和，实测横截面法向滞后角高达 `20.74°`（`arm_w` `IDLE@1144 span=4`）与 `18.18°`（`arm_e` `PULL0@44 span=3`）；
  - `arm_w` 根部插入 `40.54` 格超短段（`w/L = 2.812`），`arm_e` `marker[6]` 原稿折角 `48.1°` 与 `marker[5]` 折角 `35.4°` 因低于 `ArmPath.sharp()` `60°` 硬阈值而零平滑；
  - 粗臂圆角方截面（$r = 82..114$）M0 / M1 / M2 / M3 体素仿真对照证明：单独去限幅不升 `C¹`（M1）反而恶化站界折角（`HURT` 达 `60.6°`），2 站 DQS（M3）仍留 `7.4°–17.9°` 折痕；必须同时落地**耦合微分曲率求解器**（保 $\kappa r < 1$、滞后角归 `0.000°`、背面剔除 `0%`）与 **`C¹` 连续蒙皮**（将站界折角压至 `0.26°–2.88°`）。

## 不可妥协不变量

1. **原稿与逐格保真**：严格遵守[决策 007](0007-authored-model.md)不可变 `SVOL1LE` 原稿，维持 M6.5a 全身原格 `EXACT` 1:1 逐体素保真，不展平重体素化、不插格拉长。
2. **动作语义约束**：严格遵守[决策 008](0008-motion-and-reach.md)，消除孤立中段尖折，不引入永久瞄准禁区或分区切割攻击可达域。
3. **数值与几何门限**：
   - 根部锚定误差：`< 1e-12`，且静止根部在 CPU/GPU 端位级恒等返回（交界零裂缝）；
   - 分段应变范围：`[0.90, 1.10]`；
   - 4 处 CPU/GPU 蒙皮路径（`StormFrame` / `StormStockSkin` / `storm_unpack.glsl` / `storm_body.vsh`）一致性：`< 0.01f`；
   - `Frames[48]` 缓冲布局：**零字节增长**（固定 768 floats，复用既有矩阵闲置分量）。

## 四阶段架构与交付门禁

1. **Phase 0 · 基线审计升级（`StormArmAudit --v2`）**　扩展 [`tools/StormArmAudit.java`](../../tools/StormArmAudit.java) 与 [`tools/check_storm_arms.py`](../../tools/check_storm_arms.py)，新增确定性 14 方向表层采样、边长压缩比、旋转-切向滞后角、相邻跨度内弯自交、巨臂 `HURT` 细步长覆盖与 5 类合成极限压测姿态，先锁定现网量化红线再改运行时代码。
2. **Phase 1 · 路径单一真实来源（`ArmPath` SSOT + `blend_15_60`）**　将 `StormSpatialBounds.Chart` 重复的平面/弦投影逻辑收敛到 [`ArmPath`](../../src/flex/java/io/github/resetsai/witherstorm/flex/motion/ArmPath.java) 单一真实来源，将 `sharp()` 硬开关升级为 `15°–60°` 五次平滑（`blend_15_60`），并治理 `arm_w` 超短根段。
3. **Phase 2 · 意图与耦合求解（`ArmMotionIntent` + `CoupledCurvatureSolver`）**　建立面向未来复杂动作的 `ArmMotionIntent` 切向空间混合管线，在 [`StormFrame`](../../src/flex/java/io/github/resetsai/witherstorm/flex/motion/StormFrame.java) 平行传输前基于精确微分四元数增量 `qCur * qPrev⁻¹` 迭代重分配曲率，将截面滞后角归零并保持 `ArmDirector` / `ArmChoreographyBench` 全部门禁通过。
4. **Phase 3 · 零扩容 `C¹` 蒙皮与 Bézier 凸包裁剪**　复用 `Frames[48]` 既有闲置浮点分量（`col 1.w`、`col 2.w`、`col 3.xyzw`）编码 `m_rest` / `m_next` 站切向，4 端同步升级为 `C¹` Cubic Hermite + 平滑四元数蒙皮；配套 de Casteljau Bézier 凸包与导数精确保守包围盒（`StormSpanBounds` / `StormSpatialBounds`），并通过 `exactVerify`、全量 GameTest 与本地 `EXACT` 实拍终验。

## 关联基线

- 原稿与弧长绑定见[决策 007](0007-authored-model.md)，待机编排与可达域见[决策 008](0008-motion-and-reach.md)。
- 既有运动学入口与审计工具见 [`docs/REPO_MAP.md`](../REPO_MAP.md) 与 [`tools/StormArmAudit.java`](../../tools/StormArmAudit.java)。
