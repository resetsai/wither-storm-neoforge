// 可选回读测试。Node.js 22+ 在本模型目录执行 node tests/explore.mjs
// 可从命令行另给数据目录，例如 node tests/explore.mjs build/review-v5
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { Script, createContext } from "node:vm";

const root = fileURLToPath(new URL("../", import.meta.url));
const folder = process.argv[2] || join(root, "data");
const read = file => readFileSync(file, "utf8");
const m = JSON.parse(read(join(folder, "volume.json")));
const packed = readFileSync(join(folder, "blocks.svol.gz"));
const scripts = [...read(join(root, "explore.html")).matchAll(/<script>([\s\S]*?)<\/script>/g)];
assert.equal(scripts.length, 2);
const page = createContext({ Blob, DecompressionStream, TextDecoder, crypto });
// 编译页面全部脚本，只执行不需要 DOM 的读取与定位部分。
scripts.map(([, source]) => new Script(source))[0].runInContext(page);
const store = await page.unpack(m, packed);
const bad = Buffer.from(packed);
bad[bad.length - 1] ^= 1;
await assert.rejects(page.unpack(m, bad), /SHA-256/);
await assert.rejects(page.unpack({ ...m, block_count: m.block_count + 1 }, packed), /方块数/);
const injected = structuredClone(m);
injected.groups[0].name = "<img src=x>";
assert.throws(() => page.validate(injected), /SVOL1LE/);

// 只测元数据的组数边界，合成的组不参与实际模型计数。
const required = ["shell", "sanctum", "head_west", "head_middle", "head_east"];
const base = required.map(id => m.groups.find(g => g.id === id));
const [shell, sanctum] = base;
const groups = [...base, ...Array.from({ length: 252 }, (_, i) => ({ ...sanctum, id: "part_" + i }))];
for (const n of [5, 256]) page.validate({ ...m, groups: groups.slice(0, n) });
assert.throws(() => page.validate({ ...m, groups }), /SVOL1LE/);
for (const id of required) {
  assert.throws(() => page.validate({ ...m, groups: groups.slice(0, 6).filter(g => g.id !== id) }), /SVOL1LE/);
}

// 同一组选区的真实坐标必须在三个切面中命中同一状态和组号。
function assertPoint(g, p) {
  let state;
  for (const axis of [0, 1, 2]) {
    const cut = page.slice(store, axis, p[axis]);
    const [s, group] = page.lookup(store, cut, p);
    assert.equal(group, m.groups.indexOf(g), g.id);
    assert.ok(s > 0 && s < m.palette.length);
    state ??= s;
    assert.equal(s, state);
  }
}
for (const g of m.groups) assertPoint(g, page.target(m, g));

// 腹缘是主躯上的一个可选坐标。老清单仍能定位原点。
const legacy = { ...shell };
delete legacy.underside_tip;
assert.deepEqual(page.target(m, legacy, true), m.origin);
assert.deepEqual(page.target(m, shell), m.origin);
assert.equal(page.atJump(m, legacy, "shell", m.origin), false);
if (shell.underside_tip) {
  const p = page.target(m, shell, true);
  assert.deepEqual(p, shell.underside_tip);
  assertPoint(shell, p);
}
const withTip = p => ({ ...m, groups: m.groups.map(g => g === shell ? { ...g, underside_tip: p } : g) });
for (const p of [null, [0, 0], [0.5, 0, 0], shell.max_exclusive]) {
  assert.throws(() => page.validate(withTip(p)), /SVOL1LE/);
}
await assert.rejects(page.unpack(withTip(page.target(m, sanctum)), packed), /未命中主躯/);

// 偏离定位格任意一轴时，快捷入口都应取消高亮，回到原格才恢复。
for (const g of base) {
  if (g === shell && !g.underside_tip) continue;
  const p = [...page.target(m, g, g === shell)];
  for (const key of required) assert.equal(page.atJump(m, g, key, p), key === g.id);
  for (let i = 0; i < 3; i++) {
    p[i]++;
    assert.equal(page.atJump(m, g, g.id, p), false);
    p[i]--;
    assert.equal(page.atJump(m, g, g.id, p), true);
  }
}

// 对照样片的独立计数，逐层求窗口与所有可见矩形的交面积。
const { samples } = JSON.parse(read(join(root, "samples/offsets.json")));
assert.ok(samples.length > 0);
for (const { file, offset, size, block_count } of samples) {
  const end = offset.map((x, i) => x + size[i]);
  const span = (p, i) => Math.max(0,
    Math.min(end[i], store.d.getInt16(p + 6 + 2 * i, true)) -
    Math.max(offset[i], store.d.getInt16(p + 2 * i, true)));
  for (const axis of [0, 1, 2]) {
    let cells = 0;
    for (let level = offset[axis]; level < end[axis]; level++) {
      const { count, u, v } = page.slice(store, axis, level);
      for (let k = 0; k < count; k++) {
        const p = store.offsets[k];
        cells += span(p, u) * span(p, v);
      }
    }
    assert.equal(cells, block_count, file + " " + "XYZ"[axis]);
  }
}
console.log(`切片回读通过，共 ${m.groups.length} 个选区、${samples.length} 个三轴窗口。`);
