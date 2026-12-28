# -*- coding: utf-8 -*-
"""P0: scan RWX assets, map all 121 catalog entries and emit the asset requirement matrix.

Outputs:
  docs/p0/asset-matrix.json   full structured matrix (121 entries)
  docs/p0/asset-matrix.csv    flattened table (UTF-8 BOM, Excel friendly)
  docs/p0/summary.json        aggregate statistics
"""
import os
import re
import json
import glob
import csv
import collections

ROOT = r'D:\001_Codes\RWX'
UNITS = os.path.join(ROOT, 'assets', 'units')
ROSTER_SRC = os.path.join(ROOT, 'docs', '完整单位图册.html')
OUT_DIR = os.path.join(ROOT, 'docs', 'p0')

# ---------------------------------------------------------------- INI parsing
def parse_ini_text(text):
    d = {}
    cur = None
    for line in text.splitlines():
        s = line.strip()
        if not s or s.startswith('#') or s.startswith('//'):
            continue
        m = re.match(r'^\[(.+?)\]$', s)
        if m:
            cur = m.group(1).strip()
            d.setdefault(cur, {})
            continue
        if ':' in s and cur:
            k, v = s.split(':', 1)
            d[cur][k.strip()] = v.strip()
    return d


def parse_ini_file(path):
    return parse_ini_text(open(path, encoding='utf-8', errors='replace').read())


_cache = {}


def resolve_ini(path, depth=0):
    """Load an INI and merge [core] copyFrom parents (same folder .ini files)."""
    path = os.path.abspath(path)
    if path in _cache:
        return _cache[path]
    own = parse_ini_file(path)
    base = None
    cf = (own.get('core') or {}).get('copyFrom', '')
    if cf and cf.lower().endswith('.ini') and depth < 6:
        parent = os.path.join(os.path.dirname(path), os.path.basename(cf.replace('\\', '/')))
        if os.path.exists(parent) and os.path.abspath(parent) != path:
            base = resolve_ini(parent, depth + 1)
    if base is None:
        merged = {k: dict(v) for k, v in own.items()}
    else:
        merged = {}
        for sec, vals in base.items():
            merged[sec] = dict(vals)
        for sec, vals in own.items():
            merged.setdefault(sec, {}).update(vals)
    _cache[path] = merged
    return merged


# ---------------------------------------------------------------- inventory
ini_paths = glob.glob(os.path.join(UNITS, '**', '*.ini'), recursive=True)
inis_raw = {}
for f in ini_paths:
    d = parse_ini_file(f)
    if 'core' not in d:
        continue
    rel = os.path.relpath(f, ROOT).replace('\\', '/')
    inis_raw[rel] = {'rel': rel, 'path': f, 'd': d, 'core': d['core']}

byname = collections.defaultdict(list)
byoverride = collections.defaultdict(list)
for rel, v in inis_raw.items():
    nm = v['core'].get('name')
    if nm:
        byname[nm].append(rel)
    ov = v['core'].get('overrideAndReplace')
    if ov and ov.upper() != 'NONE':
        byoverride[ov].append(rel)

# ---------------------------------------------------------------- classic hard-coded units
CLASSIC = {
    'heavyTank': ('HeavyTankUnit', ['heavy_tank', 'heavy_tank_turret', 'heavy_tank_dead']),
    'hoverTank': ('HoverTankUnit', ['hover_tank', 'hover_tank_dead', 'hover_tank_shadow']),
    'heavyHoverTank': ('HeavyHoverTank', ['heavy_hover_tank', 'heavy_hover_tank_dead', 'heavy_hover_tank_shadow']),
    'megaTank': ('MegaTankUnit', ['mega_tank', 'mega_tank_turret', 'mega_tank_dead']),
    'tankDestroyer': ('TankDestroyer', ['tank2', 'tank2_turret', 'tank2_dead']),
    'experimentalHoverTank': ('ExperimentalHoverTank', ['experimental_hovertank', 'experimental_hovertank_turret', 'experimental_hovertank_dead', 'experimental_hovertank_shield']),
    'builder': ('BuilderUnit', ['builder', 'builder_dead', 'builder_charge', 'builder_decharge']),
    'hovercraft': ('HovercraftUnit', ['hovercraft', 'hovercraft_dead', 'hovercraft_shadow']),
    'gunShip': ('Gunship', ['gunship', 'gunship_dead', 'gunship_shadow']),
    'amphibiousJet': ('AmphibiousJet', ['amphibious_jet', 'amphibious_jet_dead', 'amphibious_jet_shadow', 'amphibious_jet_p1', 'amphibious_jet_p2']),
    'dropship': ('Dropship', ['dropship', 'dropship_dead', 'dropship_shadow']),
    'gunBoat': ('GunBoat', ['gun_boat', 'gun_boat_dead']),
    'missileShip': ('MissileShip', ['scout_ship', 'scout_ship_dead']),
    'battleShip': ('BattleShip', ['battle_ship_t2', 'battle_ship_t2_turret', 'battle_ship_t2_dead']),
    'builderShip': ('BuilderShip', ['builder_ship', 'builder_ship_turret', 'builder_ship_dead']),
    'attackSubmarine': ('AttackSubmarine', ['attack_submarine', 'attack_submarine_dead']),
    'commandCenter': ('CommandCenter', ['base', 'base_back', 'base_dead']),
    'landFactory': ('LandFactory', ['land_factory_front', 'land_factory_back', 'land_factory_dead', 'land_factory_front_t2']),
    'landFactoryT2': ('LandFactory', ['land_factory_front_t2', 'land_factory_back', 'land_factory_dead']),
    'airFactory': ('AirFactory', ['air_factory', 'air_factory_dead', 'air_factory_t2', 'air_factory_t2_dead']),
    'airFactoryT2': ('AirFactory', ['air_factory_t2', 'air_factory_t2_dead']),
    'seaFactory': ('SeaFactory', ['sea_factory', 'sea_factory_dead', 'sea_factory_t2']),
    'seaFactoryT2': ('SeaFactory', ['sea_factory_t2']),
    'experimentalLandFactory': ('ExperimentalLandFactory', ['experimental_unit_factory_base', 'experimental_unit_factory_front', 'experimental_unit_factory_dead']),
    'repairbay': ('RepairBay', ['repair_bay', 'repair_bay_dead']),
    'laserDefence': ('LaserDefense', ['laser_defence', 'laser_defence_dead', 'laser_defence_t2']),
    'laserDefenceT2': ('LaserDefense', ['laser_defence_t2', 'laser_defence_dead']),
    'supplyDepot': ('SupplyDepot', ['supply_depot', 'supply_depot_dead', 'supply_depot_t2']),
    'supplyDepotT2': ('SupplyDepot', ['supply_depot_t2', 'supply_depot_dead']),
    'wall_v': ('WallVertical', ['wall_v']),
    'ladybug': ('Ladybug', ['ladybug']),
}

# ---------------------------------------------------------------- rig classification
RIG_OF = {}


def assign(keys, rig):
    for k in keys:
        RIG_OF[k] = rig


assign(['c_tank', 'heavyTank', 'c_laserTank', 'c_mammothTank', 'plasmaTank', 'missileTank', 'megaTank',
        'tankDestroyer', 'c_experimentalTank', 'c_artillery', 'heavyArtillery', 'combatEngineer'], 'tracked')
assign(['hoverTank', 'heavyHoverTank', 'experimentalHoverTank', 'hovercraft', 'experimentalGunship'], 'hover')
assign(['scout', 'builder'], 'wheeled')
assign(['c_helicopter', 'lightGunship', 'gunShip'], 'rotor')
assign(['c_interceptor', 'heavyInterceptor', 'spyDrone', 'bomber', 'fireBee', 'missileAirship', 'aaBeamGunship',
        'amphibiousJet', 'dropship', 'experimentalDropship'], 'fixed_wing')
assign(['gunBoat', 'missileShip', 'battleShip', 'heavyBattleship', 'heavyMissileShip', 'heavyAAShip', 'builderShip',
        'experiementalCarrier'], 'naval')
assign(['attackSubmarine', 'heavySub', 'lightSub'], 'submarine')
assign(['mechGun', 'mechMissile', 'mechBunker', 'mechArtillery', 'mechFlame', 'mechMinigun', 'mechLaser',
        'mechLightning', 'mechHeavyMissile', 'mechFlyingLanded'], 'mech_biped')
assign(['mechEngineer', 'nautilusSubmarine', 'robotCrab', 'experimentalSpider', 'modularSpider'], 'multi_leg')
assign(['commandCenter'], 'building_hq')
assign(['landFactory', 'landFactoryT2', 'airFactory', 'airFactoryT2', 'seaFactory', 'seaFactoryT2',
        'experimentalLandFactory', 'mechFactory', 'mechFactoryT2'], 'building_factory')
assign(['extractorT1', 'extractorT2', 'extractorT3', 'extractorT3_overclocked', 'extractorT3_reinforced',
        'fabricatorT1', 'fabricatorT2', 'fabricatorT3', 'supplyDepot', 'supplyDepotT2'], 'building_economy')
assign(['c_turret_t1', 'c_turret_t2_gun', 'c_turret_t3_gun', 'c_turret_t1_artillery', 'c_turret_t2_artillery',
        'c_turret_t2_flame', 'c_turret_t1_lightning', 'c_turret_t2_lightning', 'c_antiAirTurret',
        'c_antiAirTurretT2', 'c_antiAirTurretT3', 'antiAirTurretFlak', 'laserDefence', 'laserDefenceT2',
        'nukeLauncherC', 'antiNukeLauncherC', 'wall_v'], 'building_defense')
assign(['repairbay', 'outpostT1', 'outpostT2', 'laboratory'], 'building_support')
assign(['ladybug', 'bugMeleeLarge', 'bugMeleeSmall', 'bugMeleeT31', 'bugMelee'], 'bug_melee')
assign(['bugSpore', 'bugRanged', 'bugRangedT2'], 'bug_ranged')
assign(['bugFly', 'bugBee', 'bugWasp', 'bugPickup'], 'bug_flyer')
assign(['bugGeneratorN', 'bugGeneratorNT2', 'bugNest', 'bugTurret', 'bugGenerator', 'bugGeneratorT2',
        'bugExtractor', 'bugExtractorT2'], 'bug_hive')
assign(['megaBuilder'], 'drone')
assign(['custom_tank'], 'tracked')

RIG = {
    'tracked': {'label': '履带车辆', 'cx': 'M', 'assets': ['body', 'turret', 'barrel(可选)', 'wreak', 'team_mask', 'shadow(自动)'], 'states': ['turret_rotate', 'recoil', 'tread_scroll', 'hit', 'wreck']},
    'hover': {'label': '悬浮 / 气垫', 'cx': 'M', 'assets': ['body', 'turret', 'thruster_glow', 'wreak', 'team_mask', 'shadow(自动)'], 'states': ['hover_bob', 'turret_rotate', 'recoil', 'thruster_pulse', 'wreck']},
    'wheeled': {'label': '轮式 / 工程车', 'cx': 'S', 'assets': ['body', 'turret(若有)', 'wreak', 'team_mask', 'shadow(自动)'], 'states': ['wheel_scroll', 'turret_rotate(若有)', 'hit', 'wreck']},
    'rotor': {'label': '旋翼机', 'cx': 'M', 'assets': ['body', 'rotor_blades', 'wreak', 'team_mask', 'shadow(自动)'], 'states': ['rotor_spin', 'hover_bob', 'recoil', 'wreck']},
    'fixed_wing': {'label': '固定翼 / 飞艇', 'cx': 'M', 'assets': ['body', 'engine_glow', 'wreak', 'team_mask', 'shadow(自动)'], 'states': ['engine_glow', 'bank_bob(可选)', 'recoil', 'wreck']},
    'naval': {'label': '水面舰艇', 'cx': 'M', 'assets': ['body', 'turret(s)', 'barrel(s)', 'wake', 'wreak', 'team_mask'], 'states': ['wake', 'turret_rotate', 'recoil', 'wreck']},
    'submarine': {'label': '水下单位', 'cx': 'S', 'assets': ['body', 'hatch_turret(可选)', 'wreak', 'team_mask'], 'states': ['submerge(可选)', 'turret_rotate(可选)', 'wreck']},
    'mech_biped': {'label': '双足机甲', 'cx': 'L', 'assets': ['torso', 'arm_L', 'arm_R', 'leg_L', 'leg_R', 'weapon_turret', 'wreak', 'team_mask'], 'states': ['idle_bob', 'walk_cycle', 'aim', 'recoil', 'hit', 'wreck']},
    'multi_leg': {'label': '多足机甲', 'cx': 'XL', 'assets': ['body', 'legs×N', 'arms_turrets', 'wreak', 'team_mask'], 'states': ['leg_step', 'turret_rotate', 'recoil', 'hit', 'wreck']},
    'building_hq': {'label': '指挥建筑', 'cx': 'L', 'assets': ['body', 'crane_radar(可动件)', 'wreak_rubble', 'team_mask'], 'states': ['build_up', 'idle_anim', 'damaged', 'destroyed']},
    'building_factory': {'label': '工厂 / 基地', 'cx': 'M', 'assets': ['body', 'door(开合)', 'crane(可选)', 'wreak_rubble', 'team_mask'], 'states': ['build_up', 'production_door', 'idle_anim', 'damaged', 'destroyed']},
    'building_economy': {'label': '资源 / 后勤建筑', 'cx': 'S', 'assets': ['body', 'animated_glow_part', 'wreak_rubble', 'team_mask'], 'states': ['build_up', 'idle_pulse', 'damaged', 'destroyed']},
    'building_defense': {'label': '防御工事', 'cx': 'S', 'assets': ['base', 'turret_head', 'barrel(s)', 'wreak_rubble', 'team_mask'], 'states': ['turret_rotate', 'recoil', 'build_up', 'destroyed']},
    'building_support': {'label': '功能建筑', 'cx': 'M', 'assets': ['body', 'animated_part(可选)', 'wreak_rubble', 'team_mask'], 'states': ['build_up', 'idle_anim', 'production(若有)', 'destroyed']},
    'bug_melee': {'label': '虫族 · 近战', 'cx': 'M', 'assets': ['body', 'legs_mandibles(分件或帧)', 'wreak', 'team_mask(可选)'], 'states': ['walk', 'attack', 'hit', 'death']},
    'bug_ranged': {'label': '虫族 · 远程', 'cx': 'M', 'assets': ['body', 'attack_fx_point', 'wreak', 'team_mask(可选)'], 'states': ['walk', 'shoot', 'hit', 'death']},
    'bug_flyer': {'label': '虫族 · 飞行', 'cx': 'S', 'assets': ['body', 'wings×2', 'wreak'], 'states': ['wing_flap', 'hover_bob', 'death']},
    'bug_hive': {'label': '虫巢 / 虫族建筑', 'cx': 'M', 'assets': ['body', 'animated_part', 'wreak'], 'states': ['idle_pulse', 'spawn(可选)', 'destroyed']},
    'drone': {'label': '多旋翼无人机', 'cx': 'M', 'assets': ['body', 'rotors×4', 'arm', 'wreak', 'team_mask'], 'states': ['rotor_spin', 'hover_bob', 'build_arm', 'wreck']},
}

# Effort is a rough content-production estimate (art + rig + QA), excluding engine/tooling.
CX = {'S': (0.25, 0.5), 'M': (0.75, 1.25), 'L': (1.5, 2.5), 'XL': (3.0, 5.0)}
CX_OVERRIDE = {
    'experimentalHoverTank': 'L', 'c_experimentalTank': 'L', 'combatEngineer': 'L', 'experimentalGunship': 'L',
    'gunShip': 'M', 'heavyInterceptor': 'M', 'fireBee': 'M', 'spyDrone': 'S', 'dropship': 'M',
    'experimentalDropship': 'L', 'aaBeamGunship': 'L', 'missileAirship': 'M', 'bomber': 'M', 'c_interceptor': 'M',
    'lightGunship': 'S', 'amphibiousJet': 'M',
    'gunBoat': 'S', 'missileShip': 'S', 'battleShip': 'M', 'heavyBattleship': 'L', 'heavyMissileShip': 'L',
    'heavyAAShip': 'L', 'builderShip': 'S', 'experiementalCarrier': 'XL',
    'attackSubmarine': 'S', 'heavySub': 'M', 'lightSub': 'S',
    'nautilusSubmarine': 'L', 'robotCrab': 'M', 'experimentalSpider': 'XL', 'modularSpider': 'XL',
    'mechEngineer': 'L', 'mechBunker': 'M', 'mechFlyingLanded': 'L', 'mechHeavyMissile': 'L', 'mechLightning': 'L',
    'mechLaser': 'M', 'mechMinigun': 'M', 'mechFlame': 'M', 'mechArtillery': 'M', 'mechMissile': 'M', 'mechGun': 'M',
    'commandCenter': 'L', 'landFactory': 'M', 'landFactoryT2': 'M', 'airFactory': 'M', 'airFactoryT2': 'M',
    'seaFactory': 'L', 'seaFactoryT2': 'L', 'experimentalLandFactory': 'L', 'mechFactory': 'M', 'mechFactoryT2': 'L',
    'repairbay': 'M', 'extractorT3': 'M', 'extractorT3_overclocked': 'M', 'extractorT3_reinforced': 'M',
    'fabricatorT3': 'M', 'outpostT2': 'M', 'laboratory': 'L',
    'c_turret_t3_gun': 'M', 'c_turret_t2_artillery': 'M', 'c_turret_t2_flame': 'M', 'c_turret_t1_lightning': 'M',
    'c_turret_t2_lightning': 'M', 'c_antiAirTurretT3': 'M', 'antiAirTurretFlak': 'M', 'laserDefence': 'M',
    'laserDefenceT2': 'L', 'nukeLauncherC': 'M',
    'bugMeleeLarge': 'M', 'bugMeleeT31': 'L', 'bugGeneratorNT2': 'M', 'bugNest': 'L', 'bugGenerator': 'M',
    'bugGeneratorT2': 'L', 'bugExtractor': 'M', 'bugExtractorT2': 'L', 'bugMelee': 'M', 'bugRanged': 'M',
    'bugRangedT2': 'L',
    'megaBuilder': 'M', 'c_mammothTank': 'M', 'missileTank': 'M', 'plasmaTank': 'M', 'heavyArtillery': 'M',
    'heavyTank': 'M', 'c_laserTank': 'M', 'megaTank': 'S', 'tankDestroyer': 'S', 'c_artillery': 'S',
    'hoverTank': 'S', 'heavyHoverTank': 'M', 'builder': 'S', 'scout': 'S', 'hovercraft': 'M',
}
PILOTS = ['c_tank', 'hoverTank', 'c_artillery', 'c_turret_t1', 'landFactory']
WAVE_BY_GROUP = {'陆军': 'P2', '空军': 'P3', '海军': 'P3', '机甲': 'P4', '建筑': 'P4', '虫族': 'P5', '示例单位': 'P5'}


def layer_info_ini(d):
    g = d.get('graphics', {})
    secs = list(d.keys())

    def val(k):
        v = g.get(k)
        return v if v and v.upper() not in ('NONE',) else None

    arms = [s for s in secs if s.startswith('arm_')]
    turrets = [s for s in secs if s.startswith('turret_')]
    shadow_raw = (g.get('image_shadow') or '').strip()
    if shadow_raw.upper() == 'AUTO':
        shadow = 'auto'
    elif shadow_raw and shadow_raw.upper() != 'NONE':
        shadow = 'image'
    else:
        shadow = None
    anims = sorted(set(m.group(1) for k in g if (m := re.match(r'^animation_([a-z]+)_start$', k))))
    core = d.get('core', {})
    shield = any(re.search(r'shield', k, re.I) and v and v.upper() not in ('NONE', 'FALSE', '0')
                 for k, v in core.items())
    arm_imgs = []
    for s in arms:
        sec = d.get(s, {})
        for k in ('image', 'image_end'):
            if sec.get(k) and sec[k].upper() not in ('NONE',):
                arm_imgs.append(sec[k])
    tail_imgs = []
    for s in secs:
        if s.startswith(('leg_', 'foot_', 'body_')) and isinstance(d.get(s), dict):
            for k, v in d[s].items():
                if 'image' in k and v and v.upper() not in ('NONE',):
                    tail_imgs.append(v)

    def imglist(*vals):
        out = []
        for v in vals:
            if v and v not in out:
                out.append(v)
        return out

    return {
        'body': bool(val('image')), 'turret': bool(val('image_turret')), 'wreak': bool(val('image_wreak')),
        'back': bool(val('image_back')), 'shadow': shadow, 'arms': len(arms), 'turrets': len(turrets),
        'animations': anims, 'shield': shield,
        'frames': int(g['total_frames']) if (g.get('total_frames') or '').isdigit() else 1,
        'frames_explicit': (g.get('total_frames') or '').isdigit(),
        'image': val('image'), 'image_turret': val('image_turret'), 'image_wreak': val('image_wreak'),
        'image_shadow_raw': shadow_raw or None, 'image_back': val('image_back'),
        'source_images': imglist(val('image'), val('image_turret'), val('image_wreak'), val('image_back'),
                                 (shadow_raw if shadow == 'image' else None)) + arm_imgs + tail_imgs,
    }


def layer_info_classic(key, cls, draws):
    def has(suffix):
        return any(n.endswith(suffix) for n in draws)

    return {
        'body': True, 'turret': has('_turret'), 'wreak': has('_dead'),
        'back': has('_back'), 'shadow': 'image' if any('_shadow' in n for n in draws) else None,
        'arms': 0, 'turrets': 0, 'animations': [], 'shield': any('_shield' in n for n in draws),
        'frames': None, 'frames_explicit': False,
        'image': None, 'image_turret': None, 'image_wreak': None, 'image_shadow_raw': None, 'image_back': None,
        'source_images': [f'{n}.png' for n in draws],
    }


# ---------------------------------------------------------------- rows
def main():
    src = open(ROSTER_SRC, encoding='utf-8').read()
    roster = json.loads(re.search(r'const roster=(\[.*?\]);', src, re.S).group(1))
    assert len(roster) == 121
    rows = []
    for i, r in enumerate(roster):
        key = r['key']
        group = r['group']
        rig = RIG_OF[key]
        row = {
            'idx': i, 'key': key, 'name': r['name'], 'group': group, 'id': r['id'], 'tier': r.get('tier', 1),
            'trans': bool(r.get('trans')), 'catalog_w1': r['w1'], 'catalog_h1': r['h1'],
            'rig': rig, 'rig_label': RIG[rig]['label'],
        }
        notes = []

        # ---- resolve source
        cands = list(byname.get(r['id'], []))
        if not cands:
            cands = list(byname.get(key, []))
        if not cands:
            cands = list(byoverride.get(r['id'], [])) + list(byoverride.get(key, []))
        cands = sorted(set(cands))

        if key == 'megaBuilder':
            ini_rel = 'assets/builtin_mods/mega_builders/mega_builder/mega_builder.ini'
            d = resolve_ini(os.path.join(ROOT, ini_rel))
            li = layer_info_ini(d)
            row.update({'source': 'builtin_mod', 'ini': ini_rel, 'java_class': None,
                        'drawables': ['builder.png', 'builder_dead.png'], 'layers': li, 'variants': []})
            notes.append('内置示例模组 mega_builders（overrideAndReplace: builder）')
        elif cands:
            ini_rel = cands[0]
            d = resolve_ini(os.path.join(ROOT, ini_rel))
            li = layer_info_ini(d)
            row.update({'source': 'ini', 'ini': ini_rel, 'java_class': None, 'drawables': [], 'layers': li})
            if len(cands) > 1:
                notes.append('匹配到多个 INI：' + '、'.join(os.path.basename(c) for c in cands) + '；取 ' + os.path.basename(ini_rel))
            folder = os.path.dirname(ini_rel)
            base = os.path.basename(ini_rel)
            variants = []
            for rel2, v2 in inis_raw.items():
                if rel2 == ini_rel:
                    continue
                cfv = (v2['core'].get('copyFrom') or '').strip()
                if os.path.dirname(rel2) == folder and cfv and os.path.basename(cfv.replace('\\', '/')) == base:
                    variants.append(rel2)
            if key == 'modularSpider':
                variants = sorted(x for x in inis_raw if x.startswith('assets/units/modular_spider/') and x != ini_rel)
            row['variants'] = variants
            if variants:
                notes.append(f'同组/变形 INI {len(variants)} 个（如 {", ".join(os.path.basename(v) for v in variants[:3])}{"…" if len(variants) > 3 else ""}）')
            if 'copyFrom' in d.get('core', {}) or 'copyFrom' in (d.get('graphics') or {}):
                pass
        else:
            cls, draws = CLASSIC[key]
            li = layer_info_classic(key, cls, draws)
            guesses = glob.glob(os.path.join(ROOT, 'core', 'src', 'main', 'java', 'com', 'corrodinggames', 'rts',
                                             'game', '**', cls + '.java'), recursive=True)
            java_rel = os.path.relpath(guesses[0], ROOT).replace('\\', '/') if guesses else f'(class {cls})'
            row.update({'source': 'classic', 'ini': None, 'java_class': cls, 'java_path': java_rel,
                        'drawables': [f'assets/drawable/{n}.png' for n in draws], 'layers': li, 'variants': []})
            notes.append('硬编码 Java 单位（资源在 assets/drawable）')
            if key == 'amphibiousJet':
                notes.append('另有未启用 INI：assets/units/amphibious_jet/amphibious_jet.ini（c_amphibiousJet，注释 not yet used）')
            if key in ('landFactoryT2', 'airFactoryT2', 'seaFactoryT2', 'supplyDepotT2', 'laserDefenceT2'):
                notes.append('T2 形态共享同一硬编码类，通过 *_t2 贴图区分')
            if key in ('laserDefence', 'laserDefenceT2'):
                notes.append('Java 类名为美式拼写 LaserDefense')

        # ---- wave / pilot / complexity
        is_pilot = key in PILOTS
        row['pilot'] = is_pilot
        row['wave'] = 'P1' if is_pilot else WAVE_BY_GROUP[group]
        cx = CX_OVERRIDE.get(key, RIG[rig]['cx'])
        lo, hi = CX[cx]
        row['complexity'] = cx
        row['effort_days'] = f'{lo:g}–{hi:g}'
        # ---- targets
        row['target_assets'] = RIG[rig]['assets']
        row['target_states'] = RIG[rig]['states']
        row['notes'] = '；'.join(notes)
        rows.append(row)

    # ---- checks
    bad = []
    for r in rows:
        if not r.get('rig'):
            bad.append(('rig', r['key']))
        if not r['layers']['body']:
            bad.append(('no_body', r['key']))
        if r['source'] == 'ini' and not r.get('ini'):
            bad.append(('no_ini', r['key']))
    print('rows:', len(rows), 'issues:', bad)
    print('source:', dict(collections.Counter(r['source'] for r in rows)))
    print('wave:', dict(sorted(collections.Counter(r['wave'] for r in rows).items())))
    print('complexity:', dict(collections.Counter(r['complexity'] for r in rows)))
    tot_lo = sum(float(r['effort_days'].split('–')[0]) for r in rows)
    tot_hi = sum(float(r['effort_days'].split('–')[1]) for r in rows)
    print('effort person-days: %.1f–%.1f' % (tot_lo, tot_hi))
    for w in ['P1', 'P2', 'P3', 'P4', 'P5']:
        ws = [r for r in rows if r['wave'] == w]
        lo = sum(float(r['effort_days'].split('–')[0]) for r in ws)
        hi = sum(float(r['effort_days'].split('–')[1]) for r in ws)
        print('  %s: %2d entries  %.2f–%.2f 人日  complexity=%s' % (
            w, len(ws), lo, hi, dict(collections.Counter(x['complexity'] for x in ws))))
    print('P1 pilots:')
    for r in rows:
        if r['pilot']:
            print('  ', r['idx'], r['key'], r['name'], '|', r['rig_label'], '|', r['source'], '|', r['ini'] or r['java_class'],
                  '| layers:', r['layers'], '| effort:', r['effort_days'])
    # ---- save json
    os.makedirs(OUT_DIR, exist_ok=True)
    json.dump(rows, open(os.path.join(OUT_DIR, 'asset-matrix.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)

    # ---- csv
    csv_path = os.path.join(OUT_DIR, 'asset-matrix.csv')
    with open(csv_path, 'w', encoding='utf-8-sig', newline='') as f:
        w = csv.writer(f)
        w.writerow(['序号', '批次', '试点', '键 (key)', '名称', '分类', '风格原型', '来源类型', '来源文件',
                    '原版帧数', '现有图层', '炮塔段', 'arm 段', '现有动画', '目标图层', '目标状态',
                    '复杂度', '粗估人日', '备注'])
        for r in rows:
            L = r['layers']
            now = [x for x, ok in [('body', L['body']), ('turret', L['turret']), ('wreak', L['wreak']),
                                    ('back', L['back']), ('arm', L['arms'] > 0), ('shield', L['shield'])] if ok]
            if L['shadow'] == 'auto':
                now.append('shadow(auto)')
            elif L['shadow'] == 'image':
                now.append('shadow(image)')
            src_ref = r.get('ini') or r.get('java_path') or r.get('java_class') or ''
            src_type = {'ini': 'INI 自定义单位', 'classic': '硬编码 Java 类', 'builtin_mod': '内置模组'}[r['source']]
            w.writerow([
                r['idx'] + 1, r['wave'], '是' if r['pilot'] else '', r['key'], r['name'], r['group'],
                r['rig_label'], src_type, src_ref,
                '' if L['frames'] is None else L['frames'],
                ' + '.join(now), L['turrets'], L['arms'], ', '.join(L['animations']) or '',
                ' / '.join(r['target_assets']), ' / '.join(r['target_states']),
                r['complexity'], r['effort_days'], r['notes'],
            ])

    # ---- summary
    summary = {
        'entries': len(rows),
        'source': dict(collections.Counter(r['source'] for r in rows)),
        'wave': dict(sorted(collections.Counter(r['wave'] for r in rows).items())),
        'complexity': dict(collections.Counter(r['complexity'] for r in rows)),
        'group': dict(collections.Counter(r['group'] for r in rows)),
        'rig': dict(collections.Counter(r['rig_label'] for r in rows)),
        'effort_days': [round(tot_lo, 2), round(tot_hi, 2)],
        'waves': {w: {
            'entries': sum(1 for r in rows if r['wave'] == w),
            'effort_days': [round(sum(float(r['effort_days'].split('–')[0]) for r in rows if r['wave'] == w), 2),
                             round(sum(float(r['effort_days'].split('–')[1]) for r in rows if r['wave'] == w), 2)],
            'complexity': dict(collections.Counter(r['complexity'] for r in rows if r['wave'] == w)),
        } for w in ['P1', 'P2', 'P3', 'P4', 'P5']},
        'pilots': [r['key'] for r in rows if r['pilot']],
        'classic_entries': sum(1 for r in rows if r['source'] == 'classic'),
        'ini_entries': sum(1 for r in rows if r['source'] == 'ini'),
    }
    json.dump(summary, open(os.path.join(OUT_DIR, 'summary.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('saved:', OUT_DIR)


if __name__ == '__main__':
    main()
