# 013 · 触手耦合曲率求解与 C¹ 蒙皮连续性

**状态**　已采纳（v2 修订：补齐增量修正公式、静态原稿边界与 CPU 帧耗时红线）。适用于完整原稿十三条触手的运动学求解、蒙皮插值、包围盒裁剪与审计工具；补充并细化[决策 007](0007-authored-model.md)（不可变原稿与弧长驱动）和[决策 008](0008-motion-and-reach.md)（无中段尖折、无永久瞄准禁区）。

## 问题与量化证据（`ARM-NOTCH-01`）

- 现状全链路源码审计与实测定位到巨臂折弯处的动态折叠与滞后伪影（`ARM-NOTCH-01`）：
  - `StormFrame` 后置旋转限幅器与中心线脱节，实测横截面滞后角高达 `20.74°`（`arm_w` `IDLE@1144 span=4`）与 `18.18°`（`arm_e` `PULL0@44 span=3`），在 5 类合成极限弯曲压测下产生 `1,543` 次四面体翻面折叠与 `10` 次自穿插；
  - `arm_e` `marker[6]` 原稿折角 `48.1°` 与 `marker[5]` 折角 `35.4°` 因低于 `ArmPath.sharp()` `60°` 硬阈值而零平滑；根部站位阈值保留 `0.28`（实测优于 `0.40`）；
  - 静态体素投影核验表明，`blocks.svol.gz` 巨臂原稿本身由 14 段直棱柱体素拼接，近景可见的 ~280 格静态台阶属[决策 007](0007-authored-model.md) 不可变模型固有几何；本决策目标是彻底消除动态弯曲导致的翻面折叠、自穿插、后置限幅滞后与畸变，并提供零扩容中心线 `C¹` 连续蒙皮，而非修改静态模型几何。

## 不可妥协不变量

1. **原稿与逐格保真**：严格遵守[决策 007](0007-authored-model.md)不可变 `SVOL1LE` 原稿，维持 M6.5a 全身原格 `EXACT` 1:1 逐体素保真，不展平重体素化、不插格拉长。
2. **动作语义约束**：严格遵守[决策 008](0008-motion-and-reach.md)，消除孤立中段尖折，不引入永久瞄准禁区或分区切割攻击可达域。
3. **数值、几何与性能门限**：
   - 根部锚定误差：`< 1e-12`，且静止根部在 CPU/GPU 端位级恒等返回（交界零裂缝）；
   - 分段应变范围：`[0.90, 1.10]`；
   - `StormArmAudit --v2`：`folded = 0`，`V2_REAL_SUMMARY` 与 `V2_SUMMARY` 均满足 `edgeFail = 0`、`lagFail = 0`、`selfWitnesses = 0`；
   - `StormFrame` CPU 性能红线：100 帧混合姿态平均耗时 `≤ 3.6 ms`（不超过基线 `2.39 ms` 的 `1.5×`）；
   - 4 处 CPU/GPU 蒙皮路径（`StormFrame` / `StormStockSkin` / `storm_unpack.glsl` / `storm_body.vsh`）一致性：`< 0.01f`；
   - `Frames[48]` 缓冲布局：**零字节增长**（固定 768 floats，复用既有矩阵闲置分量）。

## 四阶段架构与交付门禁

1. **Phase 0 · 基线审计升级（`StormArmAudit --v2`）**　扩展 [`tools/StormArmAudit.java`](../../tools/StormArmAudit.java) 与 [`tools/check_storm_arms.py`](../../tools/check_storm_arms.py)，新增确定性 14 方向表层采样、边长压缩比、旋转-切向滞后角、相邻跨度内弯自交、巨臂 `HURT` 细步长覆盖与 5 类合成极限压测姿态，先锁定现网量化红线再改运行时代码。
2. **Phase 1 · 路径单一真实来源（`ArmPath` SSOT + `ArmPath.bendBlend()`）**　将 `StormSpatialBounds.Chart` 重复的平面/弦投影逻辑收敛到 [`ArmPath`](../../src/flex/java/io/github/resetsai/witherstorm/flex/motion/ArmPath.java) 单一真实来源，将 `sharp()` 硬开关升级为 `15°–60°` 五次平滑（`ArmPath.bendBlend()`），保留 `ArmPath.sharp(int)` 用于面片烘焙决策，并保留实测最优的 `0.28` 根部站位阈值。
3. **Phase 2 & 2.5 · 意图管线、增量耦合求解与性能红线（`ArmMotionIntent` + `CoupledCurvatureSolver`）**　建立面向未来复杂动作的 `ArmMotionIntent` 切向空间混合管线，在 [`StormFrame`](../../src/flex/java/io/github/resetsai/witherstorm/flex/motion/StormFrame.java) 平行传输前基于精确增量钳制修正 `corr[i] = target[i] * rot[i]⁻¹` 仅对真实曲率超限（`maxExcess > tol`）平滑松弛当前姿态弦（避免静态折角奇偶偏置引发的 S 形畸变），并严格控制在 `≤ 3.6 ms/frame` CPU 红线内；其中 `ArmDirector` 主动 IK 目标按设计保留 `skipRelax` 例外通道。
4. **Phase 3 · 零扩容 `C¹` 蒙皮与 Bézier 凸包裁剪**　复用 `Frames[48]` 既有闲置浮点分量（`col 1.w`、`col 2.w`、`col 3.xyzw`）编码 `m_rest` / `m_next` 站切向，4 端同步升级为 `C¹` Cubic Hermite + `nlerp` 蒙皮以提供中心线 `C¹` 连续性；配套 de Casteljau Bézier 凸包与导数精确保守包围盒（`StormSpanBounds` / `StormSpatialBounds`）。
5. **Phase 4 · 严格串行收口**　全套离线门禁与 CPU 性能基准通过 → 本地 `EXACT` 实拍视觉锁版 → 全量 Flex GameTests 回归与精准刷新 → 提交 Tier B 外部红队审计包。

## 关联基线

- 原稿与弧长绑定见[决策 007](0007-authored-model.md)，待机编排与可达域见[决策 008](0008-motion-and-reach.md)。
- 既有运动学入口与审计工具见 [`docs/REPO_MAP.md`](../REPO_MAP.md) 与 [`tools/StormArmAudit.java`](../../tools/StormArmAudit.java)。
