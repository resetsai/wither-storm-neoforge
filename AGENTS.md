# 开发交接

适用于整个仓库。文档及交接用中文。保留 Java API、路径、标识符和指令的原始写法。

## 接手顺序

1. 用 `git status --short --branch`、`git log -3 --oneline` 和 `git remote -v` 核对现场。保留已有未提交工作。远程失效时保留本地提交，先核实仓库身份，不能凭 NeoForge 版本相同就改投其他项目。
2. 读 [README](README.md) 确认可玩范围，读 [ROADMAP](ROADMAP.md) 顶部确定当前任务。按 Issue 或用户要求限定工作范围。没有另行指定时，接手路线图中首个符合依赖的未完成项。
3. 读[架构](docs/architecture.md)、[决策 002](docs/decisions/0002-unified-volume.md)和[实验记录](docs/architecture-probes.md)，找到对应实现与失败对照。旧版双 Plot 和跨段端口仅作比较。遇到旧说明冲突时按当前决策开发。
4. 先写可复现的失败条件或对照，再修改代码。保留一个可独立验证的提交范围。不要把已有开发实验表述成玩家功能。
5. 质量细节、主人偏好、代码与测试风格、任务模板和审查清单见[质量手册](docs/process/codex-quality-playbook.md)、[任务提示模板](docs/process/task-prompt-template.md)和[审查清单](docs/process/review-checklist.md)。开发线是单分支 `main`，当前进度以 `main` 为准。每项工作从 `main` 开短命功能分支，用 PR 合入 `main`，合并后删除功能分支。主人用口语纠正时，先抽出约束；被否定或撤回的方案立即停用。
6. 再读[接手清单](docs/process/takeover-inventory.md)、[会话交接协议](docs/process/session-handover.md)、[最近一次交接](docs/process/handover-latest.md)和[待用户拍板的问题](docs/process/open-questions.md)。交接笔记与当前 git 不一致时，以 git 为准并先停。

## 质量硬规则

- 一次只做一件可独立回退的事。提交说明用中文短句，带 Issue 或路线图编号，范围不超过证据。
- 修复走 `WoundFront`、组织账本、[决策 003](docs/decisions/0003-wound-lining.md) 和[决策 004](docs/decisions/0004-assimilation.md)。禁止绕过伤口判定、玻璃衬里、组织账本或同化外观。
- 写入方块后核对快照、事件、复查和回滚。禁止只靠一次比较就宣布成功并扣账。
- 把离线校验、构建、GameTest、客户端和专用服分开记录。全量通过数以当次 `All N required tests passed` 为准。专项子集必须标明。失败场次入库。
- 文档、路线图和 README 中的当前数字必须对应当前树。部分完成的条目保持空框。只有整条验收满足才勾选。
- 不把开发实验、夹具结果或软件渲染写成玩家功能、全尺寸验收或目标显卡结论。
- 完成定义：失败条件已复现或对照已保留；相关检查已跑；文档与证据同步；未验证项已写出；回退方式已写出。
- 每次提交前至少执行 `git diff --check`。柔性玩法或测试有改动时，再跑柔性构建和 `./gradlew -Pflex -PsableLab runGameTestServer`。文档-only 改动核对相对链接和文中数字。
- 交接写明：分支和提交、已验证范围、未验证范围、已知失败或反例、回退方式、下一项及其依赖。
- 回答“能不能做 / 现在怎样工作”时，先给当前结论，再分开已验证、未验证和做不到的部分。不把理论角度、夹具结果或计划写成已经交付的能力。
- 提交前的完整命令顺序以质量手册第 6 节为准，并与当前 `.github/workflows/build.yml` 一致。
- 接手清单中的核心文件和 `docs/decisions/` 变更决策规则时，必须追加新的决策记录。只改实现、不改规则时，在 PR 里写明未改规则。
- 遇到需要拍板的设计问题，写入 [待用户拍板的问题](docs/process/open-questions.md) 并在报告中提出，不擅自定。用户拍板后按惯例写成 `docs/decisions/` 下的编号决策记录。
- 增删或改名 GameTest 时，同一提交更新 `docs/process/gametest-baseline.txt`。
- 一次提交保持可独立回退。玩法提交说明带 Issue 号。结束前按会话交接协议更新最近一次交接。

## 当前产品范围

主线是[创造模式的本体行为](docs/creative-body.md)。按路线图 M6 的验收先后推进。保留已可用的方块交互和旧档，不扩展生存流程、剧情关卡或外围内容。视觉优先采用原版方块，缺少相应功能或表现时才添加与新版原版风格相容的原创方块。日常开发与游戏内验收使用[建筑会话交付的整模原稿](models/storm-v1/README.md)，基准为建筑分支的 `65c11af`。变更建筑源保持独立提交，保留原始状态、分组、接面和路标。吸来的材料按[决策 004](docs/decisions/0004-assimilation.md)保留真实原物并显示为完整风暴方块。只对同化材料使用特殊采集规则。

## 整模优先

- **接手入口。** 在[草稿 PR #5](https://github.com/resetsai/wither-storm-neoforge/pull/5)跟踪集成。在[主世界交互 #7](https://github.com/resetsai/wither-storm-neoforge/issues/7)按 M6.5b 记录原格、碰撞、建造、菜单和 AI 的独立证据。玩家和普通访客留在主世界，用通用接口处理原版及模组实体。不得靠复制库存、强制换维、切换替身或按生物注册名写特例来通过验收。先读[原格居民与访客对照](docs/flex-mobile-authority.md)和[运动支撑](docs/flex-storm-ride.md)。

- 遵守[决策 009](docs/decisions/0009-local-damage.md)。不设全身生命实体、总血条或攻击靶子，不按怪物模组定制适配。不把命中、投射物经过或挥剑转换为破坏。只在遵守原版游戏模式、持物 `canAttackBlock`、方块与事件规则并已授权实际改变原格后记局部缺口。创造模式持钻石剑不能挖海晶灯。修补另排队，保留玻璃、机器和原始身份。主世界实体删除或只查原生地形可能错过运动表面，不得宣传无敌。当前管理命令的原格窗口不代表全体积已可正常采掘。
- **视觉范围。** 按[决策 010](docs/decisions/0010-pack-lighting.md)，开包时验证真实投影、包内受光和牵引光局部补光，关包时不改原版世界受光。始终不改天空、雾、天气或用户配置。Sodium 和 Iris 按 Minecraft 1.21.1 已发布的最新可兼容组合做开包、关包、原版路径和近端遮挡回归，记录具体版本、包、分辨率与耗时。不能依靠允许未知着色器、关闭光影或绑定私有实现来通过。
- 先读[原稿绑定决策](docs/decisions/0007-authored-model.md)。修改运动、外形、交互和性能默认使用这份完整 3,000 格原稿。44 格单臂和双臂机房只作为可复现的回归夹具。
- 使用 `python3 -B tools/bind_storm.py` 检查源码、体积文件和绑定的对应关系。新版原稿先做[完整接面审计](docs/flex-storm-volume.md)，再更新绑定。不要重置用户的美术分支或原地改写交接。
- 遵守[决策 008](docs/decisions/0008-motion-and-reach.md)。全部触手从根部带动，待机错开且不穿插。允许攻击可达域重叠和共享目标。不得把待机通道当作攻击禁区。任务分配、动态避碰和实际碰撞响应留给后续算法。
- 触手默认有独立的待机和余摆。任务接管前后检查位置、速度、目标接触与障碍。远景采样、显示比例、真实方块维度、实际授权攻击和客户端实录分别记录。不得把缩比画面写成全尺寸物理验收。

## 必须保持的设计

- **索敌与管理。** 遵守[攻击名单和授权约定](docs/storm-targeting.md)。管理员生成时可指定该风暴的管理玩家，非 OP 也可配置这一座风暴。默认主动目标为怪物。创造玩家、旁观者、指定玩家本人及其宠物始终排除。其余活着的 `LivingEntity` 经名单筛选后按动静、接近程度、威胁和刚挣脱的经历选择。不要把测试授权、主动索敌和物理接触合并。按[能力范围](docs/storm-abilities.md)优先本体动作和攻击，暂缓巨颌吞入、凋零病和护符追踪。
- **禁止自伤和伤害配对玩家。** 遵守[决策 011](docs/decisions/0011-storm-protection.md)。所有部位都不能瞄准风暴自身或当前管理玩家。旧位置、掩体、邻头协攻和显式名单不得绕过。发力、首碰、爆破、施加冲量和写入方块前按实际风暴与当前关系复核。用换绑、共乘及另一来源的伤害作对照，不给玩家全局免疫。
- **完整体出场，持续吸引。** [决策 005](docs/decisions/0005-full-size-intake.md)要求修补、环流和吞噬并行。吞入余料保留原始状态与适用 NBT。环流远景用 A 宽带、近身 D 断带、地面 C 涡流。所有能辨认的大块都有唯一真实来源，远景同样遵守。[决策 006](docs/decisions/0006-interception.md)要求空手右键拦截后可以带走和放回，原状态与 NBT 在同化前保持。普通物品受气流影响但不作修补材料。
- **真身体伤口账本。** 遵守[决策 012](docs/decisions/0012-sparse-wound-ledger.md)。原稿基线加稀疏例外，不逐格登记全身。未加载或未知既不当成空气，也不标成已补好。
- **无人在场时不落格。** 遵守[决策 013](docs/decisions/0013-unattended-intake.md)。没人在线或没有合格管理员时继续吸引并入仓，伤口留着。不伪造假玩家去做修补检查。

- **身体由实际方块构成。** 不用控制实体、展示实体或每格实体充当身体，不建立第二份可操作库存。结构登记表保存索引、运动和恢复信息。
- **整座结构共享连续逻辑网格。** 下一代每个结构占共享空白维度中的独立区域。服务端按结构 UUID 和局部整数格找到真实方块。物理段可变，机器地址和邻居关系不因弯曲而变。
- **全体积一起变形。** 内外壁、空气、玩家建筑和设备都走同一映射。禁止依据玩家归属、容器类型或施工行为自动锁直。保护格只约束自动增生，不能阻止玩家挖掘。禁止向机器中间插层。普通增生不能封住通道。按[决策 003](docs/decisions/0003-wound-lining.md)，玩家挖开的本体组织可由真实材料逐面修复，玻璃衬里能阻断修复，设备、原生空气与显式预留保持受保护。
- **几何与交互可追溯。** 渲染、选取、碰撞和支撑共享来源格和姿态版本。保持各自原版形状的差异。服务端检查遮挡、射程、权限、失效目标和重复提交。不要全局关闭菜单距离检查。一个操作只变更一次库存或掉落。
- **按实测声明能力。** Sable 用于工程臂的运动代理和约束。原稿整模使用自研姿态与局部接触。分别验收玩家支撑、反向选取、菜单、AI 和跨维度事件。20% 是静态试验的暂定形变预算。不能把测试里的角度写成所有形状的安全范围。

## 工程边界

| 位置 | 用途 |
| --- | --- |
| [src/main](src/main) | 默认 0.3.0 双 Plot 试验台。不要让未完成的验证场景进普通存档。 |
| [src/flex](src/flex) 与 [src/flexTests](src/flexTests) | 新开发启用 `-Pflex`。加 `-PsableLab` 才编译柔性测试。参阅[开发指南](docs/flex.md)。 |
| [src/blockTests](src/blockTests) | 当前方块试验、GameTest 及测试维度。先看 [GridProbeTests](src/blockTests/java/io/github/resetsai/witherstorm/lab/GridProbeTests.java)。 |
| [src/sableLab](src/sableLab) | `-PsableLab` 共用的实验代码。 |
| [src/showcase](src/showcase) 与 [src/flexShowcase](src/flexShowcase) | `-Pshowcase` 自动化客户端。脚本会执行命令，只用专用测试存档。 |
| [src/heightProbe](src/heightProbe) | 仅在单独的 `-PheightProbe` 工程测试世界验证极限高度，见[操作指南](docs/flex-height-probe.md)。保持普通工坊和发行 JAR 隔离。 |
| [src/createLab](src/createLab) | [机械动力专用测试](docs/flex-create-lab.md)借助本地校验过的 Create 6.0.10，只在 `-Pflex -PsableLab -PcreateLab=绝对路径` 中运行。勿把依赖或实验类打进普通 JAR。 |
| [src/legacy](src/legacy) | `-PlegacyTendril` 历史原型。不要将实体或插层生长方案带入主线。 |
| [build.gradle](build.gradle) 与 [Sable 依赖](gradle/sable-lab.gradle) | 源集、运行模式、依赖版本与校验。依赖升级要复核 API、哈希和授权。 |
| [tools](tools) | 离线几何基准，不依赖 Minecraft。 |

## 验证与交付

用 JDK 21 和仓库的 Gradle Wrapper。按改动类型执行[贡献指南](CONTRIBUTING.md)的检查。核心命令如下。

```sh
git diff --check
python3 tools/check_flex_grid.py
python3 tools/check_flexible_room.py
python3 -B -m unittest discover -s tools -p 'test_*.py'
./gradlew build
./gradlew -Pflex verifySableRelease build
python3 -B tools/verify_flex.py --jar build/flex/libs/witherstorm-*.jar
./gradlew -PsableLab runGameTestServer
./gradlew -Pflex -PsableLab runGameTestServer
```

触及原稿时加 `python3 -B tools/bind_storm.py`。触及已入库日志时，跑对应的 `tools/check_*.py`。

- 若涉及自定义维度，复现[单人集成服务器试验](docs/architecture-probes.md)。GameTest 中的测试末地与正式自定义维度有区别。不得把专用服、集成服、真实客户端和离线脚本的结果拼成一次端到端验收。
- 触及玩家或机器的改动，至少报告静止与运动、正例与反例、重载前后的差异。涉及跨维度库存时核对总量。游戏证据附版本、命令、观测点和失败条件。做不到的项要写清范围。
- 在短命功能分支上，按可独立回退的工作单元验证、提交并及时普通推送，无需等待所有场次。明确列出本次文件，尽快在关联 Issue 或 PR 记录证据、剩余限制和 CI 状态。拒绝推送先核对远端与本地，不强制覆盖。功能分支通过指向 `main` 的 PR 合入；合并后删除该功能分支。不要直接向 `main` 堆提交，也不要 force-push `main`。
- 在 PR 或交接中写明路线图编号、改动、运行结果、未验证项、回退方式及下一项。满足验收再勾选 [ROADMAP](ROADMAP.md) 并更新顶部。改变可玩范围时更新 README，重大设计变化追加带编号的决策记录。
- 不提交测试世界、完整私人日志、凭据、缓存、第三方 JAR 或个人仓库清单。
