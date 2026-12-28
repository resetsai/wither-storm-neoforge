// 按绘制顺序覆盖。每段 Y 只保存一个经坐标压缩的 XZ 截面。
#include <algorithm>
#include <cstdint>
#include <fstream>
#include <iostream>
#include <set>
#include <stdexcept>
#include <tuple>
#include <vector>
#include <zlib.h>

using Byte = unsigned char;
struct Box {
    int x, y, z, X, Y, Z, code;
    auto order() const { return std::tie(y, z, x); }
    auto footprint() const { return std::tie(z, x, Z, X, code); }
};

std::vector<Box> read_plan(const char *name) {
    std::ifstream in(name, std::ios::binary);
    if (!in)
        throw std::runtime_error("cannot open plan");
    std::vector<Box> ops;
    Byte buf[14];
    while (in.read(reinterpret_cast<char *>(buf), sizeof(buf))) {
        auto word = [&](int p) {
            return buf[p] + 256 * int(buf[p + 1]) - (buf[p + 1] >= 128 ? 65536 : 0);
        };
        Box b{word(0),
              word(2),
              word(4),
              word(6),
              word(8),
              word(10),
              buf[12] ? buf[12] + 256 * buf[13] : 0};
        if (b.x >= b.X || b.y >= b.Y || b.z >= b.Z)
            throw std::runtime_error("inverted or empty box");
        ops.push_back(b);
    }
    if (in.gcount() || !in.eof())
        throw std::runtime_error("truncated plan");
    return ops;
}

void save(const char *name, std::vector<Box> &boxes) {
    std::sort(boxes.begin(), boxes.end(),
              [](const Box &a, const Box &b) { return a.order() < b.order(); });
    gzFile file = gzopen(name, "wb9");
    if (!file)
        throw std::runtime_error("cannot create volume");
    gzbuffer(file, 256 * 1024);
    if (gzwrite(file, "SVOL1LE\n", 8) != 8)
        throw std::runtime_error("header write failed");
    for (auto b : boxes) {
        Byte bytes[14];
        int j = 0;
        for (int c : {b.x, b.y, b.z, b.X, b.Y, b.Z, b.code}) {
            auto u = static_cast<std::uint16_t>(c);
            bytes[j++] = u & 255;
            bytes[j++] = u >> 8;
        }
        if (gzwrite(file, bytes, 14) != 14)
            throw std::runtime_error("record write failed");
    }
    if (gzclose(file) != Z_OK)
        throw std::runtime_error("gzip write failed");
}

struct Axis {
    std::vector<int> edges, index = std::vector<int>(65536);
    void mark(int a, int b) {
        edges.push_back(a);
        edges.push_back(b);
    }
    int finish() {
        std::sort(edges.begin(), edges.end());
        edges.erase(std::unique(edges.begin(), edges.end()), edges.end());
        for (int i = 0; i < int(edges.size()); i++)
            index[edges[i] + 32768] = i;
        return int(edges.size()) - 1;
    }
    int operator()(int i) const { return index[i + 32768]; }
};

struct Sweep {
    const std::vector<Box> &plan;
    std::set<int> active;
    Axis x, z;
    std::vector<std::uint16_t> grid;
    std::vector<Box> result, layer;
    std::vector<int> last, now, previous, current;

    explicit Sweep(const std::vector<Box> &data) : plan(data) {}

    void slab(int y, int Y) {
        x.edges.clear();
        z.edges.clear();
        layer.clear();
        last.clear();
        current.clear();
        for (int i : active) {
            auto b = plan[i];
            x.mark(b.x, b.X);
            z.mark(b.z, b.Z);
        }
        if (active.empty()) {
            previous.clear();
            return;
        }
        int nx = x.finish(), nz = z.finish();
        if (std::uint64_t(nx) * nz > 100'000'000)
            throw std::runtime_error("slice memory limit");
        grid.assign(nx * nz, 0);
        // 空气同样能覆盖旧笔画。
        for (int i : active) {
            auto b = plan[i];
            int l = x(b.x), r = x(b.X), high = z(b.Z);
            for (int j = z(b.z); j < high; j++)
                std::fill(grid.begin() + nx * j + l, grid.begin() + nx * j + r, b.code);
        }
        // 以 X 连续区间为一行。前一行完全同宽同材质的区间可以沿 Z 延长。
        for (int j = 0; j < nz; j++) {
            auto *row = grid.data() + nx * j;
            now.clear();
            size_t k = 0;
            for (int i = 0; i < nx;) {
                int code = row[i], start = i++;
                while (i < nx && row[i] == code)
                    i++;
                if (!code)
                    continue;
                int left = x.edges[start], right = x.edges[i];
                while (k < last.size() && layer[last[k]].x < left)
                    k++;
                if (k < last.size()) {
                    auto &p = layer[last[k]];
                    if (p.x == left && p.X == right && p.code == code) {
                        p.Z = z.edges[j + 1];
                        now.push_back(last[k++]);
                        continue;
                    }
                }
                now.push_back(int(layer.size()));
                layer.push_back({left, y, z.edges[j], right, Y, z.edges[j + 1], code});
            }
            last.swap(now);
        }
        // 两层均按起点 Z、X 有序。同一层中没有两只盒子共用同一起点。
        size_t k = 0;
        for (const auto &b : layer) {
            while (k < previous.size() && result[previous[k]].footprint() < b.footprint())
                k++;
            if (k < previous.size() && result[previous[k]].footprint() == b.footprint()) {
                result[previous[k]].Y = Y;
                current.push_back(previous[k++]);
            } else {
                current.push_back(int(result.size()));
                result.push_back(b);
            }
        }
        previous.swap(current);
    }

    void run() {
        std::vector<std::pair<int, int>> events;
        events.reserve(2 * plan.size());
        for (int i = 0; i < int(plan.size()); i++) {
            events.emplace_back(plan[i].y, i + 1);
            events.emplace_back(plan[i].Y, -i - 1);
        }
        std::sort(events.begin(), events.end());
        for (size_t i = 0; i < events.size();) {
            int y = events[i].first;
            do {
                int id = events[i++].second;
                if (id > 0)
                    active.insert(id - 1);
                else
                    active.erase(-id - 1);
            } while (i < events.size() && events[i].first == y);
            if (i < events.size())
                slab(y, events[i].first);
        }
    }
};

int main(int argc, char **argv) {
    try {
        if (argc != 3)
            throw std::runtime_error("usage: bake plan.bin blocks.svol.gz");
        auto plan = read_plan(argv[1]);
        Sweep sweep(plan);
        sweep.run();
        save(argv[2], sweep.result);
    } catch (const std::exception &e) {
        std::cerr << e.what() << '\n';
        return 2;
    }
}
