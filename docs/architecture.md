# 凋零风暴架构

[基线实现与不变量](#基线实现与不变量) · [长期设计与验收](#长期设计与验收)

## 基线实现与不变量

范围锁定 `ba06b9e17b5780c673945f62cb4ce14939eb1cbd`。本节记录该提交的实现与边界。设计目的与反例见 [DECISIONS](archive/snapshots/DECISIONS.md)，验证顺序见 [HANDOFF](archive/snapshots/HANDOFF.md)。

下文及两份配套文档用 `相对路径::类名.成员` 导航。路径前缀均相对仓库根，省去的 `.java` 按原大小写补齐。

| 前缀 | 展开 |
|---|---|
| `F/` | `src/flex/java/io/github/resetsai/witherstorm/flex/` |
| `T/` | `src/flexTests/java/io/github/resetsai/witherstorm/flex/` |
| `S/` | `src/flexShowcase/java/io/github/resetsai/witherstorm/flex/` |

### 1. 运行边界与真值来源

| 场景 | 持久真值 | 临时表示与限制 |
|---|---|---|
| 原稿整模，`-Pflex` | `F/StormStage::StormStage.save` 在主世界保存场景数据，键为 `witherstorm_stage`。实际方块在 `witherstorm:body_v1`。整模收据与材料另按场景 UUID 保管 | 一个活动整模。自研动作、局部投影与接触。画整座不要求加载全部原格，画面或蓝图不能代替已生成区块授权操作 |
| 小型机房与工程臂，`-Pflex` | `F/FlexRig::FlexRig.save` 使用 `witherstorm_flex`，真实方块在 `F/Workshop::Workshop.KEY` 对应的 `witherstorm:workshop`，原点 (12,110,0) | `F/SableMotor::SableMotor.advance`、`F/Lattice::Lattice.safeTo`、`F/ProjectedGrid::ProjectedGrid.pick` 属于工程夹具。44 格臂测试不能外推到整模 |
| 旧试验 | `src/main/` 默认 0.3.0 双 Plot，`src/legacy/` 另用 `-PlegacyTendril` | 跨 Plot 造型和端口是对照。不能把旧存储、票据或控制实体接回整模 |
| 构建边界 | `build.gradle` 按属性选择源码与 `build/<profile>/`，`gradle/sable-lab.gradle` 锁定 Sable 2.0.7 | 柔性构建 0.4.0-alpha.1。叠加 `-PsableLab` 才编译 T，`-Pshowcase` 引入脚本客户端。前者的测试维度不替代正式 `body_v1` 实测 |

#### 原稿到原格

1. `models/storm-v1/data/volume.json` 和 `blocks.svol.gz` 是建筑交付物，来源 `65c11af`。绑定在 `src/flex/resources/data/witherstorm/rig/storm-v1.json`，另有 `storm-v1-jaw.json`。核对入口 `tools/bind_storm.py`，默认只读。
2. `F/StormAssets::StormAssets.load` 异步取得 `F/motion/StormDesign::StormDesign.bundled` 和 `F/motion/StormRig::StormRig`。体积读取走 `F/volume/StormVolume::StormVolume.load`、`F/volume/SvolIndex::SvolIndex.build`。解包大小为 `8 + 14 × boxCount`，盒使用左闭右开边界。
3. [体积实测](archive/logs/flex-storm-volume-results.txt) 有 976,066 盒、4,293,537,655 个非空气格、26 种调色板状态、21 组、148 个路径点。总方块数超过有符号 32 位，计数和乘法用 `long`。13 臂为组 2–9、16–20，不能把 2–20 当连续臂号。头序 0、1、2 为西、中、东。
4. `F/StormGenerator::StormGenerator.fillFromNoise` 仅生成请求到的缺列。生成器要求 `F/volume/StormColumn::StormColumn.LOW` 与 `HIGH` 对应 Y ∈ [−2032,2032)，共 4064 层、254 个 16 高截面。3,000 是原稿总高度。原格坐标零偏移，已生成列由原版保存，重载不能重新按蓝图铺满玩家挖开的空气。
5. `F/motion/StormRig::StormRig.corner` 取得原稿角点的绑定，`F/motion/StormFrame::StormFrame.project` 先形变再应用躯体变换。主世界点按场景原点加投影坐标除以 `divisor`；反查先减原点再乘比例，随后在变形几何上求原格。没有一个逆刚体矩阵能完成全身反查。比例允许 1–128，`divisor=1` 才是 1∶1。

### 2. 单刻主控与网络

- `F/FlexEvents::FlexEvents.tick` 在服务端 Post 先调 `F/StormStage::StormStage.update`，再独立更新现有工程臂和降落，最后 `F/CarryNet::CarryNet.publish`。进入存档、逻辑时钟和渲染插值是三种时序。
- `F/StormPacket::StormPacket` 携带 id、serverTime、origin、divisor、mode、epoch、前后 cue 等。模式为 STOP、BIND、LIVE、DEMO。停播或资源未就绪时不推进正常整模帧。姿态与权限不能靠客户端动画重建。
- `F/StormStage::StormStage.update` 检查夹咬、巡视和目标授权，调用 `F/StormWork::StormWork.tick`。后者要求同一场景、服务端当前刻，重复刻直接返回，跳刻会 reset。BIND 取静止姿态，夹咬取压力样本，普通路径由 `F/motion/ArmDirector::ArmDirector.update` 求已接受帧。随后更新窗口、再查目标。禁止存盘时停拆、停光束取料、撤广播。
- 可存盘时先尝试补交待付收据，推进在途材料，再接收光束与触手本刻的新收据，最后发布材料。返回场景层复核牵引视线，交给 `F/StormSupport::StormSupport.accept`，完成夹咬结算、施加牵引、发布场景，再推进已授权弹体或巡视扫描。改变次序须检查同刻撤权和双扣。
- 场景发布 `F/StormStage::StormStage.near` 的退出距离为 `min(8192,6600/divisor+320)`，加入阈值另减 `clamp(600/divisor,16,192)`。此处比较距离平方。它不授予区块票、材料广播、碰撞或编辑权限。
- `F/FlexEvents::ModEvents.registerPayloads` 分别注册 `jaw1` 场景、`flow3` 材料、`ring_kd1` 环流近战击落、`flex10` 工程帧等。原格右键由 `F/StormNativePress::StormNativePress.register` 单独注册 `storm_native1`。改字段须同时查两端编解码、冷加入、旧包、断流与重登。

### 3. 原格更改、缺口与眼部

| 层 | 精确契约 |
|---|---|
| 成功写入 | `F/mixin/AuthoredSection::AuthoredSection.witherstorm$observe` 在 `LevelChunk.setBlockState` 返回非空时通知 `F/StormScars::StormScars.observe`。只处理服务端主线程的身体维度，先使支撑失效、通知眼部，再标记重查截面。该信号本身不证明破坏者、掉落去向或可领取材料 |
| 显示缺口 | `F/StormScars::StormScars.sample` 只读已加载列，原稿非空气、当前严格为 `Blocks.AIR` 且无方块实体才纳入缺口。列附件最多四个 long 存重查位，队列 512，每刻 4，`F/StormScarPacket::StormScarPacket.LIMIT` 为 2048。容量、延迟或未知替代物可能造成视觉遗漏，不能据此修补或扣账 |
| 局部覆盖 | `F/volume/StormEdits::StormEdits.Cell` 的 AIR=(0,−1)，UNKNOWN=(−1,−2)，材料编码 1–255，组号 0–20。MAX_EDITS=1,048,576，MAX_SECTIONS=65,536。`F/volume/StormEditsWindow::StormEditsWindow.MAX_CELLS` 为 65,536。覆盖、快照和客户端补面均非可操作库存 |
| 查询结果 | `F/motion/StormSpatial::StormSpatial.query` 有 HIT、MISS、UNKNOWN。MAX_REGIONS=16,384，MAX_CELLS=512，盒单轴跨度上限 64。预算耗尽、非法几何或窗口不匹配不能视为射线畅通。明确的原格窗口写入见 `F/StormWindowEditor::StormWindowEditor.edit` |
| 三眼 | `F/StormEyeLedger::StormEyeLedger.observe`、`F/StormEyeLayout::StormEyeLayout.resolve` 和 `restored` 各眼独立。任一核心光路完全失去原材即闩锁，须该路全部恢复。受损地址 n 满足 `2n ≥ area` 置面积锁，降至 `5n ≤ area` 才解。中眼 44×44，深度 9，阈值 968/387。侧眼按斜向真实光路计算。未核实掩码为暗，不能用中眼的世界 Z 列代替侧眼 |

[爆炸对照](archive/reports/flex-explosion-test.md) 区分主世界地形和身体原格。主世界投影旁的普通 TNT 不会自动在另一维度写缺口。眼部复明已有实际补格对照，未交付自动补眼。

### 4. 承托、移交与主世界交互

1. **申请列**。`F/StormWindow::StormWindow.tick` 与 `F/StormLandingLease::StormLandingLease.request` 管理原格申请。1∶1，原申请最多 4 列，DURATION=1200 刻，`witherstorm_local` 票据超时 30 刻。核实前不降落。到期、离开、失效、停播须撤回。不能把票超时、申请期限与材料片寿命混用。
2. **取材料片**。`F/StormSupport::StormSupport.area` 的 site 半径 R=6，即 13³；site 为空走下颌专用 GRID，半开范围 [−6,11)×[−594,−572)×[987,1004)。`F/StormWorkset::StormWorkset.update` 的近身 CAP=4、TTL=40、MAX_PROBES=4。它限制运行中近身材料片和探测，不划分机器区域。
3. **同步**。`F/StormSupport::StormSupport.publish` 初次、材料 revision 不同或服务端刻为 40 的倍数时发完整材料。其余帧可复用。`F/StormSupportPacket::StormSupportPacket` 的 air、fixtures 同有或同无，上界分别为 2048、512。原格改动须让所有重叠片失效。客户端 `receive` 保留至多 12 个已供姿态。
4. **随动**。`F/mixin/EntityMovement::EntityMovement.witherstorm$collide` 以原版 `Entity.collide` 返回值为输入。联查 `F/FlexBodies::FlexBodies.collide`、`F/StormFloor::StormFloor.before`、`after`、`carry` 与 `F/mixin/ServerMovement`。以真实足迹区分支撑带动与自身步行。缺包、换材料、换玩家对象、跳离均不能套用旧位移。
5. **移交**。同片续帧和换原格片是两条证明链，材料移交成功也不自动转移观察中心。详见下表与 [最后的上升臂对照](archive/reports/flex-storm-lease-handoff.md)。

| 符号 | 必查条件 |
|---|---|
| `F/StormSupport::StormSupport.sameStream`、`chain` | id、origin、revision、epoch、mode 一致，cells 与 rig 同一对象。每个中间刻齐全，链跨度受 `F/RideHistory::RideHistory.MAX_BATCH` = 10 限制。这是验链上限，不许可一次走完 10 段 |
| `F/StormSupport::StormSupport.latestReachable`、`catchUp`、`confirmedStep` | 追帧分支一次最多 6 段，片中心距离平方 ≤81。可拆批不代表能跳过中间姿态。先验真实脚点，区分重复与相邻逻辑刻。固定边界 2490→2493 可接、2490→2494 超限，下一输入补余段 |
| `F/StormJoin::StormJoin.paired` | 两个不同 site 的 LIVE 片必须同 id、epoch、tick、原点和同一帧对象，均无 parts。中心差逐轴 ≤6，还须逐格核对重叠和所属组。不能仅以两片相交认定可接 |
| `F/StormLandingLease::Watch.next` | LIVE、1∶1、IDLE、无压力、无 liveUpdates，前一刻移交证明有效。新 site 所需列是原集合的子集。当前帧旧锚距离 ≤24、新锚 ≤6 且更近。只移观察中心，保留申请足迹与原截止刻 |
| `F/StormNativePress::StormNativePress.matches`、`register` | id、epoch、revision、site 与命中格匹配。请求刻在 [片刻−3,片刻]，同连接序号从正数严格递增，接收间隔至少 3 刻。此处 3 刻不是所有数据包的通用宽限 |

**原格右键**。`F/StormNativeInput::StormNativeInput.click` → `F/StormNativeAim::StormNativeAim.pick` → `F/StormNativePress` → `F/StormNativeAction::StormNativeAction.handle`。服务器独立重验授权、双世界边界和会话、原格来源、最近可见面、回调后现场。当前面向主世界创造管理员，空手打开或以无额外组件的石头、木桶、箱子尝试放置。`F/StormStorage::StormStorage.isolated` 拒绝自动连箱、邻列未知和开盖受阻。原生方块实体拥有 27 格库存，支撑包不携带容器 NBT。详见 [单桶和单箱](archive/reports/flex-native-cell.md)。

### 5. 材料所有权

#### 整模

`F/TendrilCut::TendrilCut.debit` 检查无待付、来源加载、路径及授权，捕获货物，发破坏事件，重验现场。随后依次执行 `F/TendrilJournal::TendrilJournal.prepare` → `F/BlockCargo::BlockCargo.remove` → `F/GrowthChunk::GrowthChunk.confirm` 回读空气 → journal.commit。触手常量 TICKS=2400、POINTS=64、CUTS=256、RANGE=128，分别约束许可时长、扫掠点、许可内移除数和距离。

- `F/StageSupply::StageSupply.accept` 读取同一场景的 pending，校验唯一 ID、来源距离和扣格证据。先持久化新 ID 与在途记录，再由本层调用 `TendrilCut.ack`。已收但未确认仅补 ack。`receive` 返回 false 不能销毁收据。存盘不明时停止并保留现场。
- `F/StageSupply::StageSupply.balance` 约束 **已收唯一 ID 数 = 在途数 + 托管手持数 + 仓内数 + 已确认放回数**，且 `reserve.packed()==0`。Format=1。hands ≤1024，flights ≤8192，首次来源距离 ≤8192。ID 页见 `F/StageSupplyIds::StageSupplyIds.PAGE` =4096、PAGES=1024。不能凭工坊支持 NBT 就放宽整模的材料域。
- `F/StageSupply::StageSupply.tick` 同一服务端刻去重，无在途则不推进 clock。每 100 有效刻或发生入仓变更时保存。`F/FlowPath::FlowPath.position` 用种子低两位选 4 条轨道，半径为 `r × (1+0.12×band)`，`F/StormWork::StormWork.radius` 给出 `r=3000/divisor`。有效半径 12–4096。年龄达到 `ingress + 400` 才按状态入仓。不能按墙钟、停机时间或出生后固定 400 刻结算。
- `F/FlowBroadcast::FlowBroadcast.publish` 以运动包围盒为准，加入/保留距离 96/112，基线间隔 100。`F/FlowPacket::FlowPacket.LIMIT` 为 8192。包传运动增量，不传物品内容。`F/FlowReplica::FlowReplica.accept` 验序号及基线，TIMEOUT=12，`draw` 与 `hit` 共用显示点。最终以服务器 `StageSupply.tryMeleeKnockdown`（及 `RingKnockdown`）重算为准。
- 按 ADR-012，`F/CarryNet` 与 `F/CarryOverlay` 已退役环流（`StageSupply`）的新空手抓取（仅保留工程臂 `FlexRig` 拦截与旧存档已托管手牌的 `StageSupply.place` 排空放回）。环流方块改由玩家近战（`F/FlexInput` → `F/RingKnockdownPacket` → `StageSupply.tryMeleeKnockdown`）、服务端投射物扫掠（`StageSupply.sweepProjectiles`）与爆炸冲击波（`ExplosionEvent.Detonate` → `StageSupply.knockdownExplosion`）击落为真实实体，并附带 `witherstorm_knockdown_protect_until` 防牵引重吸标签（由 `F/StormDraft::StormDraft.candidate` 拦截）。整档一起备份场景、实际区块、`data/witherstorm_tendril/` 和 `data/witherstorm_stage_supply/<UUID>/`，详见 [存档协议](archive/reports/flex-stage-supply.md)。

#### 工程臂

- `F/GrowthLedger::GrowthLedger.recover` 按 PREPARED、HELD、INSTALLING 等阶段恢复材料转移。与整模分账。`F/BlockCargo::BlockCargo.capture`、`matches`、`verifyStored` 限制可支持的状态、方块实体和组件。不能接受客户端自报 NBT。
- `F/GrowthLedger::GrowthLedger.heal` 只接受 `F/BeamExcavation::BeamExcavation.delivered` 确认的实际到货。经 `F/TissueRepair::TissueRepair.install`、区块回读、`F/TissueBook::TissueBook.assimilate` 再保存账本。该顺序不保证跨文件断电原子性。
- `F/WoundFront::WoundFront.inspect` 先验已登记、已损、未永久保护、目标为空。六邻面至少一面是完整、结构有效、未保护且连根的组织。普通玻璃占目标会挡住，邻面玻璃只挡该面。可生长面与玩家挖掘权分开。
- `F/TissueHarvest::TissueHarvest.destroy` 对已核实的同化组织，精准走 `BlockCargo.silk`，普通仅给一个风暴方块，不额外吐内容。现有箱子外观、状态或 NBT 相同不足以证明仍是原实例。

### 6. 动作、攻击和权限

| 入口 | 约束与执行边界 |
|---|---|
| `F/StormConfig::StormConfig.register`、`F/StormPolicy::StormPolicy.allows` | `/flex storm spawn` 可委托配置，`/stormconfig` 只管理所属风暴。默认 MONSTERS，另有 ALL、NONE；半径 8–96，默认 96，实体类型与玩家表各最多 32 条。先拒绝异场、无效或死亡目标、创造、旁观、受托人及其 `OwnableEntity`，再依次看显式拒绝、显式允许、默认模式 |
| `F/StormHunt::StormHunt.scan`、`F/StormPatrol::StormPatrol.valid` | 候选常量 64、尝试常量 8。普通巡视期限 2400 刻，主动模式 400 刻。关注、预判、牵引、出膛与实际拆取各有授权，不能以名单匹配代替写入许可 |
| `F/motion/StormScore::StormScore.sample`、`F/motion/StormHeads::StormHeads.coordinate`、`F/motion/StormAim::StormAim.solve` | 共享时钟，头部协调和动作解算各有边界。肩部 `jointLimit` 对索引 0 返回 24.4，其余 23.25，限制组合转角。锁定求解另取 `F/motion/StormReach` 的 YAW=18、PITCH=12。不能混作单一轴上下限 |
| `F/StormBeam::StormBeam.update`、`F/StormDraft::StormDraft.tick`、`F/StormLift::StormLift` | 显示光锥、拉动物体、取走方块为不同路径。光线查询 `F/StormRay::StormRay.MAX` 为 6144，显示 `F/StormLightShape::StormLightShape.REACH` 为 5200。牵引场 RADIUS=24、RANGE=192、LIMIT=48；表面拆取半径仅 1–3，单层计划最多 `1+2r(r+1)` 格 |
| `F/StormVolley::StormVolley.tick` → `F/StormShot::StormShot.tick` | 飞行上限 24 步、速度 16、半径 8。场景 epoch、会话、当前授权、保护或时间不连续均须复核。`F/StormShotSweep::StormShotSweep.scan` 与 `F/StormShotMotion::StormShotMotion.review` 查首碰，UNKNOWN 取消。无损演练与授权地形爆破分别核验 |
| `F/StormShotWard::StormShotWard.live`、`F/StormImpact::StormImpact.apply` | 发射、途中换绑、共乘或受托人进入危险区均要检查。地形爆破 POWER=10、LIMIT=12、REACH=22，三者分别用于爆炸强度、可改格半径和安全复核。事件内的投射物上下文不代表风暴拥有生命实体 |
| `F/StormClamp::StormClamp.advance`、`F/motion/StormBite::StormBite.constrain`、`F/StormWork::StormWork.pinch` | 夹咬仅认授权的 1–32 格竖柱，首挡决定止点。旁柱、半砖、横梁可挡住，不能因此取得旁物的扣格权。触手末端另查 `F/StormContact::StormContact.paths` 和扫掠首碰 |

### 7. 客户端表皮和光影

- `F/StormView::StormView.receive` 接受场景，`bake`/模型准备走资源与姿态绑定，`render` 按渲染阶段分流。默认 `-Dwitherstorm.detail=STANDARD`，实验逐格用 `EXACT`。显示精度不能改命中格、接触范围和服务器权限。
- `F/skin/ExactPages::ExactPages.build` 按 SIZE=64 分页；`F/StormExactData` 按同组、LIMIT=32768 面组织批次，WORDS=7。`F/StormExactRenderer::StormExactRenderer.draw` 和 `F/StormScarView::StormScarView.render` 需同时处理删去原面与补露出面。静态 [44,712,048 个单位面](rendering/flex-storm-exact.md) 不能直接当每帧提交量。`F/StormExactPause::StormExactPause.LIFETIME` 为 30 秒，资源重载、不同来源与不同缺口须另验。
- `F/StormPipeline::StormPipeline.shadowCasting`、`receiving`、`bulk` 分别探测影子、受光和批量接口。联查 `F/StormShadow::StormShadow.render`、`F/StormBodyCompat::StormBodyCompat.draw`。原版、Sodium、Iris 关包、Iris 开包分测，不能用加载到模组类替代有效包或正确影子证据。
- `F/StormDepth::StormDepth.project` 处理远距深度；`F/StormMaterialPass::StormMaterialPass.draw`、`F/StormShotView::StormShotView.mouth`、`F/StormLightView::StormLightView.render` 与主体的遮挡要同机位复核。`F/FlowRenderer::FlowRenderer.render` 有自己独立的实体材质和视锥路径，主体可见不保证材料可见。

### 8. 隐蔽耦合速查

| 改 A | 必查 B | 最小反例 |
|---|---|---|
| 原稿、调色板、盒边界、绑定 | 21 组编号与父子接面、`StormColumn`、眼路、牙列、旧存档的生成版本 | 盒边界相切、同一接面两侧角点、已挖空气重开 |
| 根姿、头部、颌骨或待机时钟 | `StormFrame.project`、`StormFrame.eye`、`StormContact`、`StormAim`、渲染与阴影姿态 | 大角度侧头、肩部、交叉光束、闭口齿距、攻击中途撤销 |
| `StormSupport` 追帧或 `StormJoin` | `StormFloor` 实际脚点、`StormFootPhase`、原版移动校验、`Watch.next` 和旧片撤销 | 连续、重复、缺一刻、原格改版、脚点加高 0.001 |
| 票据、工坊或近身窗口 | 原格激活与卸载、支撑重叠、会话身份、菜单存活、撤票 | 列仍在加载、玩家换维、切片切换时容器换实例 |
| 任意方块写入 | `AuthoredSection`、`StormSupport.invalidate`、`StormScars`、`StormEyeLedger`、真实容器和事件回滚 | 同刻写后撤销、玻璃占位、非空气换材、重开后同一格 |
| 授权或名单 | `StormStage.revokeUnsafe`、`StormShotWard`、`StormDraft`、`StormWork.canDebit` 与实际作用点 | 旧目标变受托人、与受托人同乘、掩体挡住自身、第三方爆炸 |
| 材料状态或落点 | journal、ID 页、守恒式、`FlowPacket`、`FlowReplica`、`CarryNet` 与 `CargoPlacement` | 已存未 ack、冷区、重复请求、事件换块、两人抢同一份 |
| 剔除、材质、着色器、视距 | 远近投影、深度恢复、洞壁补面、近墙、包内投影和重载缓存 | 同一缺口两侧、牙缝、墙后弹体、停播重入和热重载 |
| 构建配置或网络协议 | `build.gradle`、`gradle/sable-lab.gradle`、`tools/verify_flex.py`、普通 JAR 与测试 JAR 的类边界 | 无客户端类的专用服、旧协议、错误模板、意外打入演示工具 |

## 长期设计与验收

**已采纳，分阶段实现。** 本文是下一代原型的设计依据。[长期路线图](../ROADMAP.md)记录交付状态。[决策记录](decisions/0002-unified-volume.md)说明修改原因、可选约束和反例。决策 001 里“玩家建造后自动形成刚性区域”的规则已撤销。

**默认行为**　玩家在弯曲处盖房、挖隧道或装机器后，外壁、内壁、机器、楼梯与空气坐标继续随同一套映射弯曲。任何玩家建筑都不会仅因所有者、方块类型、库存或占地范围而把局部锁直。

Minecraft Java 1.21.1 · NeoForge 21.1.269 · Sable 2.0.7 · Java 21

将每个完整结构的真实方块放在一个连续、稳定的原版网格里。所有结构共用一个专用空白维度，各自占用互相隔离的区域。主世界里的移动、骨骼、表皮、碰撞和交互，全部从这份数据推导。**物理分段不切断方块邻接，弯曲不搬运方块。** 不注册身体实体，不让实体持有身体或机器库存。普通 0.3.0 仍保留原来的双 Plot 试验台。

[实验及接口依据](archive/legacy/architecture-probes.md) · [运行记录](archive/logs/architecture-results.txt) · [旧架构](archive/legacy/block-rig.md)

### 当前整模和早期试验怎样对应

上面描述的是统一地址的目标。当前的[原稿维度](archive/reports/flex-original-world.md)按需生成一个原稿，主世界只允许一座活动整模。早期工程臂的工坊存档与这份原稿相互独立。下文涉及 Sable 代理、控制段数和约束的试验以工程臂为准。3,000 格原稿由自研姿态、[空间查询](archive/reports/flex-storm-spatial.md)和[局部接触](archive/reports/flex-storm-ride.md)驱动，未把整个身体切成 Sable Plot。

1. **世界与玩家。** 玩家和主世界访客保留原维度、UUID 与库存。按已确认的姿态和原格检查附近真实表面。跨接触区不能强制换维或制造替身。原格维度的居民可以在当地运行原版 AI。将一个实体的行为呈现给另一侧、反查同一对象和使用方块仍需独立验收。见[村民及农田对照](archive/reports/flex-mobile-authority.md)。
2. **图形与交互。** [逐格绘制](rendering/flex-exact-renderer.md)可用原稿和编辑记录生成整座结构的可见几何。主世界射线、站立、菜单和 AI 仍各自需要服务端核验。看见模型不意味着真实区块已激活。按需查询不能全局替换原版 `getBlockState`，也不能把缺失资料当成空气。
3. **行为与归属。** [单座风暴的委托](guides/storm-management.md)授予配置权。主动索敌、无损排练、[实际弹道](archive/reports/flex-discharge.md)、合法破坏与材料交付逐项判断。只有真实方块变更才产生[局部损伤](decisions/0009-local-damage.md)。按[决策 011](decisions/0011-storm-protection.md)，风暴不能锁定或伤害自己与当前配对玩家。正常承托保留。不要引入全身生命实体或逐模组攻击适配。
4. **区块与更新。** 按[近身加载成本](archive/reports/flex-chunk-cost.md)区分脚下读窗口、真正加载的完整列、会运行的实体与方块、外围持有者。按原格而非主世界投影去重。已加载不代表可以修改。多人使用同一原格时，按最后一个有效使用者释放引用。

### 1. 用一台贯穿全身的机器检验设计

玩家在活动臂表面装拉杆，信号穿过两处弯曲区进入体内。室内箱子通过数个漏斗接收物品。玩家后来在侧面挖了一扇门。

- 拉杆到箱子的每格都保留自己的逻辑坐标。四个中继器依旧按原版时序更新。两处转弯只改变世界里看到和碰到的位置。完全不需要让红石发现相隔很远的第二个 Plot。
- 机房、箱盖、活塞行程、门和检修通道的预留空气与活动臂一起弯。设备可以横跨多根骨骼。机关需要真实净空时检查变形后的空间，危险姿势减小幅度或暂停，既有格子与机器数据仍然保留。
- 门洞由真实空气格形成。删除外壁后，原面停止渲染、命中和承重，邻接格的新暴露面出现。可沿洞口命中箱子。补墙后，墙体再次挡住射线。
- 两条触手在世界里相碰只产生接触。不会自动接通红石、组成双箱或让漏斗从对方抽取。对接外部世界须通过明确的接口和接触条件。
- 连接完整时机器应能继续运转。玩家真挖掉中继器、支撑方块或箱子时，允许它按真实方块规则失效。生长保护只约束自动增生和修复。动作是否安全另行检查。[决策 003](decisions/0003-wound-lining.md)区分玩家工程与组织损伤。主动挖掉的本体组织也可自愈，普通玻璃能阻挡覆盖面的修复。

这里的“纯方块”指每个可建造、可破坏、可交互的格子都有真实的方块数据。逻辑格保持单位立方体，投影到主世界后允许改变形状。若每个立方体永远保持刚性且相邻整张面紧贴，三个不共线的共面顶点就会锁死两者的相对姿势，无法自由弯折。

### 2. 为什么选择这个存储位置

| 选择 | 对连续机器的影响 | 决策 |
| --- | --- | --- |
| 每节一个 Sable SubLevel | 同段天然可用，跨段原版邻接失效。锁直也不合并地址 | 保留为物理和客户端对照 |
| 每块一个独立刚体和 Plot | 可独立运动，原本相邻的每一对方块都可能成为接缝 | 不作为全身架构 |
| 一个 Sable Plot 加独立构件 | 能保留邻接，但宿主仍有一套整体姿态。未发现成套的分区渲染、碰撞及交互替换接口 | 不依赖未验证的宿主剔除能力 |
| 主世界远处保留连续方块 | 实测机器能运行。交互仍需改造。占用主世界，需处理探索、地形、其他模组和结构之间的干扰 | 实验对照 |
| 专用空白 ServerLevel 内的连续区域 | 可用真实区块、方块实体和计划刻。必须自行处理玩家与异维度世界上下文 | **主方案** |
| 自建数组模拟方块世界 | 需要重写或模拟区块、邻居通知、能力、存档与第三方机器逻辑 | 数组只做索引和缓存 |

专用维度的价值是隔离和可分配的连续空间。它不会自动解决异维度交互。选择一个共享维度可避免每个结构动态注册一个维度。早期实验键 `witherstorm:grid_probe` 仅作对照。[柔性原型](guides/flex.md) 使用独立键 `witherstorm:workshop`。

### 3. 数据和坐标由谁负责

```mermaid
flowchart TD
    subgraph logic["专用维度"]
        chunks["连续区块 · 方块与唯一库存"] --> shape["形状、质量与邻接变更"]
    end
    registry["结构登记表 · UUID 与逻辑区原点"] --> control["骨骼目标"]
    shape --> control
    control --> pose["Sable 求解与姿势安全检查"]
    pose --> mapping["统一形变 · 带版本的格与局部面"]
    shape --> mapping
    subgraph world["主世界"]
        view["客户端绘制与预选"]
        support["玩家支撑与碰撞"]
        verify["服务端复核命中、权限与距离"]
        player["玩家操作"] --> verify
    end
    mapping --> view
    mapping --> support
    mapping --> verify
    registry --> verify
    verify -->|"校验通过后写回一次"| chunks
```

| 对象 | 持久数据 | 运行时职责 |
| --- | --- | --- |
| 逻辑区块 | 唯一的 BlockState、BlockEntity、流体和计划刻 | 执行原版邻居更新、红石、容器和机器逻辑 |
| 服务端结构登记表 | UUID、逻辑区原点和边界、目标世界、锚点、连接、禁生长格和预留空气、材料账、变更版本 | 由 SavedData 管理状态、调度、加载和恢复。不再另存整份库存 |
| 运动图 | 骨骼编号、连接和局部坐标、健康姿势和目标 | 运行期重建 Sable 句柄。物理引擎的临时 ID 不能用作存档身份 |
| 几何与索引 | 可从方块和姿势重建 | 维护统一的空间映射、表面来源、碰撞和空间索引 |
| 客户端视图 | 无独立存档 | 只读区块片段、允许公开的方块实体显示数据、骨骼姿势和插值 |

稳定地址为 `(结构 UUID, 局部整数格 b)`。实际读写坐标为专用维度的 `O + b`。相邻格永远是 `b + 方向`。作用在格内一点 u 上的世界映射为 `F(t, b + u)`。同一台机器跨物理分区不会更换逻辑地址。拆掉再放同类方块时，交互还需检查格子版本和原方块实体身份。

结构初建时为躯干、各个分支、未来扩张和隔离带预留互不覆盖的静止姿态空间。运动段的分配可以改变，已承诺的逻辑地址不可随便改。预留空间用尽、到达维度高度限制或与另一逻辑区冲突时停止扩张。禁止静默平移已有机器。第一阶段不支持无限长大、动态更换维度高度或自动迁移未知模组存档。

### 4. 运动和连续表面

#### 物理求解

Sable 提供第一版骨骼的刚体、关节、速度和受力。每个物理代理只承载一段的质量和运动状态，不复制真实方块，不拥有容器。服务器按结构目标控制骨骼，关节约束骨骼之间的相对运动。按曲率、运动和接触精度分配控制点，精细末端按需加密。控制点不拥有某一台机器。可用逆向运动学求抓取目标，再由碰撞和力上限限制。没有接触验证就不能判定已经抓住物体。

代理盒的轮廓不能当成机舱或触手的最终占据体积。裸盒无法表达门洞、挖空、楼梯和薄板。必须避免重复施力和空腔里的隐形障碍。首选将粗代理留在确定的实心材料内，空洞变化时同步重建，按材料只计算一次质量。代理与地形、其他刚体之间原生接触能否按需过滤还需要验证。若无法避免错误接触，就缩小或撤销对应代理，改用受约束的运动学骨架，禁止用实心盒封掉可进入的洞。独立的 Sable 适配层可以更换，存档地址和机器逻辑保持不变。

#### 全体积几何映射

1. **统一映射**　材料、玩家方块、空气、流体占位及内部空间都使用同一时刻的 `F(t, p)`。相同局部点只允许一个世界位置。方块处于哪个控制段、谁放下它，以及是否带方块实体都不能选择另一套姿势。刚体只给出姿势约束。若一次运动恰好是刚体平移或旋转，统一映射自然退化为该变换。
2. **共享几何**　基准实现把每格按一致的体对角线剖为六个四面体，全局整数顶点共用索引。用变形后的四面体作分片仿射映射。相邻格公共面必须选同一对角线。外壁、内壁、楼板、孔洞边缘以及跨区块的格共享边界。空气参与定位，不增加质量或碰撞。半砖、梯子、箱盖等形状在原格内按四面体裁切后再映射，分别保留可见面、选取形状、碰撞形状的原版差异。未支持的形状应明确标注，不能默默锁直。
3. **变形约束**要求每个四面体保持正向，限制最大拉伸和压缩，并检查远处区段的自交、地形扫掠、玩家夹伤及插值中途翻转。试验先用 0.8 到 1.2 的主伸长倍率。局部体积为正不代表全局不相交。若不满足，分散转角、回退或停在最后有效姿势。
4. **外观**允许材质覆盖和小幅装饰，几何仍须引用真实格及局部面。挖掉支撑格立即使其表面失效。不能用视觉补片掩盖物理裂缝，也不能让一张装饰面挡住可见的真实入口。
5. **性能**按区段构建包围盒树，仅在活动、接触、可见或被查询的区域细化。只重建变更格和相关邻面，姿势变化只更新受影响节点。每格都有可追溯地址，不要求每格都常驻一个物理体或每刻跑六个独立求解器。

离线测得 5×5 截面弯 18°，若只有 3 格承担弯曲，局部倍率约为 0.736 到 1.264。分到 5 格后约为 0.841 到 1.159。弯 90° 时，3 格会出现局部翻转，20 格在这个理想模型里刚好满足试验预算。粗触手的转弯半径必须更大。以上只验证静态几何，没有验证动态接触或实际帧率。

#### 机器、预留空气与约束

| 机制 | 依据 | 可以改变 | 不得改变 |
| --- | --- | --- | --- |
| 逻辑邻接 | 稳定格地址和原版更新 | 玩家建拆、机器正常运行造成的状态 | 不能因姿势变化重排逻辑格 |
| 禁止自动增生 | 玩家建筑、原生空腔、玻璃衬里、库存、箱盖和活塞预留空间 | 自动吸附与修复的候选位置 | 不能改变骨骼权重、冻结姿态或阻止合法施工 |
| 几何安全 | 翻转、自交、夹人、活动部件扫掠或净空不足 | 缩小、重规划或中止这一动作 | 不能通过填洞、移动机器或复制库存消除冲突 |
| 特殊设备显式约束 | 仅限经验证确需保形的设备，后续可选 | 设备声明的最小局部几何范围 | 默认关闭，不自动扩展至玩家房间、整截触手或逻辑网格 |

玩家可以在已经弯曲的位置施工。先在当前投影上选中原面，再对相邻逻辑格校验占用、权限和可达空间。不得为施工把结构先拉直。玩家安装设备会改变真实质量和占据体积，可能影响动力学结果。验证是否错误固化时必须固定输入姿势，并将真实受力差异与几何规则分开测试。

复杂模组设备可暂缓适配，未知设备周围可保守停止自动增生。没有验证过的机器不得宣称支持。只有确实依赖绝对直线、刚性行程等物理约束的个案，才考虑单独、可撤销的约束。首版不实现该例外。

### 5. 主世界里的操作如何回到真实格

| 操作 | 服务端责任 | 失败处理 |
| --- | --- | --- |
| 准星与挖掘 | 比较地形、实体和投影的最近有效命中。按世界距离对变形后的选取面求最近交点，用重心坐标还原逻辑格、原面和落点。共享边按确定性规则裁决，反解歧义时拒绝 | 后面的格不能穿墙被选中。目标改变、已断裂或版本过期时停止并重算 |
| 放置 | 按原面选择相邻逻辑格，转换局部朝向，校验物品、可替换性、权限、射程和投影空间占用。只在逻辑网格完成一次放置和扣料 | 不可将失败的点击继续投递到背景地形或另一次扣料 |
| 箱子与机器界面 | 绑定观察世界、结构、格、原容器和玩家。对原库存开菜单，按当前投影位置持续验证可用性，按规则同步内容 | 离开范围、容器替换、结构卸载或权限丢失就关闭。不得全局取消距离检查 |
| 行走与梯子 | 对真实变形占据体做移动碰撞。记录脚下局部支撑点，用前后姿势差带动玩家，换段时只补偿一次。梯子按局部面识别 | 跳起、挖空脚底或失去支撑应释放。重力仍沿主世界方向 |
| 掉落、实体和声光 | 明确归属世界。物品从出口或破坏点映射到主世界一次。压力板、推人、粒子、音效和召唤等需要专用上下文 | 未适配功能不得在两个世界重复生成、误吞物品或显示虚假成功 |

机器内部可以直接使用真实 BlockEntity 和邻居查询。涉及玩家、环境或实体的行为没有同样保证。基于玩家当前维度计算位置的物品、第三方菜单、自带网络包、传送、天气、矿物与群系条件都有额外适配成本。比如凋灵造型在同一逻辑网格上可以按普通结构检查，但生成位置、实体归属、音效和材料消费仍须验证。旧的专项召唤试验不能证明新架构已经打通这些环节。

### 6. 生长、破坏与恢复

- **伸展**先展开已经卷曲的长度，再在形变预算内小幅伸缩。需要长期增材时只向未被保护且有逻辑空间的自由末端或表面添加。禁止在一台机器中间插入截面。
- **吸附**第一阶段只接收白名单普通方块，先排除含库存或未知附加数据的方块。检查来源、目标、占用和所有权。记录操作编号与来源、目标的前置状态，按保留、扣除、写入、确认分阶段处理。多维度存盘不是原子事务。重启后按日志和两端现状核对，有歧义就隔离并停止重试。
- **破坏**真实删格，邻居更新照常发生。使相关形状、命中、支撑、质量和连接缓存失效。检查剩余承重连通分量。断开的区段停止原关节驱动，不再从已失效的边传递抓力或物品。
- **断裂**初版保留各部分原逻辑地址，冻结不安全的独立迁移，禁止向其他部分重新搭接。物理上远离不保证逻辑上所有远距离模组关系都已解除。独立长期漂移、任意机器迁移及自动合并需另做所有权和存档验证。
- **加载**按结构和活动范围持有带所有者的区块票，等相关区块真正可更新再启用。休眠时保存最近有效状态、关闭交互并释放票。恢复时先读真实区块，检查版本和未完成操作，再创建新物理句柄。物理句柄失效时保留机器，绝不按初始模板重造库存。

### 7. 服务器与客户端同步

客户端只发送输入意图、目标线索和最近看见的版本。服务器复核并提交一次。姿态与方块变更使用匹配的结构 ID、拓扑版本、区块版本和服务端刻号。跨维度事件按逻辑刻处理，明确可能的一刻延迟。客户端按可见范围接收姿势、方块片段及增量。缺少前置版本则请求重同步。不要把每个容器的完整数据广播给所有旁观者。

### 8. 实施与验收

进度和任务顺序统一记录在[长期路线图](../ROADMAP.md)。现有刚体试验只提供对照。新增的[全体积房间实验](archive/legacy/architecture-probes.md#room)检查同一套映射是否覆盖内外空间、六格示意机器能否随动弯曲、挖洞和补墙是否改变双向命中。它没有模拟原版机器运行或真实玩家碰撞。

交付时必须把几何、原版机器、主世界交互和玩家支撑放到同一次运行中验证。受限版本仍可用于对照，但不得把整舱刚性旋转、跨段专用端口或只改表皮当成全体积实现。
