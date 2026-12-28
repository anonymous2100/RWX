# -*- coding: utf-8 -*-
"""Build art-src/units/<unitId>/ for the 5 P1 pilot units from raw AI layer renders.

Input : raw renders with magenta background (-RawDir, default D:/001_Codes/RWX/_p1/raw)
Output: art-src/units/<unitId>/{unit.json, layers/*.png, icon.png, preview*.png}
"""
import argparse
import json
import os
import sys

from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import imgproc as ip  # noqa: E402

ROOT = r'D:\001_Codes\RWX'
OUT_ROOT = os.path.join(ROOT, 'art-src', 'units')

# Layer placement spec: raw file, optional rotate 180, fit box, anchor.
# z is paint order (low -> high) for previews/compositing.
UNITS = [
    {
        'unitId': 'c_tank', 'runtimeName': 'c_tank', 'rig': 'tracked', 'catalogIndex': 0,
        'source': {'type': 'ini', 'ref': 'assets/units/tanks/tank.ini', 'drawables': []},
        'world': {'mode': 'height', 'oldWorldHeight': 24.0, 'oldFootprint': [16, 30],
                  'note': 'tank.ini frame 48x30 / 3 frames = 16x30, imageScale 0.8 -> 12.8x24.0 world px'},
        'layers': [
            {'id': 'body', 'role': 'body', 'raw': 'c_tank__body.png', 'z': 10, 'rotatesWith': 'body',
             'fit': (448, 448), 'center': (256, 256), 'mask': True},
            {'id': 'wreak', 'role': 'wreak', 'raw': 'c_tank__wreak.png', 'z': 5, 'rotatesWith': 'none',
             'fit': (440, 440), 'center': (256, 256), 'mask': False},
        ],
        'anchor': {'pivot': [0.5, 0.5], 'turretPivot': [0.5, 0.5], 'muzzles': [[0.5, 0.075]],
                   'exhausts': [[0.37, 0.9], [0.63, 0.9]]},
        'states': [
            {'id': 'idle', 'type': 'procedural'},
            {'id': 'move', 'type': 'procedural', 'params': {'treadScroll': 'speed'}},
            {'id': 'fire', 'type': 'procedural', 'params': {'recoil': ['body', 0.04, 0.22]}},
            {'id': 'dead', 'type': 'switch', 'layer': 'wreak'},
        ],
        'notes': 'P1 试点：完整单层车体（含炮塔与炮管，P2 拆分为 turret/barrel 分件）；验证 INI 接管、残骸、阴影、队伍色 mask。',
    },
    {
        'unitId': 'hoverTank', 'runtimeName': 'hoverTank', 'rig': 'hover', 'catalogIndex': 2,
        'source': {'type': 'classic', 'ref': 'HoverTankUnit', 'drawables': [
            'assets/drawable/hover_tank.png', 'assets/drawable/hover_tank_dead.png', 'assets/drawable/hover_tank_shadow.png']},
        'world': {'mode': 'height', 'oldWorldHeight': 24.0, 'oldFootprint': [17, 24],
                  'note': 'classic HoverTankUnit draws hover_tank.png 17x24 at 1:1 world px'},
        'layers': [
            {'id': 'body', 'role': 'body', 'raw': 'hoverTank__body.png', 'z': 10, 'rotatesWith': 'body',
             'fit': (444, 444), 'center': (256, 256), 'mask': True},
            {'id': 'wreak', 'role': 'wreak', 'raw': 'hoverTank__wreak.png', 'z': 5, 'rotatesWith': 'none',
             'fit': (430, 430), 'center': (256, 256), 'mask': False},
        ],
        'anchor': {'pivot': [0.5, 0.5], 'turretPivot': [0.5, 0.5], 'muzzles': [[0.5, 0.12]],
                   'exhausts': [[0.27, 0.86], [0.73, 0.86]]},
        'states': [
            {'id': 'idle', 'type': 'procedural', 'note': 'hover bob + thruster glow'},
            {'id': 'move', 'type': 'procedural', 'params': {'bob': True}},
            {'id': 'dead', 'type': 'switch', 'layer': 'wreak'},
        ],
        'notes': 'P1 试点：硬编码 Java 单位（HoverTankUnit / drawable），验证经典单位接管分支与悬浮浮动。',
    },
    {
        'unitId': 'c_artillery', 'runtimeName': 'c_artillery', 'rig': 'tracked', 'catalogIndex': 12,
        'source': {'type': 'ini', 'ref': 'assets/units/tanks/artillery.ini', 'drawables': []},
        'world': {'mode': 'height', 'oldWorldHeight': 47.0, 'oldFootprint': [24, 47],
                  'note': 'artillery.ini frame 72x47 / 3 = 24x47, imageScale 1.0 -> 24x47 world px; P1.2 top-down slim hull: content 448px tall -> 47px, width ~19px'},
        'layers': [
            {'id': 'body', 'role': 'body', 'raw': 'c_artillery__body.png', 'z': 10, 'rotatesWith': 'body',
             'fit': (448, 448), 'center': (256, 256), 'mask': True},
            {'id': 'wreak', 'role': 'wreak', 'raw': 'c_artillery__wreak.png', 'z': 5, 'rotatesWith': 'none',
             'fit': (440, 440), 'center': (256, 256), 'mask': False},
        ],
        'anchor': {'pivot': [0.5, 0.5], 'turretPivot': [0.5, 0.5], 'muzzles': [[0.5, 0.065]],
                   'exhausts': [[0.36, 0.9], [0.64, 0.9]]},
        'states': [
            {'id': 'idle', 'type': 'procedural'},
            {'id': 'move', 'type': 'procedural', 'params': {'treadScroll': 'speed'}},
            {'id': 'dead', 'type': 'switch', 'layer': 'wreak'},
        ],
        'notes': 'P1 试点：无独立 image_turret 的自行火炮（炮管并入 body），验证 INI 接管与整体后坐。',
    },
    {
        'unitId': 'c_turret_t1', 'runtimeName': 'c_turret_t1', 'rig': 'building_defense', 'catalogIndex': 79,
        'source': {'type': 'ini', 'ref': 'assets/units/turrets/turret_t1.ini', 'drawables': []},
        'world': {'mode': 'layer_height', 'layer': 'body', 'oldWorldHeight': 32.0, 'oldFootprint': [35, 32],
                  'note': 'turret_t1.ini turret_base.png 35x32, imageScale 1.0 -> 32 world px high'},
        'layers': [
            {'id': 'body', 'role': 'body', 'raw': 'c_turret_t1__body.png', 'z': 10, 'rotatesWith': 'body',
             'fit': (424, 424), 'center': (256, 264), 'mask': True},
            {'id': 'turret', 'role': 'turret', 'raw': 'c_turret_t1__turret.png', 'rotate': 180, 'z': 20, 'rotatesWith': 'turret',
             'fit': (184, 184), 'center': (256, 262), 'mask': True},
            {'id': 'barrel', 'role': 'barrel', 'raw': 'c_turret_t1__barrel.png', 'z': 30, 'rotatesWith': 'turret',
             'fit': (84, 178), 'bottom': 212, 'x': 256, 'mask': False},
            {'id': 'wreak', 'role': 'wreak', 'raw': 'c_turret_t1__wreak.png', 'z': 5, 'rotatesWith': 'none',
             'fit': (424, 424), 'center': (256, 264), 'mask': False},
        ],
        'anchor': {'pivot': [0.5, 0.5], 'turretPivot': [0.5, 0.5], 'muzzles': [[0.5, 0.07]],
                   'exhausts': []},
        'states': [
            {'id': 'idle', 'type': 'procedural'},
            {'id': 'aim', 'type': 'procedural', 'params': {'rotateLayer': 'turret', 'withLayers': ['barrel']}},
            {'id': 'fire', 'type': 'procedural', 'params': {'recoil': ['turret', 0.04, 0.22]}},
            {'id': 'dead', 'type': 'switch', 'layer': 'wreak'},
        ],
        'notes': 'P1 试点：分层防御炮塔 = body(底座) + turret(旋转头) + barrel(炮管，随 turret 旋转并继承引擎后坐) + wreak；验证分层渲染与炮塔旋转。',
    },
    {
        'unitId': 'landFactory', 'runtimeName': 'landFactory', 'rig': 'building_factory', 'catalogIndex': 59,
        'source': {'type': 'classic', 'ref': 'LandFactory', 'drawables': [
            'assets/drawable/land_factory_front.png', 'assets/drawable/land_factory_back.png', 'assets/drawable/land_factory_dead.png']},
        'world': {'mode': 'height', 'oldWorldHeight': 64.0, 'oldFootprint': [50, 74],
                  'note': 'classic LandFactory front image 50x74 world px (opaque content 48x68); P1.2/P1.3 compact top-down hangar: content height 64 world px, width ~40 px, slimmer than the 48px original to read in scale with the other realistic units'},
        'layers': [
            {'id': 'body', 'role': 'body', 'raw': 'landFactory__body.png', 'z': 10, 'rotatesWith': 'none',
             'fit': (448, 448), 'center': (256, 256), 'mask': True},
            {'id': 'wreak', 'role': 'wreak', 'raw': 'landFactory__wreak.png', 'z': 5, 'rotatesWith': 'none',
             'fit': (440, 440), 'center': (256, 256), 'mask': False},
        ],
        'building': True,
        'anchor': {'pivot': [0.5, 0.5], 'turretPivot': [0.5, 0.5], 'muzzles': [], 'exhausts': [[0.78, 0.3]]},
        'states': [
            {'id': 'idle', 'type': 'procedural'},
            {'id': 'build_up', 'type': 'engine', 'note': '建造进度由引擎动画处理（P2 细化）'},
            {'id': 'production', 'type': 'procedural', 'note': '生产门动画：P2 补门层（door）'},
            {'id': 'dead', 'type': 'switch', 'layer': 'wreak'},
        ],
        'notes': 'P1 试点：硬编码建筑（LandFactory / drawable），验证建筑接管分支、残骸、队伍色与阴影；生产门动画层留待 P2。',
    },
]


def process_layer(unit_id, layer, raw_dir, layers_dir, canvas=ip.CANVAS):
    raw_path = os.path.join(raw_dir, layer['raw'])
    rgba = ip.extract_rgba(raw_path)
    if layer.get('rotate') == 180:
        rgba = rgba.rotate(180, expand=True)
    w, h = rgba.size
    fw, fh = layer['fit']
    s = min(fw / w, fh / h)
    content = ip.fit_rgba(rgba, fw, fh)
    if 'center' in layer:
        placed = ip.place_on_canvas(content, canvas, center=layer['center'])
    elif 'bottom' in layer:
        placed = ip.place_on_canvas(content, canvas, bottom=layer['bottom'], left=layer['x'] - content.width / 2.0)
    else:
        placed = ip.place_on_canvas(content, canvas, center=(canvas / 2, canvas / 2))
    ip.save_png(placed, os.path.join(layers_dir, f"{layer['id']}.png"))
    info = {'size': list(placed.size), 'content': ip.alpha_bbox_stats(placed)}
    if layer.get('mask'):
        mask = ip.team_mask_rgba(placed)
        cov = ip.mask_coverage_percent(mask)
        if cov > 0.005:
            ip.save_png(mask, os.path.join(layers_dir, f"{layer['id']}.team.png"))
            info['teamMask'] = f"layers/{layer['id']}.team.png"
            info['teamMaskCoveragePct'] = round(cov, 2)
    return placed, info


def build_unit(spec, raw_dir, out_root):
    uid = spec['unitId']
    out_dir = os.path.join(out_root, uid)
    layers_dir = os.path.join(out_dir, 'layers')
    os.makedirs(layers_dir, exist_ok=True)
    layer_imgs = {}
    layer_entries = []
    for layer in spec['layers']:
        img, info = process_layer(uid, layer, raw_dir, layers_dir)
        layer_imgs[layer['id']] = (img, layer)
        entry = {
            'id': layer['id'], 'role': layer['role'], 'file': f"layers/{layer['id']}.png",
            'z': layer['z'], 'rotatesWith': layer['rotatesWith'],
            'size': info['size'], 'content': info['content'], 'masks': {},
        }
        if 'teamMask' in info:
            entry['masks']['team'] = info['teamMask']
            entry['teamMaskCoveragePct'] = info['teamMaskCoveragePct']
        layer_entries.append(entry)
    layer_entries.sort(key=lambda e: e['z'])

    # body-derived shadow (from body layer)
    body_img = layer_imgs['body'][0]
    shadow = ip.make_shadow_rgba(body_img)
    ip.save_png(shadow, os.path.join(layers_dir, 'shadow.png'))

    # composite (alive) for previews/icon: body, turret, barrel (skip wreak)
    def composite(team_rgb=None, only=None, include_wreak=False):
        parts = []
        for e in layer_entries:
            if e['role'] == 'wreak' and not include_wreak:
                continue
            if only and e['id'] not in only:
                continue
            img, spec_layer = layer_imgs[e['id']]
            mask = None
            if 'team' in e['masks']:
                mask = Image.open(os.path.join(out_dir, e['masks']['team'])).convert('RGBA')
            parts.append((img, mask))
        return ip.compose_rgba(ip.CANVAS, parts, team_rgb=team_rgb)

    alive = composite()
    # icon: trim alive, fit 112 box on 128 transparent center
    x0, y0, x1, y1 = ip.bbox_alpha(alive)
    crop = alive.crop((x0, y0, x1, y1))
    icon_content = ip.fit_rgba(crop, 112, 112)
    icon = ip.place_on_canvas(icon_content, 128, center=(64, 64))
    ip.save_png(icon, os.path.join(out_dir, 'icon.png'))

    # previews (QA) at 512
    ip.save_png(ip.flatten_on(alive, (240, 243, 239)), os.path.join(out_dir, 'preview.png'))
    ip.save_png(ip.flatten_on(composite(team_rgb=ip.TEAM_COLORS[1]), (240, 243, 239)), os.path.join(out_dir, 'preview_team_red.png'))
    ip.save_png(ip.flatten_on(composite(team_rgb=ip.TEAM_COLORS[2]), (240, 243, 239)), os.path.join(out_dir, 'preview_team_blue.png'))
    wreak_only = composite(include_wreak=True, only={'wreak'})
    ip.save_png(ip.flatten_on(wreak_only, (240, 243, 239)), os.path.join(out_dir, 'preview_wreak.png'))

    # world scale from composite content bbox (alive layers)
    ab = ip.alpha_bbox_stats(alive)
    world = spec['world']
    mode = world['mode']
    if mode == 'height' or mode == 'layer_height':
        old_h = float(world['oldWorldHeight'])
        if mode == 'height':
            new_h = float(ab['h'])
        else:
            lb = layer_entries
            lid = world['layer']
            lstat = next(e for e in lb if e['id'] == lid)['content']
            new_h = float(lstat['h'])
        worldScale = old_h / new_h
    elif mode == 'area':
        old_w, old_h = world['oldFootprint']
        worldScale = ((old_w * old_h) / (ab['w'] * ab['h'])) ** 0.5
    else:
        raise ValueError(mode)
    content_box = [ab['w'], ab['h'], ab['margin']]

    manifest = {
        'schemaVersion': 1,
        'unitId': uid,
        'runtimeName': spec['runtimeName'],
        'catalogIndex': spec['catalogIndex'],
        'rig': spec['rig'],
        'source': spec['source'],
        'canvas': {'lod0': ip.CANVAS, 'contentBox': content_box, 'safeMargin': 0.06},
        'orientation': '0deg = up (-Y), clockwise positive',
        'anchor': spec['anchor'],
        'layers': layer_entries,
        'shadow': 'layers/shadow.png',
        'icon': 'icon.png',
        'world': {**world, 'worldScale': round(worldScale, 6)},
        'states': spec['states'],
        'notes': spec['notes'],
    }
    if spec.get('building'):
        manifest['building'] = True
    json.dump(manifest, open(os.path.join(out_dir, 'unit.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print(f"{uid:14s} layers={len(layer_entries)} aliveBox={content_box} worldScale={worldScale:.5f} "
          f"masks={[(e['id'], e.get('teamMaskCoveragePct')) for e in layer_entries if e['masks']]} "
          f"preview={alive.size}")
    return manifest


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--raw', default=os.path.join(ROOT, '_p1', 'raw'))
    ap.add_argument('--out', default=OUT_ROOT)
    ap.add_argument('--only', default='', help='comma separated unitIds to rebuild (default: all)')
    a = ap.parse_args()
    only = {s.strip() for s in a.only.split(',') if s.strip()}
    for spec in UNITS:
        if only and spec['unitId'] not in only:
            continue
        build_unit(spec, a.raw, a.out)


if __name__ == '__main__':
    main()
