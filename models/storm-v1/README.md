# 凋零风暴 · 完整体大主体

[正面](previews/front.jpg) · [斜视](previews/oblique.jpg) · [四视图](previews/ortho.jpg) · [三头](previews/heads.jpg) · [仰视](previews/underside.jpg) · [主躯末梢](previews/terminus.jpg) · [选区图](previews/groups.jpg) · [内腔剖面](previews/structure.jpg) · [入口](previews/inside.jpg) · [穹顶](previews/vault.jpg) · [核心](previews/core.jpg)

[![凋零风暴完整本体，左外臂高卷、右臂向前下探，三头在腹前展开](previews/storm.jpg)](previews/storm.jpg)

**4,336 × 3,000 × 2,942 格（X、Y、Z）**。全模共 4,293,537,655 个非空气格，使用 Minecraft Java 1.21.1 的 25 种原版方块状态。整座和 21 个选区均各自六面连通。

**恢复整座只需同目录下的两个文件** [volume.json](data/volume.json) 和 [blocks.svol.gz](data/blocks.svol.gz)。前者保存坐标、状态表、选区、连接和校验码，后者保存全部方块的压缩记录。`samples/` 是五个局部样片，已包含在整座模型中。

## 查看与定位

在新版 Chrome 或 Edge 中打开 [explore.html](explore.html)，把 `data/` 下两个文件一起拖入，保留 `.gz` 的压缩状态。页面在本地解码。可在正面、俯视、侧面之间切换，拖动滑块换层，点选方块查看坐标、完整状态和所属选区。选区菜单可定位连接处、单独显示部位。点“腹缘末端”会定位到主躯最低层。

如果浏览器限制直接打开本地页面，在本目录执行 `python3 -m http.server 8765 --bind 127.0.0.1`，再打开 `http://127.0.0.1:8765/explore.html` 并选择上述文件。

| 坐标约定 | 数值 |
| --- | --- |
| 原点 | `(0, 0, 0)`，位于主躯内部的一格黑曜石 |
| 方向 | +X 东，+Y 上，+Z 南。三头朝 +Z，从南看向北时画面左侧为西 |
| 实际占用范围，含两端 | X 为 −2176 至 2159，Y 为 −1500 至 1499，Z 为 −965 至 1976 |
| 数据包围盒 | `min = [-2176,-1500,-965]`，`max_exclusive = [2160,1500,1977]`，上界不含 |
| 整体平移 | `世界格 = 模型格 + 世界原点`。4,064 格维度的世界原点 Y 可取 **−532 至 532**，两端均可用 |
| 最高与最低 | Y = 1499 是主躯顶脊。Y = −1500 是第 4 腹臂的斜梢。`1499 - (-1500) + 1 = 3000` |

默认 384 格高的主世界无法直立放下整座模型。工程统计方块数、体积和线性索引时请用 64 位整数，例如 Java `long`，在乘法前先提升类型。非空气格总数已超出有符号 32 位整数范围。

## 造型依据

依据用户提供的《巨型本体画面复核与取样数据》和《巨型本体美术研究》，以第一季第三集引爆前的完整巨躯为主。红石镇画面补足侧向轮廓与腹下细节，第四集用于参考内腔。研究图与原始截图未打入模型。

- **躯壳与外臂**　保留宽厚、后掠的顶脊和右上缺口，从两肩到中腹分两次收窄。两条粗外臂的卷向、抬升和前伸量分别设置，左高右低。
- **三头**　采用中头张口、两侧口线倾斜的瞬间。中眼低于两侧眼的平均高度 147 格，两外眼横距 662 格，比值约 22.2%。第三集预告第 906 帧的对应画面取样为 22.3%。这是选取静态比例的参考，透视和姿态都会改变投影。
- **腹缘**　红石镇取样能分辨六个细梢。两处候选短端都受遮挡，无法确证有另一条独立肢体。完全削平时，正面两臂之间的空隙会切入腹底。定稿保留主躯的宽根，前后石片错层收拢，在 `(-43, -819, -35)` 附近以 39 × 36 格黑石底面收尾。该点归 `shell`，没有额外短臂。
- **内部**　五支护臂形成两道拱和后方回卷。四向岩廊通往中央高台，洞壁、穹顶和地层贴合主躯。桥面起步 Y = 320，向内沿踏步可达 Y = 338、356、378。外廊实底宽 60 格、厚 14 格，中央净空至少 54 × 32 格。核心占 `[-9, 9) × [378, 396) × [-9, 9)` 的 18³ 格，使用原版方块拼出图案，无可执行命令。

背部厚度、遮挡处的臂根、末梢长度和内室尺度均为本稿的美术判断。所有图从交付方块数据读取。预览使用近似色与离线布光，封面另加天空、光束和飞散方块。模型只保存实际方块及其状态，游戏内光照与材质以主工程为准。

## 选区、接面和路径

[选区图](previews/groups.jpg)中的编号是 `volume.json` 内 `groups` 数组的零基下标。每格只属于一组，选区边界无需在模型里切开。

| 编号 | ID | 归属与用途 |
| --- | --- | --- |
| 00 | `shell` | 主躯、顶脊、外廊与腹缘。`underside_tip` 是主躯最低层上的定位格 |
| 01 | `sanctum` | 地台、洞壁、穹顶和核心，接主躯 |
| 02–03 | `arm_w`、`arm_e` | 左右两条粗外臂，接主躯 |
| 04–09 | `whip_1` 至 `whip_6` | 六条腹臂，接主躯。`whip_4` 下探至整座的最低层 |
| 10–15 | `head_west`、`jaw_west`、`head_middle`、`jaw_middle`、`head_east`、`jaw_east` | 头连主躯，下颌连对应的头。`eye` 为各头方眼的定位格 |
| 16–20 | `inner_01` 至 `inner_05` | 内部防御触手，接内腔 |

- `parent` 给出父组 ID。除主躯外，每个组的 `attachment.parent` 和 `attachment.member` 都是实际相邻的父格、子格。`faces` 为这对选区相接的单位面总数。
- 有路径时，取子格离路径首点最近的一对。等距时按子格 XYZ、父格 XYZ 依次择小。内腔按底面中心 `(0, 196, 0)` 选取。以左外臂为例，主躯格 `(-438, -180, 122)` 的下邻格 `(-438, -181, 122)` 归外臂。
- 19 个部位的 `path` 共 148 个实际占用格，按根部到末端排列。它们是定位点，点间可以相隔多格。连接格、眼、路径和核心范围都使用**整模坐标**。内腔施工偏移 `room_offset = [0, 320, 0]` 已计入，读取时不要再加一次。

## 读取完整方块数据

以下命令均在 `models/storm-v1/` 执行。用 Python 3.10 或更新版本运行 [reader.py](reader.py)，读取整模只需标准库。

```sh
python3 -B reader.py
```

首次查询或 `verify()` 会核验压缩文件的 SHA-256、记录顺序、状态表索引、范围、盒间重叠和体积。读取器保留分页记录，无需展开整个包围盒。

```python
from reader import Volume

v = Volume()
print(v.verify())
assert v.state_at(26, -413, 1010) == "minecraft:pink_stained_glass"
assert v.state_at(26, -413, 1008) == "minecraft:pearlescent_froglight[axis=z]"

# 回读整座。lo 为起点，hi 为不含的上界。
total = 0
for lo, hi, state, group in v.iter_boxes():
    dx, dy, dz = (b - a for a, b in zip(lo, hi))
    total += dx * dy * dz
assert total == v.block_count

# 只展开指定窗口内的非空气格。返回的 pos 仍为模型坐标。
for pos, state, group in v.blocks((-43, -819, -35), (1, 1, 1)):
    print(pos, state, group)  # (-43, -819, -35) minecraft:blackstone shell
```

`iter_boxes()` 遍历全部非空气盒。`boxes(origin, size)` 返回与窗口相交并已裁剪的盒。`blocks(origin, size)` 再逐格展开该窗口。两种窗口 API 的每轴尺寸均为 1 至 48。`state_at(x, y, z)` 在空位返回 `minecraft:air`。

### SVOL1LE 二进制约定

1. 读取 UTF-8 的 `volume.json`，用 `sha256` 核对同目录 `file` 指向的 **gzip 压缩文件**。调色板、选区及压缩文件必须来自同一次交付。
2. 解压后前 8 字节为 ASCII `SVOL1LE` 加换行符 `0A`。接着是 `box_count` 条等长记录，本版 976,066 条，每条 14 字节，小端序，无填充。Python 解包格式为 `<6hBB`。
3. 每条记录将指定状态赋给半开区间 `[x0, x1) × [y0, y1) × [z0, z1)` 的所有整数格。盒按 `(y0, z0, x0)` 升序存放，彼此不重叠。没有记录的格为空气。若按格还原，先令目标体积为空，再写非空气格。

| 字节偏移 | 类型 | 字段 |
| --- | --- | --- |
| 0、2、4 | 有符号 int16 | `x0, y0, z0` |
| 6、8、10 | 有符号 int16 | `x1, y1, z1` |
| 12 | 无符号 uint8 | `palette` 下标。0 为空气，实存记录从 1 开始。完整状态包含属性，例如 `minecraft:pearlescent_froglight[axis=z]` |
| 13 | 无符号 uint8 | `groups` 下标，从 0 开始 |

### 原版结构样片

[偏移清单](samples/offsets.json)记录了 `DataVersion = 3955`、文件摘要、各片起点、尺寸、非空气格数及分组计数。片内坐标加 `offset` 得到模型坐标，再加世界原点。样片省略空气，不携带选区或实体。放到已有建筑中不会清空未记录位置。

| 样片 | offset（X, Y, Z） | 尺寸（X × Y × Z） | 非空气格 |
| --- | --- | --- | ---: |
| [中央方眼](samples/eye.nbt) | 2, −437, 1000 | 48 × 48 × 16 | 25,936 |
| [方齿](samples/teeth.nbt) | −70, −494, 980 | 48 × 43 × 36 | 28,034 |
| [核心](samples/core.nbt) | −13, 374, −13 | 26 × 26 × 26 | 8,536 |
| [主躯末梢](samples/underside.nbt) | −67, −825, −59 | 48 × 48 × 48 | 83,667 |
| [左外臂接缝](samples/attachment.nbt) | −462, −205, 98 | 48 × 48 × 48 | 110,592 |

自选窗口可用 `Volume.export_tile(path, origin, size)` 或命令行导出。NBT 读写依赖仓库的 [tools/storm_tiles.py](../../tools/storm_tiles.py)。

```sh
mkdir -p build
python3 -B reader.py --origin -67 -825 -59 --size 48 48 48 --out build/underside.nbt
```

## 修改与复建

| 文件 | 可调整内容 |
| --- | --- |
| [src/scene.py](src/scene.py) | `SECTIONS` 控制各高度横跨和纵深，`upper_shelves` 控制顶脊，`underside` 与 `UNDERSIDE_TIP` 控制腹缘，`tunnel` 处理四向外廊 |
| [src/arms.json](src/arms.json) · [src/arms.py](src/arms.py) | 外臂和腹臂的 `points` 每项为 `[x, y, z, 半宽]`，`roll` 为截面转角（度） |
| [src/heads.py](src/heads.py) | `POSES` 中的方眼位置、各头姿态及张口形式，齿列与下颌分别施工 |
| [src/sanctum.py](src/sanctum.py) | 内腔地层、洞壁、穹顶、核心图案及 `DEFENSE_PATHS`，此源文件内的 Y 以桥面为零 |
| [src/palette.py](src/palette.py) | 方块状态及独立的预览色表，修改状态时同步检查 [原版状态测试](tests/test_vanilla.py) |
| [src/views.py](src/views.py) · [render.py](render.py) · [sheets.py](sheets.py) | 相机、静帧和标注图。修改机位不影响体积 |

复建用 Linux、Python 3、NumPy、支持 C++17 的 `g++` 和 zlib 开发头文件。渲染另需 OpenMP、SciPy、Pillow。此版验证使用 Python 3.12.14、NumPy 2.3.5、SciPy 1.17.0、Pillow 13.0.0、GCC 14.2.0 及 zlib 1.3.2。图板默认使用 Noto Sans CJK 和 DejaVu Sans Mono，其他路径可通过 `STORM_CJK_REGULAR`、`STORM_CJK_BOLD`、`STORM_CJK_INDEX` 和 `STORM_MONO` 指定。

```sh
python3 -B build.py
python3 -B samples.py
python3 -B -m unittest discover -s tests -v
node tests/explore.mjs
python3 -B render.py
python3 -B sheets.py
```

- [build.py](build.py) 将源几何离散到真实整数格，按施工顺序处理覆盖与挖空，再合并为互不重叠的盒。会在 `build/` 中编译 [bake.cpp](src/bake.cpp) 与 [verify.cpp](src/verify.cpp)，检查通过才更新 `data/`。`build/report.json` 可查看各组选区连通性及共享面。
- [samples.py](samples.py) 从更新后的整模重新取样。`node tests/explore.mjs` 是可选的查看器测试，使用 Node.js 22 或更新版本。调图时可运行 `python3 -B render.py --draft front` 或 `python3 -B sheets.py --draft terminus`，草稿只写入 `build/draft/`。
- 修改设计时保持 `data/` 两文件、样片清单和预览同步。不同压缩库版本可能改变 gzip 字节，跨环境核对几何可比较解压后的记录、调色板和选区。

## 验收与交接范围

[美术任务](../ART_BRIEF.md)对应[路线图](../../ROADMAP.md) M6.4、M6.5 的静态模型输入。全量回读验证了 976,066 个盒、25 种非空气状态、21 个选区、20 组父子接面、148 个路径点及五片 NBT。内腔检查覆盖地层承托、四向净空、台阶和环形通路。反例包括重叠、仅棱角接触、破损数据、错误状态和越界取样。

本目录可单独交接。未修改游戏工程，未做游戏内导入、运动、交互或性能验收。主工程下一步可用眼部样片核对轴向属性、用外臂接缝样片核对选区，再读取整模。回退时撤销本次独立美术提交即可，无需迁移存档。
