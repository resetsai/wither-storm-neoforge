# 单发火焰爆炸与掩体

此处只讨论受控夹具。没有更改正式爆炸、火焰、目标选择或战斗参数。实际测试在一次性 NeoForge 21.1.269 GameTestServer 上运行。每次恢复完整夹具，起点固定在前墙外侧 0.1 格，沿 Z 正方向入射，发射物用未加入世界的原版普通凋灵之首提供实体来源。直接调用一次 `level.explode(...,fire,Level.ExplosionInteraction.MOB)`。没有蓝头抗性、飞行、碰撞前伤害、二次连爆或在墙后补炸。4 只对照 TNT 的爆炸强度，事件类型与 TNT 不同。

## 实测

第二轮每类重复 5 次，共 150 发。损失按原坐标原材质在爆炸返回后实际缺少的格数统计，表中给中位数和范围。[全部逐发记录](../logs/flex-flame-results.txt)及[分组摘要](../logs/flex-flame-summary.txt)可用于复算。石壁洞口取前壁所有缺格的包围宽高，深度取任一列的最深缺格，非矩形洞的净通行宽度会更小。

| 材料计算 | 强度 | 木板屋损失 / 288 | 圆石屋损失 / 288 | 石壁损失 / 10000 | 石壁开口宽×高、最深层中位 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 原生 | 4 | 25（25–25） | 24（23–25） | 23（22–25） | 5×5、1 |
| 原生 | 6 | 37（36–40） | 25（25–25） | 25（25–25） | 5×5、1 |
| 原生 | 8 | 90（85–92） | 27（25–29） | 29（28–31） | 6×6、2 |
| 原生 | 10 | 167（158–173） | 44（37–46） | 49（47–50） | 7×7、2 |
| 原生 | 12 | 218（201–221） | 89（87–92） | 59（56–62） | 7×7、2 |
| 限定抗性试验 | 8 | 231（226–239） | 238（231–245） | 477（451–486） | 14×14、6 |
| 限定抗性试验 | 10 | 264（261–268） | 265（262–267） | 796（773–820） | 16×17、8 |
| 限定抗性试验 | 12 | 274（273–275） | 275（273–275） | 1230（1219–1260） | 19×20、9 |

原生 12 会在木屋前墙打穿 51–54 / 54 格并使顶板失去 55–63 / 81 格。圆石屋的顶板只损失 16–23 格。石壁只破两层。限定试验在相同半径下测试冲量更深入普通建筑材料的差异。仅当已允许、位于本次装填区域、状态为木板、圆石或石头且无流体、无方块实体、原始抗性不超过 6 时，将原生实体抗性结果取上限 0.6，仍调用原版的破坏许可逻辑。限定 8 已打空两种房屋正面，木屋顶板少 62–72 格、后墙少 12–24 格，圆石屋顶板少 67–76 格。木料和石料的抗性差别因上限过低而几乎消失，石壁周边还可能生成较多火焰，不能直接视作合适的平衡值。实心黑曜石换材对照两路 12 均无损。

**起火要单独验证。** 原生 12 即使临时设 `mobGriefing=false`，当 `fire=true` 时，五次木屋损失均为零，却点燃 21–27 个火方块。限定试验将是否允许破坏同时用于火焰参数，拒绝时两项均为零。两路的 `ExplosionEvent.Start` 被拦截后，均无 Detonate、无破坏、无火。夹具没有模拟领地插件、按单格授权、实体伤害或掉落保护，不能把此结果当成完整的权限实现。

## 取样口径

- 木板屋与圆石屋均为 9×9、含地板和平顶高 6，内部空高 4。两侧各有 3×2 玻璃窗，后方有 1×2 门洞。石壁、黑曜石对照均为 25×25×16。试件悬空无地基，不模拟自然山岩混层或家具。
- 试验维度为独立测试主世界，种子 0。开局 `mobGriefing=true`、`doFireTick=false`、生物爆炸掉落衰减开启。每发记录放置完成至爆炸后的差量，计量立即生成的火方块和地上物品件数，随后清理。火没有继续燃烧或蔓延。原版射线与火焰都用随机数，输出会变动。
- `start` 与 `detonate` 是实体来源过滤后的事件次数。`selected` 可能包括空气。`channel` 是自墙首格沿中心轴连续缺失的实材层数，对空心房屋只能反映前墙。`depth` 可以跨过房屋内部的空气。房屋的 `roof`、`front` 和 `rear` 各含相交边，不要累加。石壁的 roof、rear 记为 −1。分组摘要前三个布尔字段依次为允许破坏、取消事件、限定抗性。
- 限定 8 的调用中位耗时木屋 15.26 ms、圆石屋 6.06 ms、石壁 6.43 ms。限定 12 的石壁中位 13.00 ms。数字只含同步爆炸调用及权限判断，未含夹具装填、盘点、随后实体刻或网络渲染。每组仅五次，两个 CPU 逻辑核心、同机有其他负载。独立首轮一次原生石壁 4 冷样本甚至达到 698 ms，不能按热样本外推稳定吞吐量。

## 复测

脚本只允许专用 GameTestServer，必须主动打开试验属性。下面从已提交版本建立一次性临时工程，保留其临时输出，不读现有存档或客户端。先用 JDK 21 配好离线开发依赖缓存。

```bash
set -euo pipefail
tmp=$(mktemp -d)
git archive HEAD -- build.gradle settings.gradle gradle.properties gradlew gradle src \
  models/storm-v1/data tools/benchmarks/StormFlameTests.java tools/check_storm_flame.py | tar -xf - -C "$tmp"
cd "$tmp"
cp tools/benchmarks/StormFlameTests.java src/flexTests/java/io/github/resetsai/witherstorm/flex/
mkdir -p src/sableLab/resources/data/witherstorm_pyrostudy/structure
cp src/sableLab/resources/data/witherstorm/structure/joint.nbt \
  src/sableLab/resources/data/witherstorm_pyrostudy/structure/
python3 - <<'PY'
from pathlib import Path
p = Path("build.gradle")
s = p.read_text()
key = 'createLab ? "witherstorm_create_lab" : project.mod_id'
assert s.count(key) == 1
p.write_text(s.replace(key, '"witherstorm_pyrostudy"'))
PY
export JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=2 -Dwitherstorm.flameStudy=true"
./gradlew --offline -Pflex -PsableLab --max-workers=2 -x downloadAssets runGameTestServer >flame.log 2>&1
python3 tools/check_storm_flame.py flame.log
```

[试验源码](../../../tools/benchmarks/StormFlameTests.java)在正式源集之外。也可运行 `python3 tools/check_storm_flame.py docs/flex-flame-results.txt` 仅复核已归档的 150 发数据。
