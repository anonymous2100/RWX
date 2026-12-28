# -*- coding: utf-8 -*-
"""Assemble the P0 deliverable HTML from CSS + parts + embedded matrix."""
import json
import os
import collections

ROOT = r'D:\001_Codes\RWX'
P0DIR = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.dirname(P0DIR)
OUT = os.path.join(ROOT, 'docs', 'P0-写实美术规范与资产需求矩阵.html')

rows = json.load(open(os.path.join(DATA, 'asset-matrix.json'), encoding='utf-8'))
summary = json.load(open(os.path.join(DATA, 'summary.json'), encoding='utf-8'))

src_cnt = collections.Counter(r['source'] for r in rows)
turret_n = sum(1 for r in rows if r['layers']['turret'])
wreak_n = sum(1 for r in rows if r['layers']['wreak'])
back_n = sum(1 for r in rows if r['layers']['back'])
arms_units = sum(1 for r in rows if r['layers']['arms'] > 0)
arms_total = sum(r['layers']['arms'] for r in rows)
shield_n = sum(1 for r in rows if r['layers']['shield'])
multiframe = sum(1 for r in rows if (r['layers']['frames'] or 1) > 1)
shadow_auto = sum(1 for r in rows if r['layers']['shadow'] == 'auto')
shadow_img = sum(1 for r in rows if r['layers']['shadow'] == 'image')
anim_moving = sum(1 for r in rows if 'moving' in r['layers']['animations'])
anim_idle = sum(1 for r in rows if 'idle' in r['layers']['animations'])
anim_attack = sum(1 for r in rows if 'attack' in r['layers']['animations'])
eff = summary['effort_days']

EXISTING_CHIPS = ''.join([
    f'<span>来源 <b>INI {src_cnt["ini"]}</b> / <b>硬编码 {src_cnt["classic"]}</b> / <b>模组 {src_cnt["builtin_mod"]}</b></span>',
    f'<span>带炮塔 <b>{turret_n}</b></span>',
    f'<span>残骸 <b>{wreak_n}</b></span>',
    f'<span>背层 <b>{back_n}</b></span>',
    f'<span>arm 部件 <b>{arms_units}</b> 单位 / <b>{arms_total}</b> 件</span>',
    f'<span>护盾 <b>{shield_n}</b></span>',
    f'<span>多帧 <b>{multiframe}</b></span>',
    f'<span>自动阴影 <b>{shadow_auto}</b> / 显式阴影 <b>{shadow_img}</b></span>',
    f'<span>动画参数 moving <b>{anim_moving}</b> · idle <b>{anim_idle}</b> · attack <b>{anim_attack}</b></span>',
])

WAVE_DESC = {
    'P1': '垂直切片试点：坦克 / 悬浮坦克 / 自行火炮 / 基础炮塔 / 陆军工厂',
    'P2': '陆军剩余：履带、悬浮、轮式与工程车辆',
    'P3': '空军 + 海军：旋翼、固定翼、舰艇与水下单位',
    'P4': '机甲 + 建筑剩余：双足 / 多足机甲、工厂、资源与防御建筑',
    'P5': '虫族 + 示例单位 + 收尾',
}
wave_rows = []
for w in ['P1', 'P2', 'P3', 'P4', 'P5']:
    info = summary['waves'][w]
    cx = info['complexity']
    lo, hi = info['effort_days']
    star = ' ★' if w == 'P1' else ''
    wave_rows.append(
        f'<tr><td><span class="wave-tag w-{w}">{w}{star}</span></td><td>{WAVE_DESC[w]}</td>'
        f'<td class="nowrap">{info["entries"]}</td>'
        f'<td class="nowrap">{cx.get("S", 0)} / {cx.get("M", 0)} / {cx.get("L", 0)} / {cx.get("XL", 0)}</td>'
        f'<td class="nowrap">{lo:g}–{hi:g}</td></tr>'
    )
wave_rows.append(
    f'<tr><td><b>合计</b></td><td>全部 121 条图册单位</td><td class="nowrap"><b>{summary["entries"]}</b></td>'
    f'<td class="nowrap">{summary["complexity"].get("S", 0)} / {summary["complexity"].get("M", 0)} / {summary["complexity"].get("L", 0)} / {summary["complexity"].get("XL", 0)}</td>'
    f'<td class="nowrap"><b>{eff[0]:g}–{eff[1]:g}</b></td></tr>'
)
WAVE_TABLE = ('<table class="wide"><thead><tr><th>批次</th><th>范围</th><th>条目</th>'
              '<th>S / M / L / XL</th><th>内容粗估人日</th></tr></thead><tbody>' + ''.join(wave_rows) + '</tbody></table>')

rig_cnt = collections.Counter(r['rig_label'] for r in rows)
RIG_CHIPS = ''.join(f'<span>{k} <b>{v}</b></span>' for k, v in rig_cnt.most_common())

PILOT_FOCUS = {
    'c_tank': '验证 INI 单位完整链路：body + turret + barrel + wreak；炮塔旋转中心、后坐、履带滚动；对照原 3 帧序列决定保留帧或转程序化。',
    'hoverTank': '验证硬编码 Java 单位的写实包接管方案（drawable → 写实图层映射覆盖，或运行时注入 graphics override）；悬浮浮动 + 推进器发光；无独立炮塔层时的处理。',
    'c_artillery': '验证「炮管画在 body 内、没有独立 image_turret」的固定火炮车辆：后坐是并入 body 还是拆出 barrel；与 c_tank 共用履带 rig。',
    'c_turret_t1': '验证防御工事分层：base + turret_head + barrel，旋转中心与无阴影配置；建造 / 摧毁状态；作为全部 17 个防御工事的模板。',
    'landFactory': '验证建筑类：硬编码前后层（front / back）→ 单画布分层表达、生产门开合、残骸；作为 9 个工厂 / 基地建筑的模板。',
}
SRC_BADGE = {'ini': ('green', 'INI'), 'classic': ('amber', 'CLASSIC'), 'builtin_mod': ('purple', 'MOD')}
cards = []
for r in sorted([x for x in rows if x['pilot']], key=lambda x: x['idx']):
    bcls, blabel = SRC_BADGE[r['source']]
    if r['source'] == 'ini':
        src_txt = f"INI <code>{r['ini']}</code>"
    elif r['source'] == 'classic':
        src_txt = f"硬编码类 <code>{r['java_class']}</code> · drawable: " + '、'.join(
            os.path.splitext(os.path.basename(d))[0] for d in r['drawables'])
    else:
        src_txt = f"内置模组 <code>{r['ini']}</code>"
    L = r['layers']
    existing = []
    if L['body']: existing.append('body')
    if L['turret']: existing.append('turret')
    if L['wreak']: existing.append('wreak')
    if L['back']: existing.append('back')
    if L['frames'] and L['frames'] > 1: existing.append(f"{L['frames']} 帧")
    cards.append(f'''<div class="pilot">
  <div class="pt"><h4>{r['name']}</h4><span class="pk">{r['key']} · 图册 #{r['idx'] + 1:03d}</span></div>
  <div class="pmeta"><span class="badge amber">P1 试点</span><span class="badge">{r['rig_label']}</span><span class="badge {bcls}">{blabel}</span><span class="cx cx-{r['complexity']}">{r['complexity']}</span><span class="badge">约 {r['effort_days']} 人日</span></div>
  <p><b>来源：</b>{src_txt}</p>
  <p><b>现有层：</b>{' · '.join(existing) or '—'}　<b>目标资产：</b>{' · '.join(r['target_assets'])}</p>
  <div class="focus"><b>验证目标：</b>{PILOT_FOCUS[r['key']]}</div>
</div>''')
PILOT_CARDS = '\n'.join(cards)

placeholders = {
    'CSS': open(os.path.join(P0DIR, 'style.css'), encoding='utf-8').read(),
    'EFFORT': f'{eff[0]:g}–{eff[1]:g}',
    'SRC_INI': str(src_cnt['ini']),
    'SRC_CLASSIC': str(src_cnt['classic']),
    'SRC_MOD': str(src_cnt['builtin_mod']),
    'TURRET_N': str(turret_n),
    'WREAK_N': str(wreak_n),
    'BACK_N': str(back_n),
    'ARMS_N': str(arms_units),
    'ARMS_TOTAL': str(arms_total),
    'SHIELD_N': str(shield_n),
    'MULTIFRAME_N': str(multiframe),
    'SHADOW_AUTO': str(shadow_auto),
    'SHADOW_IMG': str(shadow_img),
    'ANIM_MOVING': str(anim_moving),
    'ANIM_IDLE': str(anim_idle),
    'ANIM_ATTACK': str(anim_attack),
    'EXISTING_CHIPS': EXISTING_CHIPS,
    'WAVE_TABLE': WAVE_TABLE,
    'RIG_CHIPS': RIG_CHIPS,
    'PILOT_CARDS': PILOT_CARDS,
    'CSV_KB': str(round(os.path.getsize(os.path.join(DATA, 'asset-matrix.csv')) / 1024)),
    'JSON_KB': str(round(os.path.getsize(os.path.join(DATA, 'asset-matrix.json')) / 1024)),
    'MATRIX_JSON': json.dumps(rows, ensure_ascii=False, separators=(',', ':')),
}

html = open(os.path.join(P0DIR, 'part_head.html'), encoding='utf-8').read()
html += open(os.path.join(P0DIR, 'part_mid.html'), encoding='utf-8').read()
html += open(os.path.join(P0DIR, 'part_tail.html'), encoding='utf-8').read()

for k, v in placeholders.items():
    html = html.replace('{{' + k + '}}', v)

leftover = [m for m in __import__('re').findall(r'\{\{[A-Z0-9_]+\}\}', html)]
assert not leftover, leftover
with open(OUT, 'w', encoding='utf-8', newline='') as f:
    f.write(html)
print('wrote', OUT)
print('bytes', os.path.getsize(OUT))
print('stats:', dict(src_cnt), 'turret', turret_n, 'wreak', wreak_n, 'back', back_n, 'arms', arms_units, arms_total,
      'shield', shield_n, 'multiframe', multiframe, 'shadow', shadow_auto, shadow_img)
print('pilot cards:', len(cards), '| matrix rows:', len(rows))
