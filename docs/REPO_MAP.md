# 仓库核心原语与源码地图（REPO_MAP · 自动生成，勿手改）

本文件由 [`tools/gen_repo_map.py`](../tools/gen_repo_map.py) 静态扫描 `src/flex` 自动生成，并由云端 CI 执行 `--check` 强校验防过期。
**防重复造轮子铁律**：任何新 AI 会话在新建工具类、坐标变换、区块访问、渲染通道或账本逻辑前，**必须先检索本表确认是否已有现成原语可复用**。

## 1. 源码规模与子包分布

- **总计**：`279` 个 Java 源码文件（`src/flex/java/io/github/resetsai/witherstorm/flex/`），受 [`tools/check_arch_fitness.py`](../tools/check_arch_fitness.py) 机械守卫。

| 子包 | 文件数 | 职责与边界 |
|---|---:|---|
| `flex（根包）` | 227 | 核心运行态、网络包、渲染、持久化、原格交互、方块环与工程臂 |
| `motion/（服务端安全）` | 26 | 纯服务端运动学、姿态帧、肢体/眼/口编排与空间查询（禁客户端导入） |
| `volume/（服务端安全）` | 7 | SVOL1LE 不可变原稿快照、BVH 索引与稀疏偏离投影（禁客户端导入） |
| `skin/` | 7 | CPU 侧表面网格化、M6.5a ExactPage 切片与战损索引 |
| `mixin/` | 12 | 薄壳原版钩子（移动、爬梯、潜行、门、压板、跨维菜单与原稿切片） |

## 2. 核心可复用底层原语（按领域）

| 领域 | 类 / 文件 | 类型 | 核心职责 | 关键入口方法 |
|---|---|---|---|---|
| 数学/坐标/投影 | `StormChart.java` | `class` | 原稿方块坐标映射与局部仿射基（无 LOD 近似） | `affineBasis()`, `between()`, `positive()`, `reach()` |
| 数学/坐标/投影 | `Lattice.java` | `class` | 分段仿射体积基网格与正体积判定 | `project()`, `accept()`, `axis()`, `positive()` |
| 数学/坐标/投影 | `CellGrid.java` | `class` | 只读可重建方块缓存（渲染与空间查询共用） | `of()`, `capture()`, `size()`, `workshop()` |
| 数学/坐标/投影 | `GridLayout.java` | `enum` | 材质地址与数据包索引布局（X 轴最快） | `of()`, `accepts()`, `contains()`, `containsIndex()` |
| 数学/坐标/投影 | `ProjectedGrid.java` | `class` | 不可变材质快照+姿态对与世界空间射线拾取 | `pick()` |
| 数学/坐标/投影 | `TriangleClip.java` | `class` | 3D Sutherland–Hodgman 三角形裁剪器 | `coord()`, `high()`, `low()`, `intersects()` |
| 数学/坐标/投影 | `StormRay.java` | `record` | 跨冷区边界不强载区块的射线投射 | `cast()`, `last()` |
| 数学/坐标/投影 | `StormDepth.java` | `class` | 眼空间投影与深度分层换算（M6.5a 对齐必用） | `project()`, `band()`, `eye()`, `farGap()` |
| 数学/坐标/投影 | `Facet.java` | `record` | 静态坐标三角形面片与边遍历原语 | `box()`, `cut()`, `edge()`, `center()` |
| 非强载区块访问 | `VolumeAccess.java` | `record` | 服务端体积交互共享上下文记录 | `address()`, `center()`, `live()`, `localHit()` |
| 非强载区块访问 | `StormWorkset.java` | `class` | 服务端热路径工作集（严禁同步强载区块） | `retain()`, `invalidate()`, `update()`, `frontier()` |
| 非强载区块访问 | `PairedAccess.java` | `class` | 双格方块（门/伴生格）可见性与破坏校验 | `canBreak()`, `door()`, `doorPartner()`, `visible()` |
| 非强载区块访问 | `BlockEdits.java` | `class` | 有界服务端放置与采集适配器 | `destroy()`, `place()`, `ordinary()` |
| 身份/租约/权限 | `StormSupport.java` | `record` | 材质与姿态版本记录；玩家状态映射统一用 actorMap() | `actorMap()`, `contact()`, `invalidate()`, `accept()` |
| 身份/租约/权限 | `GridLease.java` | `class` | 激活态派生注册表租约票据（崩溃后不复活） | `ready()`, `size()` |
| 身份/租约/权限 | `StormLandingLease.java` | `class` | 短命落脚预取租约（不授予碰撞或编辑特权） | `close()`, `tick()`, `columns()`, `distanceSq()` |
| 身份/租约/权限 | `StormPolicy.java` | `class` | 主动索敌策略（与世界编辑授权分离） | `load()`, `save()`, `uuid()`, `allows()` |
| 身份/租约/权限 | `StormStorage.java` | `class` | 容器形状匹配与原始维度所有权校验 | `accepts()`, `canPlace()`, `isolated()`, `matches()` |
| M6.5a渲染与光影 | `StormExactRenderer.java` | `class` | M6.5a 全身原格逐格表面（EXACT）主渲染器 | `invalidate()`, `reload()`, `dropTiles()`, `holes()` |
| M6.5a渲染与光影 | `StormPipeline.java` | `class` | 可选 Iris 公开 v0 API 桥接与安全回退 | `active()`, `fallback()`, `reload()`, `basic()` |
| M6.5a渲染与光影 | `StormShadow.java` | `class` | 光影包正交太阳运动体素阴影通道 | `reload()`, `render()` |
| M6.5a渲染与光影 | `StormMaterialPass.java` | `class` | 光影包实体材质绘制（不篡改全局投影矩阵） | `draw()` |
| M6.5a渲染与光影 | `StormAtlas.java` | `class` | 近场 1×1 原版图集 UV 融合与光照辅助 | `coord()`, `fade()`, `light()`, `material()` |
| M6.5a渲染与光影 | `StormUnpack.java` | `class` | 可选 GL 4.3 计算解包辅助（零私有扩展） | `supported()`, `beginBatch()`, `cullElements()`, `dispatchPooled()` |
| M6.5a渲染与光影 | `skin/ExactPages.java` | `class` | CPU 工作线程安全的原格单位面页索引 | `build()`, `bytes()`, `faces()`, `pages()` |
| M6.5a渲染与光影 | `skin/StormPatch.java` | `class` | 已签名区块的整区逐格单位面重烘焙 | `bake()`, `corner()`, `halo()` |
| M6.5a渲染与光影 | `skin/VolumeSurface.java` | `class` | 自适应面连通预览网格构建 | `bake()`, `nativeArea()` |
| 持久化与守恒账本 | `GrowthLedger.java` | `class` | 单实体单在途方块账本（零代理实体/二份库存） | `read()`, `save()`, `absorb()`, `arrive()` |
| 持久化与守恒账本 | `GrowthChunk.java` | `class` | 同步收据：核验单个已加载完整区块状态 | `confirm()`, `verify()`, `confirmBatch()` |
| 持久化与守恒账本 | `StageSupply.java` | `class` | 服务端唯一实材供应所有者（含方块环吸料） | `load()`, `pick()`, `place()`, `tick()` |
| 持久化与守恒账本 | `StageSupplyFile.java` | `class` | 单写者账本文件存储（损坏时拒绝空回退） | `open()`, `commit()`, `current()`, `page()` |
| 持久化与守恒账本 | `StormReserve.java` | `class` | 紧凑私密储备账本（归属唯一 GrowthLedger） | `read()`, `save()`, `directory()`, `add()` |
| 持久化与守恒账本 | `TissueBook.java` | `class` | 局部组织来源登记（独立于材质与库存） | `accepts()`, `read()`, `register()`, `save()` |
| 骨架/原稿/运动学 | `volume/StormVolume.java` | `class` | 不可变线程安全 SVOL1LE 原稿快照 | `load()`, `blockCount()`, `bounds()`, `boxCount()` |
| 骨架/原稿/运动学 | `volume/SvolIndex.java` | `class` | 按分组构建的原始数组 BVH 包围盒索引 | `find()`, `all()`, `group()`, `select()` |
| 骨架/原稿/运动学 | `volume/StormEdits.java` | `class` | body_v1 材质偏离稀疏投影 | `invalidate()`, `place()`, `group()`, `pack()` |
| 骨架/原稿/运动学 | `motion/StormRig.java` | `class` | 完整体积 21 分组绑定与局部坐标转换 | `bind()`, `common()`, `family()`, `jawMix()` |
| 骨架/原稿/运动学 | `motion/StormFrame.java` | `class` | 纯运动学姿态帧（模型空间偏移与旋转） | `project()`, `hermite()`, `hermiteDeriv()`, `action()` |
| 骨架/原稿/运动学 | `motion/StormSpatial.java` | `class` | 已接受姿态下的局部射线/包围盒/光束查询 | `beam()`, `box()`, `ray()`, `query()` |
| 骨架/原稿/运动学 | `FlexRig.java` | `class` | 服务端主装配注册表与持久地址管理 | `build()`, `find()`, `read()`, `active()` |
| 骨架/原稿/运动学 | `StormStage.java` | `class` | 创造模式纯方块本体总控协调器 | `active()`, `read()`, `update()`, `bondId()` |
| 原格交互与方块环 | `StormNativeAction.java` | `class` | 服务端原格射程、破坏与多格原子放置权威复核 | `breakable()`, `extendAll()`, `handle()`, `shouldTryUse()` |
| 原格交互与方块环 | `StormNativeMenu.java` | `class` | 防重生撞号的跨维原生/模组容器菜单会话代理 | `clear()`, `checkBlock()`, `checkBlockPos()` |
| 原格交互与方块环 | `StormNativeAim.java` | `class` | 已加载无歧义坐标系内的首个真实原格拾取 | `pick()`, `geometry()` |
| 原格交互与方块环 | `FlowPath.java` | `class` | 方块环单位立方体纯数学轨迹（无相机/实体态） | `pick()`, `sample()`, `albedoRgb()`, `corruption()` |

## 3. 完整类名清单（CI 漂移检测锚点）

以下清单覆盖 `src/flex` 全部类；任意新增、重命名或删除均会触发 `tools/gen_repo_map.py --check` 报错，同步命令：`python3 -B tools/gen_repo_map.py --write`。

### `flex（根包）` (227)
`ActionPacket`, `Aim`, `ArmAction`, `Armature`, `BeaconGuide`, `BeamClaim`, `BeamExcavation`
`BeamGeometry`, `BeamLink`, `BeamOverlay`, `BeamRenderer`, `BeamSlab`, `BlockCargo`, `BlockEdits`
`BodyAction`, `BodyAngles`, `BodyConnectivity`, `BodyLattice`, `BodyMotor`, `BodySight`
`BodyTissueHarvest`, `BodyWounds`, `CargoPlacement`, `CarryNet`, `CarryOverlay`, `CarryRack`
`CartActions`, `CartAim`, `CartBroadcast`, `CartIntent`, `CartPacket`, `CartRenderer`, `CartReplica`
`CavityVisibility`, `CellGrid`, `CoatSite`, `Connectivity`, `ContactGrid`, `DeckItems`, `DoorSafety`
`DriveShape`, `EscapeRoute`, `Facet`, `FeedThrottle`, `FlexBodies`, `FlexEvents`, `FlexInput`
`FlexLighting`, `FlexMenus`, `FlexModule`, `FlexRenderer`, `FlexRig`, `FlightTarget`, `FlowBroadcast`
`FlowPacket`, `FlowPath`, `FlowRenderer`, `FlowReplica`, `FlowSparks`, `Footing`, `FramePacket`
`GridLayout`, `GridLease`, `Grip`, `GripSeat`, `GrowthChunk`, `GrowthLedger`, `GrowthRefund`
`GrowthRules`, `HeadMotion`, `IntakeDisplay`, `Interactions`, `LandingPacket`, `Landings`, `Lattice`
`LidBroadcast`, `LidHinge`, `LidPacket`, `LocalPlacement`, `LooseDrops`, `LooseItemFlow`
`LooseItemIndex`, `MechanismPlacement`, `MiningOverlay`, `MiningPacket`, `Motion`, `MotionGround`
`Observers`, `PairedAccess`, `PairedMotion`, `PistonLimits`, `PistonSample`, `PlateContacts`
`PoseSample`, `ProjectedGrid`, `PulseCore`, `RailPlacement`, `ReachAction`, `RepairArc`
`RepairDispatch`, `Replica`, `RideHistory`, `RingCapacity`, `RingKnockdown`, `RingKnockdownPacket`
`RingPalette`, `SableMotor`, `ShellBlocks`, `StageHand`, `StageSupply`, `StageSupplyFile`
`StageSupplyIds`, `StageSupplyRecord`, `StormAshView`, `StormAssets`, `StormAtlas`, `StormBarrier`
`StormBeam`, `StormBodyCompat`, `StormBulk`, `StormChart`, `StormClamp`, `StormClampField`
`StormConfig`, `StormContact`, `StormDamageStore`, `StormDepth`, `StormDraft`, `StormEscape`
`StormExactData`, `StormExactPause`, `StormExactRenderer`, `StormEyeLayout`, `StormEyeLedger`
`StormEyeMask`, `StormEyePacket`, `StormFixtureView`, `StormFixtures`, `StormFloor`, `StormFootPhase`
`StormFrameClock`, `StormGenerator`, `StormHeart`, `StormHoleMask`, `StormHunt`, `StormImpact`
`StormIntake`, `StormJoin`, `StormLandingLease`, `StormLead`, `StormLift`, `StormLightClips`
`StormLightRings`, `StormLightShape`, `StormLightSurface`, `StormLightView`, `StormMark`
`StormMaterialPass`, `StormMouth`, `StormNativeAction`, `StormNativeAim`, `StormNativeInput`
`StormNativeMenu`, `StormNativePress`, `StormPacket`, `StormPassage`, `StormPaths`, `StormPatrol`
`StormPipeline`, `StormPlotTrace`, `StormPolicy`, `StormRay`, `StormReserve`, `StormRuler`
`StormScarPacket`, `StormScarState`, `StormScarView`, `StormScars`, `StormShadow`, `StormShot`
`StormShotLink`, `StormShotMotion`, `StormShotPacket`, `StormShotShape`, `StormShotSweep`
`StormShotTrack`, `StormShotView`, `StormShotWard`, `StormSignals`, `StormSolarSlice`, `StormSpanBounds`
`StormStage`, `StormStockSkin`, `StormStorage`, `StormSupport`, `StormSupportPacket`, `StormTileLight`
`StormTiles`, `StormUnpack`, `StormView`, `StormVolley`, `StormWindow`, `StormWindowEditor`
`StormWindowPacket`, `StormWindowView`, `StormWindows`, `StormWork`, `StormWorkset`, `SurfaceLod`
`SurfaceMotion`, `SweepGuard`, `TendrilCut`, `TendrilJournal`, `TendrilTrace`, `TentacleCapsules`
`TentacleWake`, `ThroatRouter`, `TissueBook`, `TissueHarvest`, `TissueRepair`, `TravelPlan`
`TriangleClip`, `VolumeAccess`, `VolumeActionEvent`, `Workshop`, `WoundFront`, `WoundQueue`

### `motion/（服务端安全）` (26)
`ArmChoreography`, `ArmDirector`, `ArmLanes`, `ArmMotionIntent`, `ArmPath`, `ArmReach`, `ArmRoam`
`CentralJaw`, `CoupledCurvatureSolver`, `SanctumMotion`, `StormAim`, `StormAttention`, `StormBite`
`StormBody`, `StormDesign`, `StormDischarge`, `StormFootprint`, `StormFrame`, `StormHeads`, `StormReach`
`StormRhythm`, `StormRig`, `StormScore`, `StormSpatial`, `StormSpatialBounds`, `StormSpatialOpening`

### `volume/（服务端安全）` (7)
`StormColumn`, `StormEdits`, `StormEditsSnapshot`, `StormEditsWindow`, `StormVolume`, `SvolIndex`
`SvolMetadata`

### `skin/` (7)
`ExactPage`, `ExactPages`, `ExactQuadSink`, `StormPatch`, `StormScarIndex`, `SurfacePages`
`VolumeSurface`

### `mixin/` (12)
`AuthoredSection`, `Climbing`, `DoorPower`, `EntityDropProtection`, `EntityMovement`
`FallingBlockLanding`, `FurnaceData`, `NativeMenuBlock`, `NativeMenuEntity`, `ServerMovement`
`SneakEdge`, `StonePlate`
