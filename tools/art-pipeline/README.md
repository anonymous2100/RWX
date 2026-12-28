# Realistic Art Pipeline (P1.1)

Scripts that turn AI-generated magenta-background layer renders into the layered realistic style pack
used by the pilot slice (`c_tank`, `hoverTank`, `c_artillery`, `c_turret_t1`, `landFactory`).

## Files

| File | Purpose |
| --- | --- |
| `imgproc.py` | Magenta keying (`extract_rgba`), premultiplied-alpha resize, 512 canvas placement, team-mask extraction, mask tint (preview), soft shadow, compositing, **detail enhancement** (`enhance_rgba` for 512px masters, `sharpen_resampled` for small LODs). |
| `prepare_sources.py` | Reads raw layer renders (`--raw`, default `_p1/raw`) with per-unit placement specs and writes `art-src/units/<unitId>/` (`unit.json`, `layers/*.png`, `layers/*.team.png`, `layers/shadow.png`, `icon.png`, QA previews). Only needed when regenerating masters from scratch; `--only c_artillery,landFactory` rebuilds selected units. **P1.2/P1.3**: `c_artillery` and `landFactory` specs were redrawn as strict top-down art (prompts: orthographic top-down, no perspective tilt, magenta #FF00FF background): c_artillery content 19.2×47 world px (canvas 53.71, gun up); landFactory final slim capsule content 39.8×64 world px (canvas/worldSize 73.14, door down, no crane/ramps, muted blue-grey) after a first 54.5×68 pass still looked oversized next to other units. |
| `export_stylepack.py` | Validates `art-src`, applies the detail pass, exports `art-export/realistic/` (LOD0–5 PNGs, one atlas per LOD, `overrides/*.ini`, `manifest.json`, `validation-report.json|md`), refreshes `art-src` QA previews/icons, and writes the runtime pack in `assets/stylepacks/realistic/` (all LODs, `manifest.json`, per-unit `unit.json`). |

## Commands

```bash
# from the repository root (Python 3.14 with Pillow, numpy, scipy)
python tools/art-pipeline/export_stylepack.py
# optional: rebuild masters from raw AI renders (needs the raw renders folder)
python tools/art-pipeline/prepare_sources.py --raw _p1/raw
```

`export_stylepack.py` exits non-zero if any validation check fails. The runtime pack is loaded by
`core/.../stylepack/RealisticStylePack.kt` at unit-config parse time (INI units) and on first draw
(classic units `hoverTank` / `landFactory`). Toggle: **Settings → Display → Realistic sci-fi style pack**
(preference key `realisticStylePack`, default on).

## LOD ladder (P1.1)

- Runtime textures are exported at 6 levels: **LOD0 512 / LOD1 256 / LOD2 128 / LOD3 64 / LOD4 32 / LOD5 16**.
  LOD0–3 follow P0; LOD4/5 were added so far camera zoom (min zoom makes a tank ~8–14 screen px) does not
  minify a 64px texture by 5–8x.
- `unit.json` / `manifest.json` are schema **v2**: `worldSize` is the constant on-screen footprint at zoom 1.0
  (world px), `lods` is the size ladder, layers reference `fileBase` / `teamMaskBase` (files are
  `<base>@<lod>.png`). `defaultLod` is 1 (256px) and is what INI configs use before the first draw.
- `RealisticStylePack` picks the smallest LOD whose texture is `>= worldSize * zoom * 1.15` (`StylePackLodPolicy`):
  detail is never magnified beyond ~1x and minification stays below ~2.3x, without requiring mipmaps.
  - INI units (`c_tank`, `c_artillery`, `c_turret_t1`): the hook in `CustomUnit.c(float)` re-applies the
    shared `CustomUnitConfig` (textures, team arrays, `frameWidth`, `imageScale`, `turretImageScale`) when
    the zoom bucket changes and refreshes `es/et/eu/ev` + cached base/shadow textures on every unit of that config.
  - Classic units/buildings (`hoverTank`, `landFactory`): LOD is chosen per frame in the draw hook.
  - Team-color variants are generated lazily per LOD and cached.
- **Detail pass**: `enhance_rgba()` (local contrast + unsharp + saturation + mild S-curve, RGB only) runs on the
  512px master; exported LODs get `sharpen_resampled()` (amount 0.32–0.72) so 256–16px stay crisp.
  `art-src/layers/*.png` remain the untouched 512px masters; `art-src` previews/icons are refreshed from the
  enhanced composites on every export.

## Notes

- Source layers are 512×512 RGBA straight alpha, content long edge ~420–450 px, 6%+ safe margin.
- Team mask = auto-extracted green emissive pixels (`layers/<role>.team.png`); tint formula must stay in
  sync with `StylePackTint.kt` (locked by `StylePackTintTest`).
- Raw AI renders (`_p1/raw`) are intermediate and are not required once `art-src` exists.
- Runtime pack size: 149 files / ~4.50 MB (all LODs). Export folder: 163 files / ~9.16 MB.
- P1.2/P1.3 (2026-12-27): `c_tank`, `hoverTank`, `c_turret_t1` keep their P1 art; `c_artillery` (19.2×47) and `landFactory` (final 39.8×64, worldSize 73.14) were redrawn top-down with corrected footprints after feedback about size/perspective. Details and before/after captures: `docs/P1.1-画质优化报告.html` §07.
