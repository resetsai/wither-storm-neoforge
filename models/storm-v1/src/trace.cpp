// g++ -std=c++17 -O3 -march=native -fopenmp src/trace.cpp -lz -o build/trace
// build/trace data/blocks.svol.gz build/colors.txt build/view.bin < camera.txt
// 相机为右手系，首行在上。输出线性非预乘 RGB、覆盖率、发光、视轴深度、组号、状态号。
#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <iostream>
#include <memory>
#include <sstream>
#include <stdexcept>
#include <vector>
#include <zlib.h>

using std::max;
using std::min;
constexpr float INF = 1e30f, PI = 3.14159265f;
struct V {
    float x = 0, y = 0, z = 0;
    float &operator[](int i) { return i == 0 ? x : (i == 1 ? y : z); }
    float operator[](int i) const { return i == 0 ? x : (i == 1 ? y : z); }
    V operator+(V b) const { return {x + b.x, y + b.y, z + b.z}; }
    V operator-(V b) const { return {x - b.x, y - b.y, z - b.z}; }
    V operator*(V b) const { return {x * b.x, y * b.y, z * b.z}; }
    V operator*(float s) const { return {x * s, y * s, z * s}; }
    V &operator+=(V b) { return *this = *this + b; }
};
std::istream &operator>>(std::istream &in, V &v) {
    return in >> v.x >> v.y >> v.z;
}
float dot(V a, V b) {
    return a.x * b.x + a.y * b.y + a.z * b.z;
}
V cross(V a, V b) {
    return {a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x};
}
V unit(V v) {
    return v * (1.f / std::sqrt(max(1e-24f, dot(v, v))));
}
float saturate(float v) {
    return std::clamp(v, 0.f, 1.f);
}
float ramp(float a, float b, float x) {
    float t = saturate((x - a) / (b - a));
    return t * t * (3 - 2 * t);
}
float fract(float x) {
    return x - std::floor(x);
}
uint32_t mix(uint32_t a) {
    a ^= a >> 16;
    a *= 0x7feb352dU;
    a ^= a >> 15;
    a *= 0x846ca68bU;
    return a ^ (a >> 16);
}
float noise(uint32_t a) {
    return float(mix(a) >> 8) * (1.f / 16777216.f);
}

struct Range {
    V lo{INF, INF, INF}, hi{-INF, -INF, -INF};
    void add(const Range &b) {
        for (int i = 0; i < 3; i++) {
            lo[i] = min(lo[i], b.lo[i]);
            hi[i] = max(hi[i], b.hi[i]);
        }
    }
    float area() const {
        V d = hi - lo;
        return d.x * d.y + d.y * d.z + d.z * d.x;
    }
    float center(int k) const { return lo[k] + hi[k]; }
};
struct Box : Range {
    int state, group;
};
struct Node : Range {
    int index = 0, count = 0;
};
struct Mat {
    V rgb;
    float emit = 0;
    bool defined = false;
};
struct Ray {
    V o, d, inv;
    Ray(V origin, V dir) : o(origin), d(dir) {
        for (int i = 0; i < 3; i++)
            inv[i] = dir[i] == 0 ? 1e24f : 1.f / dir[i];
    }
    // t 采用世界格单位。平行轴落在长方体最大端面上时按半开区间排除。
    float entry(const Range &b, float cap) const {
        V a = (b.lo - o) * inv, c = (b.hi - o) * inv;
        float near = max(max(min(a.x, c.x), min(a.y, c.y)), min(a.z, c.z));
        float far = min(min(max(a.x, c.x), max(a.y, c.y)), max(a.z, c.z));
        return max(near, 0.f) < min(far, cap) ? max(near, 0.f) : INF;
    }
    int normal(const Range &b, V &n) const {
        V a = (b.lo - o) * inv, c = (b.hi - o) * inv;
        int k = 0;
        for (int i = 1; i < 3; i++)
            if (min(a[i], c[i]) > min(a[k], c[k]))
                k = i;
        n = {};
        n[k] = d[k] > 0 ? -1 : 1;
        return k;
    }
};

struct Scene {
    std::vector<Box> boxes;
    std::vector<Node> nodes;
    Mat palette[256];
    float radius = 32;

    void load(const char *filename, const char *colors, Range clip, int group) {
        std::ifstream file(colors);
        if (!file)
            throw std::runtime_error("cannot open palette");
        std::string line;
        while (std::getline(file, line)) {
            std::istringstream s(line);
            int id;
            V rgb;
            float emission;
            s >> std::ws;
            if (s.eof() || s.peek() == '#')
                continue;
            if (!(s >> id >> rgb >> emission) || id < 0 || id > 255 || emission < 0 || emission > 1)
                throw std::runtime_error("invalid palette");
            for (int k = 0; k < 3; k++) {
                float c = rgb[k] / 255;
                if (c < 0 || c > 1)
                    throw std::runtime_error("invalid color");
                rgb[k] = c <= .04045f ? c / 12.92f : std::pow((c + .055f) / 1.055f, 2.4f);
            }
            palette[id] = {rgb, emission, true};
        }
        std::unique_ptr<gzFile_s, decltype(&gzclose)> f(gzopen(filename, "rb"), &gzclose);
        unsigned char buf[14];
        if (!f || gzdirect(f.get()) || gzread(f.get(), buf, 8) != 8 || std::memcmp(buf, "SVOL1LE\n", 8))
            throw std::runtime_error("invalid gzip or SVOL header");
        auto value = [&](int k) {
            return float(buf[k] + 256 * int(buf[k + 1]) - (buf[k + 1] >= 128 ? 65536 : 0));
        };
        while (int n = gzread(f.get(), buf, 14)) {
            if (n != 14 || !buf[12])
                throw std::runtime_error("invalid record");
            if (group >= 0 && buf[13] != group)
                continue;
            Box b;
            bool empty = false;
            for (int k = 0; k < 3; k++) {
                b.lo[k] = max(value(2 * k), clip.lo[k]);
                b.hi[k] = min(value(6 + 2 * k), clip.hi[k]);
                empty |= b.lo[k] >= b.hi[k];
            }
            if (empty)
                continue;
            b.state = buf[12];
            b.group = buf[13];
            if (!palette[b.state].defined)
                throw std::runtime_error("missing state " + std::to_string(b.state));
            if (boxes.size() >= 8000000)
                throw std::runtime_error("box limit");
            boxes.push_back(b);
        }
        if (gzclose(f.release()) != Z_OK)
            throw std::runtime_error("truncated gzip");
        if (boxes.empty())
            return;
        nodes.reserve(boxes.size());
        nodes.emplace_back();
        build(0, 0, int(boxes.size()), 0);
        V side = nodes[0].hi - nodes[0].lo;
        radius = std::clamp(.095f * max({side.x, side.y, side.z}), 7.f, 320.f);
    }

    // 按包围盒表面积代价分桶切分，两个子节点相邻存放。每个箱只出现一次。
    void build(int node, int first, int last, int depth) {
        Range bounds, centers;
        for (int i = first; i < last; i++) {
            bounds.add(boxes[i]);
            V c = boxes[i].lo + boxes[i].hi;
            centers.add({c, c});
        }
        nodes[node] = {bounds, first, last - first};
        if (last - first <= 5 || depth >= 48)
            return;
        constexpr int bins = 10;
        int axis = -1, split = 0;
        float best = INF;
        auto bin = [&](const Box &b, int k) {
            return min(bins - 1,
                       int((b.center(k) - centers.lo[k]) * bins / (centers.hi[k] - centers.lo[k])));
        };
        for (int k = 0; k < 3; k++) {
            if (centers.hi[k] <= centers.lo[k])
                continue;
            Range cell[bins], prefix, suffix;
            int count[bins]{};
            float cost[bins]{};
            for (int i = first; i < last; i++) {
                int j = bin(boxes[i], k);
                cell[j].add(boxes[i]);
                count[j]++;
            }
            int left = 0, right = 0;
            for (int j = 0; j < bins - 1; j++) {
                prefix.add(cell[j]);
                left += count[j];
                cost[j] = left * prefix.area();
            }
            for (int j = bins - 1; j > 0; j--) {
                suffix.add(cell[j]);
                right += count[j];
                float value = cost[j - 1] + right * suffix.area();
                if (value < best) {
                    best = value;
                    axis = k;
                    split = j;
                }
            }
        }
        if (axis < 0)
            return;
        auto mid = std::partition(boxes.begin() + first, boxes.begin() + last,
                                  [&](const Box &b) { return bin(b, axis) < split; });
        int m = int(mid - boxes.begin()), child = int(nodes.size());
        if (m == first || m == last)
            return;
        nodes[node].index = child;
        nodes[node].count = 0;
        nodes.resize(child + 2);
        build(child, first, m, depth + 1);
        build(child + 1, m, last, depth + 1);
    }

    // 阴影查询只需首个遮挡；主射线和环境采样取最近命中。
    template <bool shadow = false> int trace(const Ray &ray, float &cap) const {
        if (nodes.empty())
            return -1;
        struct Item {
            int id;
            float t;
        };
        Item stack[52];
        int top = 0, hit = -1;
        float t = ray.entry(nodes[0], cap);
        if (t >= cap)
            return -1;
        stack[top++] = {0, t};
        while (top) {
            Item item = stack[--top];
            if (item.t >= cap)
                continue;
            const Node &a = nodes[item.id];
            int i = a.index;
            if (a.count) {
                for (int j = i; j < i + a.count; j++) {
                    float d = ray.entry(boxes[j], cap);
                    if (d < cap) {
                        if (shadow)
                            return j;
                        hit = j;
                        cap = d;
                    }
                }
            } else {
                float l = ray.entry(nodes[i], cap), r = ray.entry(nodes[i + 1], cap);
                if (l < r) {
                    if (r < cap)
                        stack[top++] = {i + 1, r};
                    if (l < cap)
                        stack[top++] = {i, l};
                } else {
                    if (l < cap)
                        stack[top++] = {i, l};
                    if (r < cap)
                        stack[top++] = {i + 1, r};
                }
            }
        }
        return hit;
    }
};

struct Camera {
    int w, h;
    V eye, target, up, right, dir;
    float span, fov, step;
    Range clip;
    int group, spp;
    uint32_t seed;
    void read() {
        if (!(std::cin >> w >> h >> eye >> target >> up >> span >> fov >> clip.lo >> clip.hi >> group >>
              spp >> seed) ||
            w < 1 || h < 1 || int64_t(w) * h > 20000000 || group < -1 || group > 255 || spp < 1 ||
            spp > 1024 || fov < 0 || fov >= 179 || (fov == 0 && span <= 0))
            throw std::runtime_error("invalid camera parameters");
        for (int i = 0; i < 3; i++)
            if (clip.lo[i] >= clip.hi[i])
                throw std::runtime_error("invalid clip bounds");
        dir = unit(target - eye);
        right = unit(cross(dir, up));
        up = cross(right, dir);
        if (dot(up, up) < .99f)
            throw std::runtime_error("invalid camera basis");
        step = (fov > 0 ? 2 * std::tan(fov * PI / 360) : span) / h;
    }
    Ray ray(float x, float y) const {
        V offset = (right * (x - w * .5f) + up * (h * .5f - y)) * step;
        return fov > 0 ? Ray(eye, unit(dir + offset)) : Ray(eye + offset, dir);
    }
};

// 所有纹理锚定真实单位格。远景自动退回到原色，不在大箱上绘制粗网格。
V mineral(V rgb, V p, int axis, float pixel) {
    if (pixel >= .85f)
        return rgb;
    uint32_t h = mix(uint32_t(int(std::floor(p.x))) * 0x3d53345bU ^
                     uint32_t(int(std::floor(p.y))) * 0x12a67c19U ^
                     uint32_t(int(std::floor(p.z))) * 0xb5297a4dU);
    float u = fract(p[(axis + 1) % 3]), v = fract(p[(axis + 2) % 3]);
    float gate = 1 - ramp(.15f, .85f, pixel);
    float grain = (noise(h) - .5f) * .235f * gate;
    rgb = rgb * V{1 + grain, 1 + grain * .93f, 1 + grain * .72f};
    if (pixel > .23f)
        return rgb;
    float edge = min(min(u, 1 - u), min(v, 1 - v));
    float cracks = 1 - ramp(.055f, .23f, pixel);
    float seam = 1 - ramp(.012f, .032f + pixel * .52f, edge);
    float lip = ramp(.012f, .036f, edge) * (1 - ramp(.036f, .065f, edge));
    int x = int(u * 12), y = int(v * 12);
    float chips = noise(h + uint32_t(x * 917 + y * 3221)) - .5f;
    float strata = noise(h + uint32_t((y + x / 4) * 211 + x / 4)) - .5f;
    return rgb * (1 + cracks * (-.44f * seam + .14f * lip) +
                  (.13f * chips + .14f * strata) * (1 - ramp(.03f, .12f, pixel)));
}

struct Light {
    V dir, color, tangent, bitangent;
    float softness;
    Light(V d, V c, float s) : dir(unit(d)), color(c), softness(s) {
        tangent = unit(cross(dir, {0, 1, 0}));
        bitangent = cross(dir, tangent);
    }
    float visible(const Scene &scene, V pos, float x, float y) const {
        float cap = INF;
        Ray r(pos, dir + (tangent * x + bitangent * y) * softness);
        return scene.trace<true>(r, cap) < 0 ? 1.f : 0.f;
    }
};
const Light key({-.69f, .72f, .30f}, {2.85f, 2.36f, 3.45f}, .085f);
const Light rim({.60f, .36f, -.82f}, {1.2f, 2.5f, 5.20f}, .060f);
struct Pixel {
    V albedo, emitted, normal, bounce, direct;
    float alpha = 0, emission = 0, depth = INF, ao = 0, key = 0, rim = 0, pixel = 0;
    int group = -1, state = -1;
};
Pixel sample(const Scene &scene, const Camera &cam, int x, int y) {
    Pixel out;
    uint32_t seed = mix(uint32_t(y * cam.w + x) ^ cam.seed);
    float sx = noise(seed), sy = noise(seed + 1), angle = noise(seed + 2);
    int hits = 0;
    for (int i = 0; i < cam.spp; i++) {
        float u = .5f, v = .5f;
        if (cam.spp > 1) {
            u = fract(sx + (i + .5f) / cam.spp);
            v = fract(sy + i * .61803399f);
        }
        Ray ray = cam.ray(x + u, y + v);
        float t = INF;
        int hit = scene.trace(ray, t);
        if (hit < 0)
            continue;
        const Box &box = scene.boxes[hit];
        const Mat &mat = scene.palette[box.state];
        V n;
        int axis = ray.normal(box, n);
        float depth = t * dot(ray.d, cam.dir);
        float pixel = cam.step * (cam.fov == 0 ? 1 : depth);
        V p = ray.o + ray.d * t;
        p[axis] = n[axis] > 0 ? box.hi[axis] : box.lo[axis];
        V start = p + n * .005f;
        V albedo = mineral(mat.rgb, p - n * .005f, axis, pixel);
        out.albedo += albedo;
        out.emitted += albedo * (mat.emit * (1.1f + 1.35f * mat.emit));
        out.emission += mat.emit;
        if (depth < out.depth) {
            out.depth = depth;
            out.group = box.group;
            out.state = box.state;
            out.pixel = pixel;
        }
        out.normal += n;
        hits++;
        float phi = 2 * PI * fract(angle + .61803399f * i),
              r = std::sqrt(fract(sx + sy + i * .41421356f));
        float lx = r * std::cos(phi), ly = r * std::sin(phi);
        // 同像素可能覆盖不同朝向、不同底色的细面，先对各条射线独立积分。
        for (const Light *lamp : {&key, &rim}) {
            float ndl = dot(n, lamp->dir);
            if (ndl <= 0)
                continue;
            float lit =
                lamp == &key ? key.visible(scene, start, lx, ly) : rim.visible(scene, start, -ly, lx);
            (lamp == &key ? out.key : out.rim) += lit;
            out.direct += albedo * lamp->color * (ndl * lit);
        }

        // 余弦半球，近场遮蔽及一次矿晶反照。采样数按主射线数分摊。
        int count = cam.spp == 1 ? 8 : (cam.spp <= 3 ? 5 : 3);
        float vis = 0;
        V bounce;
        for (int k = 0; k < count; k++) {
            float z = (k + fract(sy + i * .75487767f)) / count;
            float a = 2 * PI * fract(angle + (i * count + k) * .61803399f);
            float radial = std::sqrt(z);
            V d = n * std::sqrt(1 - z);
            d[(axis + 1) % 3] = radial * std::cos(a);
            d[(axis + 2) % 3] = radial * std::sin(a);
            float dist = scene.radius;
            int other = scene.trace(Ray(start, d), dist);
            if (other < 0) {
                vis += 1;
                continue;
            }
            const Mat &m = scene.palette[scene.boxes[other].state];
            float occlusion = 1 - std::sqrt(dist / scene.radius);
            vis += 1 - occlusion;
            if (m.emit > 0)
                bounce += m.rgb * (m.emit * occlusion * occlusion * 6.5f);
        }
        out.ao += vis / count;
        out.bounce += bounce * (1.f / count);
    }
    if (hits) {
        float f = 1.f / hits;
        out.alpha = float(hits) / cam.spp;
        out.albedo = out.albedo * f;
        out.emitted = out.emitted * f;
        out.bounce = out.bounce * f;
        out.direct = out.direct * f;
        out.emission *= f;
        out.ao *= f;
        out.key *= f;
        out.rim *= f;
        out.normal = unit(out.normal);
    }
    return out;
}

using RowPixel = std::array<float, 8>;
// 只对同一表面上的照明样本做局部降噪，不滤过轮廓、材质或深度。
RowPixel resolve(const Camera &cam, const std::vector<Pixel> &data, int x, int y) {
    const Pixel &p = data[y * cam.w + x];
    if (p.alpha == 0)
        return {0, 0, 0, 0, 0, 0, -1, -1};
    V n = p.normal, view = cam.ray(x + .5f, y + .5f).d * (-1);
    float weight = 0, ao = 0, sun = 0, edge = 0;
    V bounce;
    float ndv = saturate(dot(n, view));
    float limit = min(12.f, 2.f / max(.08f, ndv)) * p.pixel + .01f;
    for (int j = max(0, y - 2); j <= min(cam.h - 1, y + 2); j++)
        for (int i = max(0, x - 2); i <= min(cam.w - 1, x + 2); i++) {
            const Pixel &q = data[j * cam.w + i];
            float dz = std::abs(p.depth - q.depth);
            if (q.alpha == 0 || dz > limit * 2 || dot(n, q.normal) < .93f)
                continue;
            float dist = float((x - i) * (x - i) + (y - j) * (y - j));
            float w = q.alpha / (1 + .42f * dist + dz / limit);
            weight += w;
            ao += q.ao * w;
            bounce += q.bounce * w;
            sun += q.key * w;
            edge += q.rim * w;
        }
    float inv = 1.f / max(weight, 1e-6f);
    ao = saturate(.22f * p.ao + .78f * ao * inv);
    bounce = bounce * inv;
    sun = .60f * p.key + .40f * sun * inv;
    edge = .52f * p.rim + .48f * edge * inv;
    float sky = .38f + .25f * n.y;
    float fresnel = std::pow(1 - ndv, 3.f);
    V irradiance = V{.86f, .83f, 1.19f} * (sky * (.09f + .91f * ao * ao)) +
                   V{.09f, .058f, .14f} * ((.26f + .74f * ndv) * ao) + bounce;
    V glint, filtered;
    auto illuminate = [&](const Light &lamp, float lit) {
        float d = saturate(dot(n, lamp.dir)) * lit;
        float h = saturate(dot(n, unit(view + lamp.dir)));
        filtered += lamp.color * d;
        glint += lamp.color * (d * (.006f * std::pow(h, 14.f) + .0085f * fresnel) * ao);
    };
    illuminate(key, sun);
    illuminate(rim, edge);
    glint += V{.005f, .009f, .021f} * (fresnel * ao * ao);
    V direct = p.direct * .68f + (p.albedo * filtered) * .32f;
    V c = p.albedo * irradiance + direct * (.70f + .30f * ao) + glint + p.emitted;
    return {c.x, c.y, c.z, p.alpha, p.emission, p.depth, float(p.group), float(p.state)};
}

int main(int argc, char **argv) try {
    if (argc != 4)
        throw std::runtime_error("usage: trace blocks.svol.gz colors.txt view.bin < camera.txt");
    static_assert(sizeof(RowPixel) == 32);
    const uint16_t one = 1;
    if (*reinterpret_cast<const unsigned char *>(&one) != 1)
        throw std::runtime_error("little endian CPU required");
    auto start = std::chrono::steady_clock::now();
    auto elapsed = [&]() {
        return std::chrono::duration<double>(std::chrono::steady_clock::now() - start).count();
    };
    Camera camera;
    camera.read();
    Scene scene;
    scene.load(argv[1], argv[2], camera.clip, camera.group);
    std::cerr << "boxes=" << scene.boxes.size() << " nodes=" << scene.nodes.size()
              << " build=" << elapsed() << "s\n";
    std::vector<Pixel> buffer(size_t(camera.w) * camera.h);
    std::ofstream output(argv[3], std::ios::binary);
    if (!output)
        throw std::runtime_error("cannot open output");
#pragma omp parallel for schedule(dynamic, 2)
    for (int y = 0; y < camera.h; y++)
        for (int x = 0; x < camera.w; x++)
            buffer[y * camera.w + x] = sample(scene, camera, x, y);
    std::vector<RowPixel> row(camera.w);
    for (int y = 0; y < camera.h; y++) {
        for (int x = 0; x < camera.w; x++)
            row[x] = resolve(camera, buffer, x, y);
        output.write(reinterpret_cast<const char *>(row.data()), row.size() * sizeof(RowPixel));
    }
    output.close();
    if (!output)
        throw std::runtime_error("output write failed");
    std::cerr << "rendered=" << camera.w << "x" << camera.h << " spp=" << camera.spp
              << " total=" << elapsed() << "s\n";
    return 0;
} catch (const std::exception &err) {
    std::cerr << "trace: " << err.what() << "\n";
    return 2;
}
