"""按线性光计算预览环境、雾和发光晕染。外景的光锥、天空不写入模型。"""

import numpy as np
from scipy.ndimage import gaussian_filter, map_coordinates
from PIL import Image
from . import debris

F = np.float32


def clamp(x):
    return np.clip(x, 0, 1)


def v(r, g, b):
    return np.array([r, g, b], dtype=F)


def smooth(a, b, x):
    u = clamp((x - a) / (b - a))
    return u * u * (3 - 2 * u)


def blur(image, sigma):
    # 散射在较低分辨率计算，避免大图上直接卷积几百个像素。
    level = 0
    shape = image.shape
    while sigma > 8 and min(image.shape[:2]) >= 16:
        h, w = image.shape[:2]
        a = image[: h // 2 * 2, : w // 2 * 2, ...]
        image = (a[::2, ::2] + a[1::2, ::2] + a[::2, 1::2] + a[1::2, 1::2]) * 0.25
        sigma *= 0.5
        level += 1
    result = gaussian_filter(image, (sigma, sigma), axes=(0, 1))
    if level:

        def up(plane):
            src = Image.fromarray(plane)
            return np.array(src.resize((shape[1], shape[0]), Image.Resampling.BILINEAR))

        if image.ndim == 3:
            result = np.dstack([up(result[:, :, i]) for i in range(image.shape[2])])
        else:
            result = up(result)
    return result


def grain(x, y, freq, seed):
    """确定性的三次插值云层。"""
    rng = np.random.default_rng(seed)
    tex = rng.standard_normal((256, 256), dtype=F)
    return map_coordinates(tex, (y * freq, x * freq), order=3, mode="grid-wrap")


def storm_sky(x, y):
    """云团围绕主体错动。远处保留方块状的低云轮廓。"""
    # 接近地平线的低频卷云，窄的透光边缘集中在躯壳周围。
    h, w = x.shape
    X = (x - 0.48) * (w / h)
    Y = y - 0.47
    curve = Y - 0.38 * X * X
    dx = 0.057 * grain(X, curve, 2.8, 311)
    dy = 0.061 * grain(X, curve, 3.4, 193)
    u = X + dx + 0.48 * Y
    t = curve + dy
    field = np.zeros_like(x)
    for i in range(7):
        f = 3.85 * 2.06**i
        field += (0.58**i) * grain(u, t * 1.7, f, 789413 + i)
    # 地平线、漩涡亮缘和暗紫天顶。
    key = np.exp(-((X + 0.41) ** 2 / 0.145 + (Y - 0.15) ** 2 / 0.035))
    ring = np.exp(-((np.hypot(X * 0.82, Y * 1.04) - 0.405) ** 2 / 0.018))
    rays = 0.22 + 0.70 * ring + 0.26 * key
    energy = smooth(-2.15, 2.18, field)
    clouds = (0.12 + 0.98 * energy**2) * (rays**2) * (0.14 + 0.83 * smooth(-0.47, 0.03, Y))
    ridge = np.exp(-((field - 0.83) ** 2) / 0.11) * (0.22 + 0.78 * energy)
    dense = 0.22 + 0.78 * smooth(-0.34, 0.45, Y)
    tonality = v(0.092, 0.122, 0.415) + dense[..., None] * v(0.39, 0.119, 0.22)
    sky = v(0.027, 0.035, 0.088) + tonality * (clouds + 0.10 * ridge * rays)[..., None]
    sky += (key * (0.042 + 0.56 * energy**2))[..., None] * v(0.86, 0.375, 0.125)
    sky += ((1.0 - key) * ring * (0.124 + 0.186 * energy))[..., None] * v(0.12, 0.31, 1.0)
    sky += ((0.4 + energy) * np.exp(-(((Y - 0.29) * 6) ** 2)))[..., None] * v(0.085, 0.025, 0.092)
    sky += (np.exp(-(((Y + 0.26) * 4.0) ** 2)) * (0.24 + 0.76 * energy))[..., None] * v(
        0.134, 0.141, 0.31
    )
    return sky


def studio(x, y):
    glow = np.exp(-2 * ((x - 0.55) ** 2 + (y - 0.64) ** 2))
    return v(0.25, 0.285, 0.37) + glow[..., None] * v(0.44, 0.46, 0.48)


def encode(rgb):
    # 高光保留色相，避免蛙明灯和牙齿变成连续纯白区。
    rgb = np.maximum(rgb, 0.0)
    mapped = np.where(rgb < 0.46, rgb, 0.46 + 0.54 * (1.0 - np.exp(-np.maximum(0, rgb - 0.46) / 0.54)))
    srgb = np.where(mapped < 0.0031308, mapped * 12.92, 1.055 * mapped ** (1 / 2.4) - 0.055)
    return Image.fromarray(np.round(255 * clamp(srgb)).astype(np.uint8))


def develop(raw, camera, meta, mode):
    h, w = raw.shape[:2]
    y, x = np.mgrid[:h, :w].astype(F)
    x = (x + 0.5) / w
    y = (y + 0.5) / h
    rgb = raw[:, :, :3].copy()
    alpha = raw[:, :, 3:4]
    emission = raw[:, :, 4:5]
    depth = raw[:, :, 5]
    interior = mode in ("inside", "vault", "core", "section", "cut")
    drama = mode == "storm"
    if drama:
        background = storm_sky(x, y)
        tint = v(0.58, 0.58, 0.88)
    elif interior:
        background = v(0.008, 0.004, 0.019)
        tint = v(1.14, 0.51, 1.0)
    else:
        background = studio(x, y)
        tint = v(0.86, 0.89, 1.04)
    strength = 0.53 if drama else 0.90
    rgb *= (1 - emission) * tint + emission * strength
    if mode in ("inside", "vault"):
        rgb += v(0.057, 0.002, 0.037) * clamp(depth[..., None] / 521) ** 1.5
        rgb += rgb * v(1.1, 0.035, 0.33)
    if drama:
        # 距离雾和顶灯强调前后遮挡，光只来自预览。
        mist = smooth(4100, 6900, depth) ** 2
        rgb += mist[..., None] * v(0.008, 0.011, 0.034)
        halo = blur(1.0 - alpha[:, :, 0], h * 0.006) * smooth(0.0, 0.74, abs(x - 0.5) + abs(y - 0.46))
        rgb += halo[..., None] * v(0.03, 0.042, 0.122)
    scene = rgb * alpha + (1.0 - alpha) * background
    bright = np.minimum(rgb, 1.4) * emission * alpha
    for scale, factor in ((0.0015, 0.13), (0.005, 0.22), (0.021, 0.17)):
        scene += blur(bright, max(0.55, scale * h)) * factor
    if drama or mode == "heads":
        for g in meta["groups"]:
            if "eye" not in g:
                continue
            u, d, z = camera.project(g["eye"], w, h)
            r = np.hypot(x * w - u, y * h - d) / h
            radius = 0.007 if drama else 0.034
            glow = 0.24 * np.exp(-((r / radius) ** 2)) + 0.073 * np.exp(-r / (radius * 1.6))
            scene += glow[..., None] * v(1.0, 0.012, 0.87)
    if drama:
        scene = beams(scene, x, y, depth, meta, camera)
        scene *= (1 - 0.37 * smooth(0.43, 0.7, np.hypot(x - 0.50, y - 0.53)))[..., None]
    return encode(scene)


def beams(scene, x, y, depth, meta, camera):
    """仅主图里的牵引光示意。窄端锚在三枚方眼，使用实际模型深度作遮挡。"""
    h, w = depth.shape
    targets = [(-2930, -2090, 2480), (-1490, -3000, 2730), (2850, -2120, 2550)]
    eyes = [g["eye"] for g in meta["groups"] if "eye" in g]
    scene = debris.field(scene, depth, camera, eyes, targets)
    for i, (origin, p) in enumerate(zip(eyes, targets)):
        u, v0, d = camera.project(origin, w, h)
        a, b, e = camera.project(p, w, h)
        ux, uy = F((a - u) / h), F((b - v0) / h)
        norm = np.hypot(ux, uy)
        ux, uy = ux / norm, uy / norm
        dx = x * (w / h) - F(u / h)
        dy = y - F(v0 / h)
        t = ux * dx + uy * dy
        r = ux * dy - uy * dx
        radius = 0.0026 + 0.131 * np.maximum(0, t)
        fraction = r / radius
        edge = np.abs(fraction)
        ray_d = d * e / (e + (d - e) * np.maximum(t / norm, 0))
        # 同一视线上先经过前半锥，再遇到遮挡物，避免在弯臂上形成生硬切线。
        half_depth = 13 + np.maximum(t, 0) * 826
        visible = np.where(depth == 0, 1, smooth(-half_depth, half_depth, depth - ray_d + 25))
        # 轻的体积散射保留光束背后方齿的间隙。
        density = (0.214 + 0.52 * np.exp(-3.2 * t.clip(min=0))) * smooth(0, 0.006, t)
        edgefade = 1.0 - smooth(0.964, 1.03, edge)
        stencil = visible * density * edgefade
        inner = np.exp(-2.6 * edge**2)
        light = stencil * (0.21 + 0.79 * inner)
        falloff = visible * smooth(0, 0.02, t) * np.exp(-1.7 * edge**2) * 0.10
        bands = 0.026 * np.sin(15 * fraction + 2) + 0.023 * np.cos(7 * fraction + 2 * i)
        hue = np.array([0.29, 0.08, 1.2], dtype=F)
        scene += (light * (1 + bands) + falloff)[..., None] * hue
        scene += (stencil * (0.22 + 0.5 * inner) * np.exp(-10 * np.maximum(t, 0)))[..., None] * v(
            0.73, 0.046, 0.45
        )
    return scene
