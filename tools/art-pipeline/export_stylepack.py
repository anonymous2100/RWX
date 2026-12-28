# -*- coding: utf-8 -*-
"""Export the realistic style pack from art-src/units/*/unit.json.

P1.1: detail-enhanced masters, 6-level LOD ladder (512..16 px) and zoom-adaptive runtime selection.

Outputs
  art-export/realistic/units/<unitId>/{role}@{lod}.png (+ .team@{lod}.png, shadow@{lod}.png, icon.png)
  art-export/realistic/overrides/<unitId>.ini
  art-export/realistic/atlases/units@{lod}.png + .json (one atlas per LOD, layers only)
  art-export/realistic/manifest.json, validation-report.json, validation-report.md
  assets/stylepacks/realistic/{manifest.json, units/<unitId>/{unit.json, *@0..5.png, icon.png}}
  art-src/units/<unitId>/{preview*.png, icon.png} (refreshed from the enhanced masters for QA)
"""
import datetime
import json
import os
import shutil
import sys
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import imgproc as ip  # noqa: E402

ROOT = r'D:\001_Codes\RWX'
SRC_ROOT = os.path.join(ROOT, 'art-src', 'units')
EXPORT_ROOT = os.path.join(ROOT, 'art-export', 'realistic')
PACK_ROOT = os.path.join(ROOT, 'assets', 'stylepacks', 'realistic')

# LOD ladder. LOD0..3 follow P0 (512/256/128/64); LOD4/5 (32/16) keep minification <= ~2x
# at far camera zoom (min zoom makes a tank ~8-14 screen px).
LODS = [(0, 512), (1, 256), (2, 128), (3, 64), (4, 32), (5, 16)]
DEFAULT_LOD = 1  # runtime textures applied at parse time; zoom policy switches between all lods
PACK_VERSION = '0.2.0-p1.1'
PACK_NAME = 'Realistic Sci-Fi Style Pack (P1.1 detail pass)'

# Post-resample sharpening per LOD index (applied after LANCZOS downscale; 0 disables).
POST_SHARPEN = {
    0: None,
    1: (0.32, 0.75),
    2: (0.55, 0.75),
    3: (0.72, 0.72),
    4: (0.68, 0.62),
    5: (0.50, 0.50),
}


def resize_rgba(im, size):
    if im.size == (size, size):
        return im.copy()
    import numpy as np
    arr = np.asarray(im, dtype=np.float32) / 255.0
    a = arr[..., 3:4]
    pm = np.concatenate([arr[..., :3] * a, a], axis=-1)
    chans = []
    for c in range(4):
        ch = Image.fromarray(pm[..., c].astype(np.float32), 'F').resize((size, size), Image.LANCZOS)
        chans.append(np.asarray(ch, dtype=np.float32))
    pm2 = np.stack(chans, axis=-1)
    a2 = np.clip(pm2[..., 3:4], 0, 1)
    rgb2 = np.where(a2 > 1e-4, pm2[..., :3] / np.maximum(a2, 1e-4), 0.0)
    out = np.concatenate([np.clip(rgb2, 0, 1), a2], axis=-1)
    return Image.fromarray((out * 255.0 + 0.5).astype(np.uint8), 'RGBA')


def export_lod(im_enhanced, size, lod):
    """Resize the enhanced master to `size` and apply LOD-specific post sharpening."""
    out = resize_rgba(im_enhanced, size)
    post = POST_SHARPEN.get(lod)
    if post:
        out = ip.sharpen_resampled(out, amount=post[0], sigma=post[1], sat=1.04)
    return out


def pack_atlas(files, out_png, out_json, max_width=2048, pad=4):
    """files: list of (name, path). Returns placement meta."""
    items = []
    for name, path in files:
        im = Image.open(path).convert('RGBA')
        items.append((name, im))
    x = pad
    y = pad
    row_h = 0
    placements = {}
    for name, im in items:
        if x + im.width + pad > max_width:
            x = pad
            y += row_h + pad
            row_h = 0
        placements[name] = (x, y, im.width, im.height)
        x += im.width + pad
        row_h = max(row_h, im.height)
    total_h = y + row_h + pad
    h_pow = 16
    while h_pow < total_h and h_pow < 4096:
        h_pow *= 2
    atlas = Image.new('RGBA', (max_width, h_pow), (0, 0, 0, 0))
    for name, im in items:
        px, py, _, _ = placements[name]
        atlas.alpha_composite(im, (px, py))
    ip.save_png(atlas, out_png, optimize=True)
    meta = {
        'image': os.path.basename(out_png), 'size': [max_width, h_pow], 'format': 'RGBA8888 straight alpha',
        'regions': {name: {'x': v[0], 'y': v[1], 'w': v[2], 'h': v[3]} for name, v in placements.items()},
    }
    json.dump(meta, open(out_json, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    return meta


def refresh_art_src_qa(uid, src_dir, src, enhanced):
    """Rewrite art-src previews/icon from the enhanced masters so QA images match runtime art."""
    layers = src['layers']
    canvas = ip.CANVAS
    entries = sorted(layers, key=lambda l: l['z'])

    def composite(team_rgb=None, only=None, include_wreak=False):
        parts = []
        for layer in entries:
            if layer['role'] == 'wreak' and not include_wreak:
                continue
            if only and layer['id'] not in only:
                continue
            im = enhanced[layer['id']]
            mask = None
            tm = layer.get('masks', {}).get('team')
            if tm:
                mask = Image.open(os.path.join(src_dir, tm)).convert('RGBA')
            parts.append((im, mask))
        return ip.compose_rgba(canvas, parts, team_rgb=team_rgb)

    alive = composite()
    x0, y0, x1, y1 = ip.bbox_alpha(alive)
    crop = alive.crop((x0, y0, x1, y1))
    icon_content = ip.fit_rgba(crop, 112, 112)
    icon = ip.place_on_canvas(icon_content, 128, center=(64, 64))
    ip.save_png(icon, os.path.join(src_dir, 'icon.png'))
    ip.save_png(ip.flatten_on(alive, (240, 243, 239)), os.path.join(src_dir, 'preview.png'))
    ip.save_png(ip.flatten_on(composite(team_rgb=ip.TEAM_COLORS[1]), (240, 243, 239)),
                os.path.join(src_dir, 'preview_team_red.png'))
    ip.save_png(ip.flatten_on(composite(team_rgb=ip.TEAM_COLORS[2]), (240, 243, 239)),
                os.path.join(src_dir, 'preview_team_blue.png'))
    ip.save_png(ip.flatten_on(composite(include_wreak=True, only={'wreak'}), (240, 243, 239)),
                os.path.join(src_dir, 'preview_wreak.png'))
    return icon


def main():
    os.makedirs(EXPORT_ROOT, exist_ok=True)
    os.makedirs(os.path.join(PACK_ROOT, 'units'), exist_ok=True)
    unit_dirs = sorted(d for d in os.listdir(SRC_ROOT) if os.path.isdir(os.path.join(SRC_ROOT, d)))
    lod_sizes = [s for _, s in LODS]
    report = {'generatedAt': datetime.date.today().isoformat(), 'pack': 'realistic', 'version': PACK_VERSION,
              'defaultLod': DEFAULT_LOD, 'lods': {str(l): s for l, s in LODS}, 'units': {}}
    export_manifest = {'schemaVersion': 2, 'id': 'realistic', 'name': PACK_NAME,
                       'version': PACK_VERSION, 'defaultLod': DEFAULT_LOD, 'lods': lod_sizes,
                       'canvas': ip.CANVAS, 'units': [], 'unitMeta': {}}
    atlas_files = {lod: [] for lod, _ in LODS}
    overlay_files = {lod: [] for lod, _ in LODS}
    all_ok = True
    total_checks = 0
    passed_checks = 0
    for uid in unit_dirs:
        src_dir = os.path.join(SRC_ROOT, uid)
        src = json.load(open(os.path.join(src_dir, 'unit.json'), encoding='utf-8'))
        checks = []

        def check(name, ok, detail=''):
            checks.append({'name': name, 'ok': bool(ok), 'detail': str(detail)})

        exp_dir = os.path.join(EXPORT_ROOT, 'units', uid)
        os.makedirs(exp_dir, exist_ok=True)
        layers = sorted(src['layers'], key=lambda l: l['z'])
        check('has_body_layer', any(l['role'] == 'body' for l in layers))
        world_scale512 = float(src['world']['worldScale'])
        content_box = src['canvas']['contentBox']
        check('content_bbox_margin_ge_6pct', content_box[2] >= int(512 * 0.06) - 1, f"margin={content_box[2]}px")

        # ---- source LOD0 asset sanity (art-src layer = raw 512px master)
        enhanced = {}
        for layer in layers:
            im = Image.open(os.path.join(src_dir, layer['file'])).convert('RGBA')
            check(f"layer_{layer['id']}_size_512", im.size == (512, 512), im.size)
            st = ip.alpha_bbox_stats(im)
            check(f"layer_{layer['id']}_margin_ge_6pct", st['margin'] >= int(512 * 0.06) - 1, f"margin={st['margin']}px")
            a = im.getchannel('A')
            corners = [a.getpixel((0, 0)), a.getpixel((511, 0)), a.getpixel((0, 511)), a.getpixel((511, 511))]
            check(f"layer_{layer['id']}_corners_transparent", max(corners) == 0, corners)
            tm = layer['masks'].get('team')
            if tm:
                mt = Image.open(os.path.join(src_dir, tm)).convert('RGBA')
                check(f"layer_{layer['id']}_mask_size", mt.size == im.size, mt.size)
            # P1.1 detail pass for the 512px master (masters stay untouched in art-src)
            enhanced[layer['id']] = ip.enhance_rgba(im)

        # ---- refresh QA previews/icons in art-src from enhanced masters
        icon_enh = refresh_art_src_qa(uid, src_dir, src, enhanced)
        ip.save_png(icon_enh, os.path.join(exp_dir, 'icon.png'))

        # ---- export LODs
        for layer in layers:
            eim = enhanced[layer['id']]
            tm = layer['masks'].get('team')
            mask_src = Image.open(os.path.join(src_dir, tm)).convert('RGBA') if tm else None
            for lod, size in LODS:
                out_im = export_lod(eim, size, lod)
                fn = f"{layer['role']}@{lod}.png"
                out_path = os.path.join(exp_dir, fn)
                ip.save_png(out_im, out_path)
                check(f"export_{layer['role']}_lod{lod}_size", out_im.size == (size, size), out_im.size)
                atlas_files[lod].append((f"{uid}/{fn}", out_path))
                if layer['role'] in ('body', 'turret', 'barrel') and lod == DEFAULT_LOD:
                    overlay_files[lod].append((f"{uid}/{fn}", out_path))
                if tm:
                    out_m = resize_rgba(mask_src, size)
                    ip.save_png(out_m, os.path.join(exp_dir, f"{layer['role']}.team@{lod}.png"))
        # shadow (resized from art-src shadow, not enhanced)
        sh = Image.open(os.path.join(src_dir, src['shadow'])).convert('RGBA')
        for lod, size in LODS:
            ip.save_png(resize_rgba(sh, size), os.path.join(exp_dir, f"shadow@{lod}.png"))

        # ---- runtime unit.json + copy all LOD assets into the runtime pack
        rt_dir = os.path.join(PACK_ROOT, 'units', uid)
        if os.path.isdir(rt_dir):
            shutil.rmtree(rt_dir)
        os.makedirs(rt_dir, exist_ok=True)
        rt_layers = []
        runtime_expected = []
        for layer in layers:
            entry = {'id': layer['id'], 'role': layer['role'], 'z': layer['z'],
                     'rotatesWith': layer['rotatesWith'], 'fileBase': layer['role']}
            if layer['masks'].get('team'):
                entry['teamMaskBase'] = f"{layer['role']}.team"
            rt_layers.append(entry)
            for lod, size in LODS:
                for suffix in ['', '.team'] if layer['masks'].get('team') else ['']:
                    name = f"{layer['role']}{suffix}@{lod}.png"
                    runtime_expected.append((name, size))
        for lod, size in LODS:
            runtime_expected.append((f"shadow@{lod}.png", size))
        for name, size in runtime_expected:
            srcfile = os.path.join(exp_dir, name)
            dstfile = os.path.join(rt_dir, name)
            if os.path.isfile(srcfile):
                shutil.copyfile(srcfile, dstfile)
            check(f"runtime_file_{name}", os.path.isfile(dstfile), dstfile)
        ip.save_png(icon_enh, os.path.join(rt_dir, 'icon.png'))

        world_size = round(ip.CANVAS * world_scale512, 4)
        check('world_size_positive', world_size > 0, world_size)
        entry_type = 'classic' if src['source']['type'] == 'classic' else 'ini'
        rt = {
            'schemaVersion': 2,
            'unitId': uid,
            'runtimeName': src['runtimeName'],
            'rig': src['rig'],
            'entryType': entry_type,
            'defaultLod': DEFAULT_LOD,
            'worldSize': world_size,
            'turretWorldSize': world_size,
            'lods': lod_sizes,
            'canvas': ip.CANVAS,
            'anchor': src['anchor'],
            'layers': rt_layers,
            'shadowBase': 'shadow',
            'icon': 'icon.png',
            'building': bool(src.get('building')),
        }
        json.dump(rt, open(os.path.join(rt_dir, 'unit.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
        export_manifest['units'].append(uid)
        export_manifest['unitMeta'][uid] = {
            'name': src.get('unitId'), 'entryType': entry_type, 'rig': src['rig'],
            'worldScale': world_scale512, 'worldSize': world_size,
            'layers': [l['role'] for l in layers], 'building': bool(src.get('building')),
        }

        # ---- INI override for reference (INI units only)
        if entry_type == 'ini':
            ov_dir = os.path.join(EXPORT_ROOT, 'overrides')
            os.makedirs(ov_dir, exist_ok=True)
            lines = ['# Generated by tools/art-pipeline/export_stylepack.py - realistic style pack graphics override',
                     '# Reference only: the runtime applies these values from units/<unitId>/unit.json and P1.',
                     '[graphics]', 'total_frames : 1']

            def lod_file(role, lod=DEFAULT_LOD):
                return f"stylepacks/realistic/units/{uid}/{role}@{lod}.png"

            lines.append(f"image : {lod_file('body')}")
            lines.append(f"image_turret : {lod_file('turret')}")
            lines.append(f"image_wreak : {lod_file('wreak')}")
            lines.append(f"image_shadow : stylepacks/realistic/units/{uid}/shadow@{DEFAULT_LOD}.png")
            lines.append(f"imageScale : {round(world_size / lod_sizes[DEFAULT_LOD], 6)}")
            lines.append(f"turretImageScale : {round(world_size / lod_sizes[DEFAULT_LOD], 6)}")
            open(os.path.join(ov_dir, f'{uid}.ini'), 'w', encoding='utf-8').write('\n'.join(lines) + '\n')

        ok = all(c['ok'] for c in checks)
        all_ok = all_ok and ok
        total_checks += len(checks)
        passed_checks += sum(1 for c in checks if c['ok'])
        report['units'][uid] = {'ok': ok, 'checks': checks}
        print(f"{uid:14s} entry={entry_type:7s} layers={len(layers)} worldSize={world_size:.2f}px "
              f"defaultLod={DEFAULT_LOD}({lod_sizes[DEFAULT_LOD]}px) checks={sum(1 for c in checks if c['ok'])}/{len(checks)} ok={ok}")
        for c in checks:
            if not c['ok']:
                print(f"   FAIL {uid}.{c['name']}: {c['detail']}")

    # ---- atlases (all LODs, layers only) + default overlay atlas
    atlas_dir = os.path.join(EXPORT_ROOT, 'atlases')
    os.makedirs(atlas_dir, exist_ok=True)
    report['atlases'] = {}
    for lod, size in LODS:
        am = pack_atlas(atlas_files[lod], os.path.join(atlas_dir, f'units@{lod}.png'),
                        os.path.join(atlas_dir, f'units@{lod}.json'))
        report['atlases'][str(lod)] = {'image': f'atlases/units@{lod}.png', 'regions': len(am['regions']), 'size': am['size']}
    am_ov = pack_atlas(overlay_files[DEFAULT_LOD], os.path.join(atlas_dir, 'layers_units@1.png'),
                       os.path.join(atlas_dir, 'layers_units@1.json'))
    report['atlas'] = {'image': f'atlases/units@{DEFAULT_LOD}.png',
                       'regions': report['atlases'][str(DEFAULT_LOD)]['regions'],
                       'size': report['atlases'][str(DEFAULT_LOD)]['size']}

    # ---- manifests
    export_manifest['generatedAt'] = report['generatedAt']
    json.dump(export_manifest, open(os.path.join(EXPORT_ROOT, 'manifest.json'), 'w', encoding='utf-8'),
              ensure_ascii=False, indent=1)
    runtime_manifest = {
        'schemaVersion': 2, 'id': 'realistic', 'name': PACK_NAME, 'version': PACK_VERSION,
        'defaultLod': DEFAULT_LOD, 'lods': lod_sizes, 'canvas': ip.CANVAS,
        'units': export_manifest['units'],
    }
    json.dump(runtime_manifest, open(os.path.join(PACK_ROOT, 'manifest.json'), 'w', encoding='utf-8'),
              ensure_ascii=False, indent=1)
    report['ok'] = all_ok
    report['checks'] = {'passed': passed_checks, 'total': total_checks}
    json.dump(report, open(os.path.join(EXPORT_ROOT, 'validation-report.json'), 'w', encoding='utf-8'),
              ensure_ascii=False, indent=1)
    # markdown report
    md = ['# Realistic Style Pack - P1.1 Validation Report', '',
          f"- Generated: {report['generatedAt']}",
          f"- Pack version: {PACK_VERSION} (default runtime LOD{DEFAULT_LOD} = {lod_sizes[DEFAULT_LOD]}px; LOD ladder: {', '.join(str(s) for _, s in LODS)})",
          f"- Units: {len(export_manifest['units'])} - {', '.join(export_manifest['units'])}",
          f"- Checks: {passed_checks}/{total_checks} passed",
          f"- Overall: {'PASS' if all_ok else 'FAIL'}", '']
    for uid, info in report['units'].items():
        md.append(f"## {uid} - {'PASS' if info['ok'] else 'FAIL'}")
        for c in info['checks']:
            md.append(f"- [{'x' if c['ok'] else ' '}] {c['name']} {('(' + c['detail'] + ')') if c['detail'] else ''}")
        md.append('')
    md.append('Atlases: ' + ', '.join(f"`{v['image']}` ({v['size'][0]}x{v['size'][1]}, {v['regions']} regions)"
                                     for v in report['atlases'].values()))
    open(os.path.join(EXPORT_ROOT, 'validation-report.md'), 'w', encoding='utf-8').write('\n'.join(md) + '\n')
    print(f"checks: {passed_checks}/{total_checks} | report ok: {all_ok} | units: {export_manifest['units']}")
    if not all_ok:
        sys.exit(1)


if __name__ == '__main__':
    main()
