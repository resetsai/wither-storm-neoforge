// g++ -std=c++17 -O3 src/verify.cpp -lz -o verify
// verify FILE [--fringe]，可选列出每组主分量之外的全部输入记录号（从 1 开始）。
// verify FILE --roots 从标准输入读取“子组选区号 x y z”，用根部坐标定位接面。
// 返回值 0 连通，1 数据合法但断开，2 文件、重叠或资源错误。
#include <algorithm>
#include <array>
#include <cstdint>
#include <cstring>
#include <functional>
#include <iostream>
#include <memory>
#include <tuple>
#include <utility>
#include <vector>
#include <zlib.h>

using Point = std::array<int, 3>;
using Count = std::uint64_t;
std::ostream &operator<<(std::ostream &o, const Point &p) {
    return o << '[' << p[0] << ',' << p[1] << ',' << p[2] << ']';
}

struct Bounds {
    Point lo, hi;
};
struct Box : Bounds {
    int record;
    unsigned char state, group;
    Count volume() const { return Count(hi[0] - lo[0]) * (hi[1] - lo[1]) * (hi[2] - lo[2]); }
    auto order() const { return std::tie(lo[1], lo[2], lo[0]); }
};
struct Error {
    const char *name;
    int record = 0;
};
struct Overlap {
    int a, b;
    Point at;
};

std::vector<Box> load(const char *name) {
    std::unique_ptr<gzFile_s, decltype(&gzclose)> f(gzopen(name, "rb"), &gzclose);
    if (!f || gzdirect(f.get()))
        throw Error{"expected_gzip"};
    unsigned char buf[14];
    if (gzread(f.get(), buf, 8) != 8 || std::memcmp(buf, "SVOL1LE\n", 8))
        throw Error{"bad_magic"};
    std::vector<Box> boxes;
    for (;;) {
        int n = gzread(f.get(), buf, 14);
        if (!n)
            break;
        int id = int(boxes.size()) + 1;
        if (n != 14)
            throw Error{"bad_record_or_gzip", id};
        if (id > 8'000'000)
            throw Error{"record_limit", id};
        auto word = [&](int i) {
            return buf[i] + 256 * int(buf[i + 1]) - (buf[i + 1] >= 128 ? 65536 : 0);
        };
        Box b{{{word(0), word(2), word(4)}, {word(6), word(8), word(10)}}, id, buf[12], buf[13]};
        if (!b.state)
            throw Error{"state_zero", id};
        for (int i = 0; i < 3; i++)
            if (b.lo[i] >= b.hi[i])
                throw Error{"empty_extent", id};
        if (!boxes.empty() && b.order() < boxes.back().order())
            throw Error{"unsorted", id};
        boxes.push_back(b);
    }
    if (gzclose(f.release()) != Z_OK)
        throw Error{"gzip_truncated"};
    if (boxes.empty())
        throw Error{"empty_volume"};
    return boxes;
}

// 每箱内部六面连通。全体和同组各维护一套并查集。
struct Sets {
    std::vector<int> p;
    explicit Sets(int n) : p(n, -1) {}
    int root(int a) { return p[a] < 0 ? a : p[a] = root(p[a]); }
    void join(int a, int b) {
        a = root(a);
        b = root(b);
        if (a == b)
            return;
        if (p[a] > p[b])
            std::swap(a, b);
        p[a] += p[b];
        p[b] = a;
    }
};

struct Summary {
    int boxes = 0, components = 0;
    Count voxels = 0;
    using Island = std::pair<Count, Point>;
    std::vector<Island> largest;
    void add(Count v, Point at) {
        components++;
        Island entry{v, at};
        if (largest.size() == 6 && entry <= largest.back())
            return;
        largest.insert(std::lower_bound(largest.begin(), largest.end(), entry, std::greater<Island>()),
                       entry);
        if (largest.size() > 6)
            largest.pop_back();
    }
    void print() const {
        std::cout << "\"boxes\":" << boxes << ",\"voxels\":" << voxels
                  << ",\"components\":" << components << ",\"largest_voxels\":" << largest.front().first
                  << ",\"islands\":[";
        for (size_t i = 1; i < largest.size(); i++)
            std::cout << (i == 1 ? "" : ",") << "{\"voxels\":" << largest[i].first
                      << ",\"at\":" << largest[i].second << '}';
        std::cout << ']';
    }
};

struct Node : Bounds {
    int start, end, left = -1, right = -1;
};
struct Contact {
    Count faces = 0;
    Count distance2 = 0;
    Point a{}, b{};
};

class Audit {
    std::vector<Box> boxes;
    std::vector<Node> tree;
    Sets all, local;
    std::vector<Contact> edges = std::vector<Contact>(256 * 256);
    Point roots[256]{};
    Count states[256]{};
    Summary total, groups[256];

    // 递归沿中心跨度最大的轴二分，节点只存包围盒和记录范围。
    int build(int start, int end) {
        Point lo = boxes[start].lo, hi = boxes[start].hi, low{}, high{};
        for (int i = start; i < end; i++)
            for (int k = 0; k < 3; k++) {
                const auto &b = boxes[i];
                lo[k] = std::min(lo[k], b.lo[k]);
                hi[k] = std::max(hi[k], b.hi[k]);
                int center = b.lo[k] + b.hi[k];
                low[k] = i == start ? center : std::min(low[k], center);
                high[k] = i == start ? center : std::max(high[k], center);
            }
        int id = int(tree.size());
        tree.push_back({{lo, hi}, start, end});
        if (end - start > 8) {
            int axis = 0, mid = (start + end) / 2;
            for (int k = 1; k < 3; k++)
                if (high[k] - low[k] > high[axis] - low[axis])
                    axis = k;
            auto key = [axis](const Box &b) {
                return std::make_pair(b.lo[axis] + b.hi[axis], b.record);
            };
            std::nth_element(boxes.begin() + start, boxes.begin() + mid, boxes.begin() + end,
                             [&](const Box &a, const Box &b) { return key(a) < key(b); });
            tree[id].left = build(start, mid);
            tree[id].right = build(mid, end);
        }
        return id;
    }

    // 两个零宽交集只共享棱，三个仅共享角。返回 -1 表示正体积重合。
    static int intersect(const Bounds &a, const Bounds &b, Point &d) {
        int axis = -1;
        for (int k = 0; k < 3; k++) {
            d[k] = std::min(a.hi[k], b.hi[k]) - std::max(a.lo[k], b.lo[k]);
            if (d[k] < 0 || (!d[k] && axis >= 0))
                return -2;
            if (!d[k])
                axis = k;
        }
        return axis;
    }

    void pair(int i, int j) {
        const auto &a = boxes[i], &b = boxes[j];
        Point d;
        int k = intersect(a, b, d);
        if (k == -2)
            return;
        if (k < 0)
            throw Overlap{
                a.record,
                b.record,
                {std::max(a.lo[0], b.lo[0]), std::max(a.lo[1], b.lo[1]), std::max(a.lo[2], b.lo[2])}};
        all.join(i, j);
        if (a.group == b.group) {
            local.join(i, j);
            return;
        }
        if (a.group > b.group)
            std::swap(i, j);
        auto &c = edges[256 * boxes[i].group + boxes[j].group];
        // 路径根点在子组内。投影到接面上的实际格，优先选离根点最近的一对。
        // 同距离按子格、父格的 XYZ 排序，结果与盒的切分和树的遍历顺序无关。
        const auto &root = roots[boxes[j].group];
        Point parent, member;
        Count distance2 = 0;
        for (int t = 0; t < 3; t++) {
            int lo = std::max(a.lo[t], b.lo[t]);
            if (t == k) {
                bool parentFirst = boxes[i].hi[k] == boxes[j].lo[k];
                parent[t] = lo - int(parentFirst);
                member[t] = lo - int(!parentFirst);
            } else {
                parent[t] = member[t] = std::clamp(root[t], lo, lo + d[t] - 1);
            }
            std::int64_t delta = member[t] - root[t];
            distance2 += Count(delta * delta);
        }
        if (!c.faces || std::tie(distance2, member, parent) < std::tie(c.distance2, c.b, c.a)) {
            c.a = parent;
            c.b = member;
            c.distance2 = distance2;
        }
        c.faces += Count(d[(k + 1) % 3]) * d[(k + 2) % 3];
    }

    // 同一节点仅访问左内部、左右之间和右内部，任意一对只访问一次。
    void walk(int x, int y) {
        const auto &a = tree[x], &b = tree[y];
        Point d;
        if (x != y && intersect(a, b, d) == -2)
            return;
        if (a.left < 0 && b.left < 0) {
            for (int i = a.start; i < a.end; i++)
                for (int j = x == y ? i + 1 : b.start; j < b.end; j++)
                    pair(i, j);
        } else if (x == y) {
            walk(a.left, a.left);
            walk(a.left, a.right);
            walk(a.right, a.right);
        } else if (a.end - a.start >= b.end - b.start) {
            walk(a.left, y);
            walk(a.right, y);
        } else {
            walk(x, b.left);
            walk(x, b.right);
        }
    }

  public:
    explicit Audit(std::vector<Box> data)
        : boxes(std::move(data)), all(boxes.size()), local(boxes.size()) {}
    void readRoots(std::istream &in) {
        while ((in >> std::ws).peek() != EOF) {
            int id;
            if (!(in >> id) || id < 0 || id > 255)
                throw Error{"invalid_root"};
            for (int &n : roots[id])
                if (!(in >> n) || n < -32768 || n > 32767)
                    throw Error{"invalid_root"};
        }
    }
    int run(bool fringe) {
        int n = int(boxes.size());
        tree.reserve(4 * (n / 8 + 1));
        build(0, n);
        walk(0, 0);
        std::vector<Count> sums(n);
        for (int i = 0; i < n; i++) {
            auto &b = boxes[i];
            auto &g = groups[b.group];
            g.boxes++;
            g.voxels += b.volume();
            states[b.state] += b.volume();
            total.boxes++;
            total.voxels += b.volume();
            sums[all.root(i)] += b.volume();
        }
        for (int i = 0; i < n; i++)
            if (sums[i])
                total.add(sums[i], boxes[i].lo);
        std::fill(sums.begin(), sums.end(), 0);
        for (int i = 0; i < n; i++)
            sums[local.root(i)] += boxes[i].volume();
        for (int i = 0; i < n; i++)
            if (sums[i])
                groups[boxes[i].group].add(sums[i], boxes[i].lo);

        // 分量按格数比较。并查集的根是树内索引，同体积时须回到原输入顺序。
        std::vector<unsigned char> outside;
        if (fringe) {
            int chosen[256]{}, first[256]{};
            for (int i = 0; i < n; i++) {
                int g = boxes[i].group, root = local.root(i);
                if (sums[root] == groups[g].largest.front().first &&
                    (!first[g] || boxes[i].record < first[g])) {
                    chosen[g] = root;
                    first[g] = boxes[i].record;
                }
            }
            outside.resize(n + 1);
            for (int i = 0; i < n; i++)
                outside[boxes[i].record] = local.root(i) != chosen[boxes[i].group];
        }

        bool ok = total.components == 1;
        std::cout << std::boolalpha << "{\"ok\":" << ok
                  << ",\"non_overlapping\":true,\"connected\":" << ok << ",\"bounds\":[" << tree[0].lo
                  << ',' << tree[0].hi << "],";
        total.print();
        std::cout << ",\"states\":{";
        const char *sep = "";
        for (int s = 1; s < 256; s++)
            if (states[s]) {
                std::cout << sep << '"' << s << "\":" << states[s];
                sep = ",";
            }
        std::cout << "},\"groups\":[";
        sep = "";
        for (int i = 0; i < 256; i++)
            if (groups[i].boxes) {
                std::cout << sep << "{\"id\":" << i << ',';
                groups[i].print();
                std::cout << '}';
                sep = ",";
            }
        std::cout << "],\"contacts\":[";
        sep = "";
        for (int i = 0; i < 256 * 256; i++)
            if (edges[i].faces) {
                const auto &c = edges[i];
                std::cout << sep << "{\"a\":" << i / 256 << ",\"b\":" << i % 256
                          << ",\"faces\":" << c.faces << ",\"anchor_a\":" << c.a
                          << ",\"anchor_b\":" << c.b << '}';
                sep = ",";
            }
        if (fringe) {
            std::cout << "],\"fringe_records\":[";
            sep = "";
            for (int i = 1; i <= n; i++)
                if (outside[i]) {
                    std::cout << sep << i;
                    sep = ",";
                }
        }
        std::cout << "]}\n";
        return ok ? 0 : 1;
    }
};

int main(int argc, char **argv) {
    try {
        bool fringe = argc == 3 && std::strcmp(argv[2], "--fringe") == 0;
        bool roots = argc == 3 && std::strcmp(argv[2], "--roots") == 0;
        if (argc != 2 && !fringe && !roots)
            throw Error{"expected_one_path"};
        Audit audit(load(argv[1]));
        if (roots)
            audit.readRoots(std::cin);
        return audit.run(fringe);
    } catch (const Overlap &e) {
        std::cout << "{\"ok\":false,\"non_overlapping\":false,\"error\":\"overlap\",\"records\":["
                  << e.a << ',' << e.b << "],\"at\":" << e.at << "}\n";
    } catch (const Error &e) {
        std::cout << "{\"ok\":false,\"error\":\"" << e.name << '"';
        if (e.record)
            std::cout << ",\"record\":" << e.record;
        std::cout << "}\n";
    } catch (const std::bad_alloc &) {
        std::cout << "{\"ok\":false,\"error\":\"out_of_memory\"}\n";
    }
    return 2;
}
