# -*- coding: utf-8 -*-
"""Shared image helpers for the RWX realistic-art pipeline.

Used by prepare_sources.py (raw render -> layered art-src) and export_stylepack.py.
"""
import io
import numpy as np
from PIL import Image, ImageFilter
from scipy import ndimage as ndi

CANVAS = 512


def _resize_rgb_for_matte(im, max_side=1024):
    im = im.convert('RGB')
    if max(im.size) > max_side:
        s = max_side / max(im.size)
        im = im.resize((max(1, round(im.width * s)), max(1, round(im.height * s))), Image.LANCZOS)
    return im


def extract_rgba(src, t0=0.055, t1=0.26, bg_sigma_frac=0.05, core_th=0.55, keep_frac=0.012,
                 dilate_px=3, verbose=False):
    """Remove a solid magenta (#FF00FF-ish) background from an AI render; returns trimmed RGBA."""
    if isinstance(src, Image.Image):
        im = _resize_rgb_for_matte(src)
    else:
        im = _resize_rgb_for_matte(Image.open(src))
    C = np.asarray(im, dtype=np.float32) / 255.0
    H, W = C.shape[:2]
    R, G, B = C[..., 0], C[..., 1], C[..., 2]
    sigma = max(18.0, min(H, W) * bg_sigma_frac)

    # background seed: magenta connected to border
    seed = ((R - G) > 0.16) & ((B - G) > 0.08) & (R > 0.38)
    lab, n = ndi.label(seed)
    if n == 0:
        raise RuntimeError('no magenta background found')
    border_ids = np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]]))
    border_ids = border_ids[border_ids != 0]
    sizes = ndi.sum(seed, lab, index=np.arange(1, n + 1))
    keep_ids = set(int(i) for i in border_ids)
    keep_ids.add(int(np.argmax(sizes)) + 1)
    bg = np.isin(lab, list(keep_ids))
    b = bg.astype(np.float32)

    def gauss(a):
        return ndi.gaussian_filter(a, sigma=sigma, mode='nearest')

    wb = gauss(b)
    Bf = np.stack([gauss(C[..., c] * b) / np.maximum(wb, 1e-4) for c in range(3)], axis=-1)
    med = np.median(C[bg], axis=0)
    Bf[wb < 0.02] = med

    d = np.sqrt(np.mean((C - Bf) ** 2, axis=-1))
    a = np.clip((d - t0) / (t1 - t0), 0, 1)
    a = a * a * (3 - 2 * a)

    # magenta = both red and blue high with green low; red/yellow stay untouched
    m = np.minimum(R, B) - G
    gate = np.clip((0.22 - m) / 0.10, 0, 1)
    a = a * gate

    core = a > core_th
    lab2, n2 = ndi.label(core)
    if n2 == 0:
        raise RuntimeError('empty matte')
    areas = ndi.sum(core, lab2, index=np.arange(1, n2 + 1))
    mx = float(areas.max())
    keep = np.where(areas >= max(120.0, keep_frac * mx))[0] + 1
    core = np.isin(lab2, keep)
    core = ndi.binary_fill_holes(core)
    support = ndi.binary_dilation(core, iterations=dilate_px)
    a = a * np.clip(ndi.gaussian_filter(support.astype(np.float32), 0.7, mode='nearest') * 1.6, 0, 1)
    a = np.where(ndi.binary_dilation(core, iterations=dilate_px + 3), a, 0.0)
    a[a < 0.012] = 0.0

    aa = np.maximum(a, 0.03)[..., None]
    F = np.clip((C - (1 - aa) * Bf) / aa, 0, 1)
    mf = np.minimum(F[..., 0], F[..., 2]) - F[..., 1]
    ex = np.clip(mf, 0, None)
    k = np.clip((ex - 0.015) / np.maximum(mf, 1e-4), 0, 1) * 0.9
    F[..., 0] = np.clip(F[..., 0] - ex * k, 0, 1)
    F[..., 2] = np.clip(F[..., 2] - ex * k * 0.9, 0, 1)
    F[a == 0] = 0

    ys, xs = np.where(a > 0.02)
    y0, y1, x0, x1 = int(ys.min()), int(ys.max()) + 1, int(xs.min()), int(xs.max()) + 1
    out = np.zeros((y1 - y0, x1 - x0, 4), dtype=np.float32)
    out[..., :3] = F[y0:y1, x0:x1]
    out[..., 3] = a[y0:y1, x0:x1]
    rgba = (np.clip(out, 0, 1) * 255.0 + 0.5).astype(np.uint8)
    if verbose:
        print(f'  matte: {W}x{H} -> {x1-x0}x{y1-y0}')
    return Image.fromarray(rgba, 'RGBA')


def fit_rgba(im, max_w, max_h):
    """Scale RGBA so it fits inside (max_w, max_h), using premultiplied-alpha Lanczos."""
    w, h = im.size
    s = min(max_w / w, max_h / h)
    nw, nh = max(1, round(w * s)), max(1, round(h * s))
    if nw == w and nh == h:
        return im
    arr = np.asarray(im, dtype=np.float32) / 255.0
    a = arr[..., 3:4]
    pm = np.concatenate([arr[..., :3] * a, a], axis=-1)
    chans = []
    for c in range(4):
        ch = Image.fromarray(pm[..., c].astype(np.float32), 'F').resize((nw, nh), Image.LANCZOS)
        chans.append(np.asarray(ch, dtype=np.float32))
    pm2 = np.stack(chans, axis=-1)
    a2 = np.clip(pm2[..., 3:4], 0, 1)
    rgb2 = np.where(a2 > 1e-4, pm2[..., :3] / np.maximum(a2, 1e-4), 0.0)
    out = np.concatenate([np.clip(rgb2, 0, 1), a2], axis=-1)
    return Image.fromarray((out * 255.0 + 0.5).astype(np.uint8), 'RGBA')


def place_on_canvas(content, canvas=CANVAS, center=None, top=None, bottom=None, left=None):
    """Place trimmed RGBA content on a transparent square canvas. center=(x,y) or edge anchors."""
    c = Image.new('RGBA', (canvas, canvas), (0, 0, 0, 0))
    w, h = content.size
    if center is not None:
        x, y = center[0] - w / 2.0, center[1] - h / 2.0
    else:
        x = (left if left is not None else (canvas - w) / 2.0)
        y = (top if top is not None else (canvas - h if bottom is None else bottom - h))
    c.alpha_composite(content, (int(round(x)), int(round(y))))
    return c


def bbox_alpha(im, threshold=8):
    a = np.asarray(im.getchannel('A'))
    ys, xs = np.where(a > threshold)
    if len(xs) == 0:
        return (0, 0, im.width, im.height)
    return (int(xs.min()), int(ys.min()), int(xs.max()) + 1, int(ys.max()) + 1)


def alpha_bbox_stats(im, threshold=8):
    x0, y0, x1, y1 = bbox_alpha(im, threshold)
    return {'x': x0, 'y': y0, 'w': x1 - x0, 'h': y1 - y0, 'maxDim': max(x1 - x0, y1 - y0),
            'margin': min(x0, y0, im.width - x1, im.height - y1)}


def _blur_premul(arr, sigma):
    """Gaussian blur (premultiplied alpha) of a float RGBA array in 0..1. Returns (premul, alpha)."""
    a = arr[..., 3:4]
    pm = np.concatenate([arr[..., :3] * a, a], axis=-1)
    out = np.empty_like(pm)
    for c in range(4):
        out[..., c] = ndi.gaussian_filter(pm[..., c], sigma=sigma, mode='nearest')
    return out


def enhance_rgba(im, sharp_amt=0.65, sharp_sigma=1.1, clarity_amt=0.16, clarity_sigma=12.0,
                 sat=1.12, contrast=0.06):
    """P1.1 detail pass for 512px masters: local contrast + unsharp + saturation + mild S-curve.

    RGB only; alpha and silhouette are never changed. Blurring happens in premultiplied space so
    transparent pixels cannot bleed color into the edges.
    """
    arr = np.asarray(im, dtype=np.float32) / 255.0
    rgb = arr[..., :3]
    alpha = arr[..., 3:4]
    mask = np.clip((alpha - 0.02) / 0.2, 0.0, 1.0)
    # large-radius local contrast (clarity)
    low = _blur_premul(arr, clarity_sigma)
    a2 = np.maximum(low[..., 3:4], 1e-4)
    low_rgb = np.where(low[..., 3:4] > 1e-4, low[..., :3] / a2, 0.0)
    rgb2 = np.clip(rgb + (rgb - low_rgb) * clarity_amt, 0.0, 1.0)
    # fine unsharp mask
    tmp = np.concatenate([rgb2, alpha], axis=-1)
    low2 = _blur_premul(tmp, sharp_sigma)
    a3 = np.maximum(low2[..., 3:4], 1e-4)
    low2_rgb = np.where(low2[..., 3:4] > 1e-4, low2[..., :3] / a3, 0.0)
    rgb3 = np.clip(rgb2 + (rgb2 - low2_rgb) * sharp_amt, 0.0, 1.0)
    # saturation
    lum = (0.2126 * rgb3[..., 0] + 0.7152 * rgb3[..., 1] + 0.0722 * rgb3[..., 2])[..., None]
    rgb3 = np.clip(lum + (rgb3 - lum) * sat, 0.0, 1.0)
    # mild S-curve contrast
    rgb3 = np.clip(rgb3 + contrast * (rgb3 - 0.5) * (1.0 - np.abs(2.0 * rgb3 - 1.0)), 0.0, 1.0)
    out_rgb = rgb * (1.0 - mask) + rgb3 * mask
    out = np.concatenate([np.clip(out_rgb, 0.0, 1.0), alpha], axis=-1)
    return Image.fromarray((out * 255.0 + 0.5).astype(np.uint8), 'RGBA')


def sharpen_resampled(im, amount=0.65, sigma=0.75, sat=1.05):
    """Post-resample crispness pass for small LODs (128..16px). Alpha untouched."""
    if amount <= 0.0:
        return im
    arr = np.asarray(im, dtype=np.float32) / 255.0
    rgb = arr[..., :3]
    alpha = arr[..., 3:4]
    mask = np.clip((alpha - 0.02) / 0.2, 0.0, 1.0)
    low = _blur_premul(arr, sigma)
    a2 = np.maximum(low[..., 3:4], 1e-4)
    low_rgb = np.where(low[..., 3:4] > 1e-4, low[..., :3] / a2, 0.0)
    rgb2 = np.clip(rgb + (rgb - low_rgb) * amount, 0.0, 1.0)
    lum = (0.2126 * rgb2[..., 0] + 0.7152 * rgb2[..., 1] + 0.0722 * rgb2[..., 2])[..., None]
    rgb2 = np.clip(lum + (rgb2 - lum) * sat, 0.0, 1.0)
    out_rgb = rgb * (1.0 - mask) + rgb2 * mask
    out = np.concatenate([np.clip(out_rgb, 0.0, 1.0), alpha], axis=-1)
    return Image.fromarray((out * 255.0 + 0.5).astype(np.uint8), 'RGBA')


# ---------------------------------------------------------------- team mask + tint
def team_mask_rgba(layer_rgba):
    """Extract a team-color mask from green/cyan emissive pixels. Returns RGBA mask (white + alpha)."""
    arr = np.asarray(layer_rgba, dtype=np.float32)
    R, G, B, A = arr[..., 0], arr[..., 1], arr[..., 2], arr[..., 3]
    # green-dominant bright pixels (emerald glow, team stripes, energy cores)
    dom = np.minimum(R * 1.08, B * 1.02)  # max allowed red/blue relative to green
    m = np.clip((G - np.maximum(R * 1.12, B * 1.06) - 12.0) / 78.0, 0.0, 1.0)
    m = np.where(G > 95.0, m, 0.0)
    a = (m * A).clip(0, 255)
    out = np.zeros_like(arr, dtype=np.uint8)
    out[..., 0:3] = 255
    out[..., 3] = (a + 0.5).astype(np.uint8)
    return Image.fromarray(out, 'RGBA')


def mask_coverage_percent(mask_rgba):
    a = np.asarray(mask_rgba.getchannel('A'), dtype=np.float32) / 255.0
    return float(a.mean() * 100.0)


# team palette matches PlayerTeam defaults: #00ff00,#d02013,#0463f3,#ffff40,#00ffff,#d0f8f7,#000000,#ff00ea,#ff7f18,#9368c4
TEAM_COLORS = [
    (0x00, 0xFF, 0x00), (0xD0, 0x20, 0x13), (0x04, 0x63, 0xF3), (0xFF, 0xFF, 0x40), (0x00, 0xFF, 0xFF),
    (0xD0, 0xF8, 0xF7), (0x00, 0x00, 0x00), (0xFF, 0x00, 0xEA), (0xFF, 0x7F, 0x18), (0x93, 0x68, 0xC4),
]


def tint_arrays(base_rgba, mask_rgba, team_rgb):
    """Luminance-preserving mask tint. MUST stay in sync with StylePackTint.kt."""
    b = np.asarray(base_rgba, dtype=np.float32)
    m = np.asarray(mask_rgba.getchannel('A'), dtype=np.float32) / 255.0
    out = b.copy()
    if m.max() <= 0.0:
        return out
    rgb = b[..., :3]
    lum = (0.2126 * rgb[..., 0] + 0.7152 * rgb[..., 1] + 0.0722 * rgb[..., 2]) / 255.0
    k = 0.55 + 1.05 * lum
    tr = np.clip(team_rgb[0] * k, 0, 255)
    tg = np.clip(team_rgb[1] * k, 0, 255)
    tb = np.clip(team_rgb[2] * k, 0, 255)
    out[..., 0] = rgb[..., 0] * (1 - m) + tr * m
    out[..., 1] = rgb[..., 1] * (1 - m) + tg * m
    out[..., 2] = rgb[..., 2] * (1 - m) + tb * m
    return out


def tinted_pil(base_rgba, mask_rgba, team_rgb):
    arr = tint_arrays(base_rgba, mask_rgba, team_rgb)
    return Image.fromarray(np.clip(arr + 0.5, 0, 255).astype(np.uint8), 'RGBA')


def make_shadow_rgba(body_rgba, blur=9.0, opacity=0.42, offset=(3, 3)):
    """Soft black shadow from the body's alpha footprint (same canvas size)."""
    a = np.asarray(body_rgba.getchannel('A'), dtype=np.float32) / 255.0
    blur_a = ndi.gaussian_filter(a, sigma=blur, mode='constant')
    blur_a = ndi.shift(blur_a, shift=(offset[1], offset[0]), order=1, mode='constant', cval=0.0)
    out = np.zeros((body_rgba.height, body_rgba.width, 4), dtype=np.uint8)
    out[..., 3] = np.clip(blur_a * opacity * 255.0 + 0.5, 0, 255).astype(np.uint8)
    return Image.fromarray(out, 'RGBA')


def compose_rgba(canvas_size, layers, team_rgb=None):
    """layers: list of (rgba_pil, team_mask_pil_or_None) in z-order (low -> high)."""
    out = Image.new('RGBA', (canvas_size, canvas_size), (0, 0, 0, 0))
    for im, mask in layers:
        if team_rgb is not None and mask is not None:
            im = tinted_pil(im, mask, team_rgb)
        out.alpha_composite(im)
    return out


def checker_bg(w, h, a=(238, 241, 237), b=(222, 228, 222), s=16):
    arr = np.empty((h, w, 3), dtype=np.uint8)
    yy, xx = np.mgrid[0:h, 0:w]
    cells = ((xx // s) + (yy // s)) % 2
    arr[...] = np.array(a, dtype=np.uint8)
    arr[cells == 1] = np.array(b, dtype=np.uint8)
    return Image.fromarray(arr, 'RGB')


def flatten_on(im_rgba, bg_rgb=(244, 246, 243), checker=False):
    if checker:
        bg = checker_bg(im_rgba.width, im_rgba.height).convert('RGBA')
    else:
        bg = Image.new('RGBA', im_rgba.size, tuple(bg_rgb) + (255,))
    bg.alpha_composite(im_rgba)
    return bg.convert('RGB')


def save_png(im, path, optimize=True):
    import os
    os.makedirs(os.path.dirname(path), exist_ok=True)
    im.save(path, 'PNG', optimize=optimize, compress_level=9)


def png_bytes(im, optimize=True):
    buf = io.BytesIO()
    im.save(buf, 'PNG', optimize=optimize, compress_level=9)
    return buf.getvalue()
