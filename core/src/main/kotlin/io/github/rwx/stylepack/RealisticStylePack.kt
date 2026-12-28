package io.github.rwx.stylepack

import com.corrodinggames.rts.game.PlayerTeam
import com.corrodinggames.rts.game.units.BaseUnit
import com.corrodinggames.rts.game.units.OrderableUnit
import com.corrodinggames.rts.game.units.UnitTypeEnum
import com.corrodinggames.rts.game.units.buildings.BaseBuilding
import com.corrodinggames.rts.game.units.custom.CustomUnit
import com.corrodinggames.rts.game.units.custom.CustomUnitConfig
import com.corrodinggames.rts.gameFramework.GameEngine
import com.corrodinggames.rts.gameFramework.file.FileHelper
import com.corrodinggames.rts.gameFramework.graphics.Texture
import io.github.rwx.geometry.Rect
import io.github.rwx.geometry.RectF
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.IdentityHashMap

/** LOD ladder shared by the art pipeline and the runtime: index -> texture size in px. */
val DEFAULT_STYLE_LODS: List<Int> = listOf(512, 256, 128, 64, 32, 16)

@Serializable
data class StylePackManifest(
    val schemaVersion: Int = 2,
    val id: String = "realistic",
    val version: String = "",
    val defaultLod: Int = 1,
    val canvas: Int = 512,
    val lods: List<Int> = DEFAULT_STYLE_LODS,
    val units: List<String> = emptyList(),
)

@Serializable
data class StyleAnchor(
    val pivot: List<Float> = listOf(0.5f, 0.5f),
    val turretPivot: List<Float> = listOf(0.5f, 0.5f),
    val muzzles: List<List<Float>> = emptyList(),
    val exhausts: List<List<Float>> = emptyList(),
)

@Serializable
data class StyleLayer(
    val id: String,
    val role: String,
    val z: Int = 10,
    val rotatesWith: String = "body",
    /** Base file name without LOD suffix, e.g. "body" -> body@<lod>.png. */
    val fileBase: String = "",
    /** Team mask base without LOD suffix, e.g. "body.team" -> body.team@<lod>.png. */
    val teamMaskBase: String? = null,
)

@Serializable
data class StyleUnitRig(
    val schemaVersion: Int = 2,
    val unitId: String,
    val runtimeName: String = "",
    val rig: String = "",
    val entryType: String = "ini",
    val defaultLod: Int = 1,
    /** Constant on-screen footprint at camera zoom 1.0, in world px (independent of the LOD in use). */
    val worldSize: Float = 0f,
    /** Turret/barrel footprint at zoom 1.0; defaults to [worldSize] when missing. */
    val turretWorldSize: Float = 0f,
    val lods: List<Int> = DEFAULT_STYLE_LODS,
    val canvas: Int = 512,
    val anchor: StyleAnchor = StyleAnchor(),
    val layers: List<StyleLayer> = emptyList(),
    val shadowBase: String? = null,
    val icon: String? = null,
    val building: Boolean = false,
) {
    fun lodSize(lod: Int): Int = lods.getOrNull(lod) ?: 0

    fun resolvedTurretWorldSize(): Float = if (turretWorldSize > 0f) turretWorldSize else worldSize
}

/**
 * Zoom-adaptive LOD policy.
 *
 * The game draws unit sprites in world coordinates and applies the camera zoom as a canvas scale,
 * so one world px becomes `zoom` screen px. We pick the smallest LOD whose texture is at least
 * [SUPERSAMPLE] times the required screen footprint, which keeps minification <= ~2.3x and
 * magnification <= 1x (no blurry upscaled 64px textures at high zoom).
 */
object StylePackLodPolicy {
    const val SUPERSAMPLE: Float = 1.15f

    fun chooseLod(targetScreenPx: Float, lods: List<Int>): Int {
        if (lods.isEmpty()) return 0
        val smallestIdx = lods.indices.minByOrNull { lods[it] } ?: 0
        val largestIdx = lods.indices.maxByOrNull { lods[it] } ?: 0
        if (!targetScreenPx.isFinite() || targetScreenPx <= 0f) return smallestIdx
        val wanted = targetScreenPx * SUPERSAMPLE
        var bestIdx = -1
        var bestSize = Int.MAX_VALUE
        for (i in lods.indices) {
            val size = lods[i]
            if (size >= wanted && size < bestSize) {
                bestSize = size
                bestIdx = i
            }
        }
        if (bestIdx >= 0) return bestIdx
        return if (wanted > lods[largestIdx]) largestIdx else smallestIdx
    }
}

/**
 * Realistic sci-fi style pack (P1 slice, P1.1 detail/resolution pass).
 *
 * - INI units (c_tank, c_artillery, c_turret_t1): graphics override after CustomUnitConfigParser.parse,
 *   re-applied before drawing when the camera zoom moves to another LOD bucket.
 * - Classic hard-coded units (hoverTank, landFactory): draw hooks from OrderableUnit / BaseBuilding,
 *   LOD chosen per frame from the current zoom.
 * - Textures are shipped at 512/256/128/64/32/16 px. The runtime picks the LOD matching the current
 *   screen footprint, so zoomed-in views stay detailed and zoomed-out views stay crisp.
 * - Controlled by SettingsEngine.realisticStylePack; falls back to classic art when disabled or when a
 *   rig/texture is missing.
 * - Pure client-side visuals: no gameplay fields, collision, or network data are touched.
 */
object RealisticStylePack {
    private const val PACK_DIR = "stylepacks/realistic"
    private const val TAG = "RealisticStylePack"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /** All textures of one unit at one LOD, plus lazily generated team-color variants. */
    private class LodTextures(
        val lod: Int,
        val size: Int,
        val raw: Map<String, Texture>,
        val masks: Map<String, Texture>,
        val shadow: Texture?,
    ) {
        private val teamArrays = HashMap<String, Array<Texture?>>()

        fun raw(role: String): Texture? = raw[role]

        /** Full 10-entry team array (INI configs index it directly by team color index). */
        @Synchronized
        fun teamVariantsAll(role: String): Array<Texture>? {
            val base = raw[role] ?: return null
            val mask = masks[role] ?: return null
            val arr = teamArrays.getOrPut(role) { arrayOfNulls(10) }
            if (arr[0] == null) arr[0] = base
            val basePixels = base.argbPixelsCopy ?: return null
            val maskPixels = mask.argbPixelsCopy ?: return null
            for (idx in 1 until 10) {
                if (arr[idx] == null) {
                    arr[idx] = tintVariant(base, basePixels, maskPixels, idx) ?: return null
                }
            }
            @Suppress("UNCHECKED_CAST")
            return arr as Array<Texture>
        }

        /** Single team variant (classic units only need the drawing team's color). */
        @Synchronized
        fun teamVariant(role: String, teamIndex: Int): Texture? {
            val base = raw[role] ?: return null
            if (teamIndex <= 0) return base
            val arr = teamArrays.getOrPut(role) { arrayOfNulls(10) }
            arr[0] = base
            arr[teamIndex]?.let { return it }
            val mask = masks[role] ?: return base
            val basePixels = base.argbPixelsCopy ?: return base
            val maskPixels = mask.argbPixelsCopy ?: return base
            val variant = tintVariant(base, basePixels, maskPixels, teamIndex) ?: return base
            arr[teamIndex] = variant
            return variant
        }
    }

    private class UnitRuntime(val rig: StyleUnitRig) {
        private val lodCache = HashMap<Int, LodTextures?>()

        fun lodTextures(lod: Int): LodTextures? {
            synchronized(lodCache) {
                if (lodCache.containsKey(lod)) return lodCache[lod]
            }
            val loaded = loadLodTextures(rig, lod)
            synchronized(lodCache) { lodCache[lod] = loaded }
            return loaded
        }
    }

    @Volatile
    private var initialized = false
    private var manifest: StylePackManifest? = null
    private val rigCache = HashMap<String, StyleUnitRig?>()
    private val runtimeCache = HashMap<String, UnitRuntime?>()
    private val configLods = IdentityHashMap<CustomUnitConfig, Int>()

    // ------------------------------------------------------------------ state / loading

    fun isEnabled(): Boolean {
        return try {
            val engine = GameEngine.getInstance()
            engine?.settingsEngine?.realisticStylePack ?: false
        } catch (t: Throwable) {
            false
        }
    }

    private fun log(message: String) {
        try {
            GameEngine.log("$TAG: $message")
        } catch (_: Throwable) {
        }
    }

    internal fun chooseLod(rig: StyleUnitRig, zoom: Float): Int =
        StylePackLodPolicy.chooseLod(rig.worldSize * zoom, rig.lods)

    private fun ensureInit() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
            try {
                val text = readAssetText("$PACK_DIR/manifest.json")
                if (text == null) {
                    log("manifest not found at $PACK_DIR/manifest.json; pack inactive")
                    return
                }
                val parsed = json.decodeFromString(StylePackManifest.serializer(), text)
                manifest = parsed
                log("loaded manifest version=${parsed.version} defaultLod=${parsed.defaultLod} units=${parsed.units.size}")
            } catch (t: Throwable) {
                manifest = null
                log("manifest parse failed: $t")
            }
        }
    }

    private fun readAssetText(path: String): String? {
        return try {
            val stream = FileHelper.openFileByPath(path) ?: return null
            stream.use { input -> input.readBytes().toString(Charsets.UTF_8) }
        } catch (t: Throwable) {
            log("read failed $path: $t")
            null
        }
    }

    fun rig(unitId: String): StyleUnitRig? {
        if (!isEnabled()) return null
        ensureInit()
        val m = manifest ?: return null
        if (unitId !in m.units) return null
        synchronized(rigCache) {
            if (rigCache.containsKey(unitId)) return rigCache[unitId]
        }
        var parsed: StyleUnitRig? = null
        try {
            val text = readAssetText("$PACK_DIR/units/$unitId/unit.json")
            if (text != null) {
                parsed = json.decodeFromString(StyleUnitRig.serializer(), text)
            }
        } catch (t: Throwable) {
            log("unit rig parse failed for $unitId: $t")
        }
        synchronized(rigCache) { rigCache[unitId] = parsed }
        return parsed
    }

    private fun runtimeFor(unitId: String): UnitRuntime? {
        synchronized(runtimeCache) {
            if (runtimeCache.containsKey(unitId)) return runtimeCache[unitId]
        }
        val rig = rig(unitId) ?: return null
        val runtime = UnitRuntime(rig)
        synchronized(runtimeCache) { runtimeCache[unitId] = runtime }
        return runtime
    }

    private fun loadTexture(path: String): Texture? {
        return try {
            val engine = GameEngine.getInstance() ?: return null
            val ge = engine.renderGraphicsEngine ?: return null
            val stream = FileHelper.openFileByPath(path) ?: run {
                log("texture missing: $path")
                return null
            }
            stream.use { input ->
                val tex = ge.a(input, false)
                tex.useLinearFilter(true)
                tex
            }
        } catch (t: Throwable) {
            log("texture load failed $path: $t")
            null
        }
    }

    private fun loadLodTextures(rig: StyleUnitRig, lod: Int): LodTextures? {
        val size = rig.lodSize(lod)
        if (size <= 0) {
            log("rig ${rig.unitId} has no lod $lod (lods=${rig.lods})")
            return null
        }
        return try {
            val dir = "$PACK_DIR/units/${rig.unitId}"
            val raw = HashMap<String, Texture>()
            val masks = HashMap<String, Texture>()
            for (layer in rig.layers) {
                val base = layer.fileBase.takeIf { it.isNotBlank() } ?: layer.role
                val tex = loadTexture("$dir/$base@$lod.png") ?: continue
                raw[layer.role] = tex
                val maskBase = layer.teamMaskBase
                if (!maskBase.isNullOrBlank()) {
                    loadTexture("$dir/$maskBase@$lod.png")?.let { masks[layer.role] = it }
                }
            }
            if (!raw.containsKey("body")) {
                log("rig ${rig.unitId} lod=$lod has no loadable body texture")
                null
            } else {
                val shadow = rig.shadowBase?.takeIf { it.isNotBlank() }?.let { loadTexture("$dir/$it@$lod.png") }
                LodTextures(lod, size, raw, masks, shadow)
            }
        } catch (t: Throwable) {
            log("lod load failed for ${rig.unitId}@$lod: $t")
            null
        }
    }

    private fun tintVariant(base: Texture, basePixels: IntArray, maskPixels: IntArray, idx: Int): Texture? {
        return try {
            val count = basePixels.size
            if (maskPixels.size < count) return null
            val teamArgb = PlayerTeam.i(idx)
            val pixels = IntArray(count) {
                val maskAlpha = (maskPixels[it] ushr 24) and 0xFF
                StylePackTint.tintArgb(basePixels[it], maskAlpha, teamArgb)
            }
            val w = base.width()
            val h = base.height()
            val variant = base.a(w, h, false)
            variant.setCommittedArgbPixels(pixels)
            variant.p()
            variant.useLinearFilter(true)
            variant
        } catch (t: Throwable) {
            log("team variant $idx failed: $t")
            null
        }
    }

    // ------------------------------------------------------------------ INI units

    private fun configLod(config: CustomUnitConfig): Int? = synchronized(configLods) { configLods[config] }

    private fun recordConfigLod(config: CustomUnitConfig, lod: Int) {
        synchronized(configLods) { configLods[config] = lod }
    }

    private fun applyLodToConfig(config: CustomUnitConfig, rig: StyleUnitRig, lt: LodTextures, resetAnimations: Boolean = false) {
        val body = lt.raw("body") ?: return
        val turret = lt.raw("turret")
        config.baseTexture = body
        config.image_turret = turret
        lt.raw("wreak")?.let { config.image_wreak = it }
        config.shadowTexture = lt.shadow

        config.total_frames = 1
        config.frameColumns = 1
        // Frame size is in texture pixels AND scales the unit bounds; world footprint stays constant
        // because imageScale is recomputed as worldSize / textureSize for every LOD.
        config.frameWidth = lt.size
        config.frameHeight = lt.size
        if (resetAnimations) config.rwxClearAnimations()
        config.imageScale = rig.worldSize / lt.size
        config.turretImageScale = rig.resolvedTurretWorldSize() / lt.size
        // Realistic turret/barrel layers are authored around the canvas center (= base ring pivot);
        // center turret mounts so rotation pivots on the artwork pivot.
        config.turrets?.forEach { t ->
            t.offsetX = 0f
            t.offsetY = 0f
            t.imageDrawOffsetX = 0f
            t.imageDrawOffsetY = 0f
        }

        val bodyTeam = lt.teamVariantsAll("body")
        config.teamColoredBaseTextures = bodyTeam ?: Array(10) { body }
        if (turret != null) {
            val turretTeam = lt.teamVariantsAll("turret")
            if (turretTeam != null) {
                config.teamColoredTurretTextures = turretTeam
                config.teamColorsOnTurret = true
            } else {
                config.teamColoredTurretTextures = null
                config.teamColorsOnTurret = false
            }
        } else {
            config.teamColoredTurretTextures = null
            config.teamColorsOnTurret = false
        }
    }

    /** Called at the end of CustomUnitConfigParser.parse for every parsed unit config. */
    @JvmStatic
    fun applyToUnitConfig(config: CustomUnitConfig?) {
        if (config == null || !isEnabled()) return
        val unitId = config.name ?: return
        val rig = rig(unitId) ?: return
        if (rig.entryType != "ini" || rig.worldSize <= 0f) return
        val lod = if (rig.lodSize(rig.defaultLod) > 0) rig.defaultLod else chooseLod(rig, 1f)
        val rt = runtimeFor(unitId) ?: return
        val lt = rt.lodTextures(lod) ?: return
        applyLodToConfig(config, rig, lt, resetAnimations = true)
        recordConfigLod(config, lod)
        log("applied INI override to $unitId (lod=$lod ${lt.size}px world=${rig.worldSize}px)")
    }

    /** Keeps every existing unit of the shared config in sync right after a config LOD swap. */
    private fun syncAllUnitsOfConfig(config: CustomUnitConfig, size: Int) {
        try {
            val units = BaseUnit.getGlobalUnitList()
            for (i in 0 until units.size) {
                val u = units[i]
                if (u is CustomUnit && u.unitConfig === config && (u.es != size || u.et != size)) {
                    u.rwxApplyLodFrame(size)
                }
            }
        } catch (t: Throwable) {
            log("unit frame sync failed: $t")
        }
    }

    /**
     * Called at the start of CustomUnit.c(float) before sizes/scales are read.
     * Swaps the shared config textures when the zoom-selected LOD changes and keeps the per-unit
     * pixel extents (es/et/eu/ev) plus cached base/shadow textures in sync.
     */
    @JvmStatic
    fun prepareCustomUnit(unit: CustomUnit?, gameEngine: GameEngine?) {
        if (unit == null || gameEngine == null || !isEnabled()) return
        val config = unit.unitConfig ?: return
        val unitId = config.name ?: return
        val rig = rig(unitId) ?: return
        if (rig.entryType != "ini" || rig.worldSize <= 0f) return
        val lod = chooseLod(rig, gameEngine.zoom)
        val rt = runtimeFor(unitId) ?: return
        val lt = rt.lodTextures(lod) ?: return
        if (configLod(config) != lod) {
            applyLodToConfig(config, rig, lt)
            recordConfigLod(config, lod)
            syncAllUnitsOfConfig(config, lt.size)
        } else if (unit.es != lt.size || unit.et != lt.size) {
            unit.rwxApplyLodFrame(lt.size)
        }
    }

    /**
     * Extra layer pass for INI units: draws the "barrel" layer on top of the engine's turret layer.
     * Runs right after GameViewUtils.a(orderableUnit) in CustomUnit.c(float); the turret world position
     * (orderableUnit.F(i)) already includes engine recoil, so the barrel inherits recoil automatically.
     */
    @JvmStatic
    fun drawCustomUnitExtras(unit: CustomUnit?, gameEngine: GameEngine?) {
        if (unit == null || gameEngine == null || !isEnabled() || unit.isDead) return
        val config = unit.unitConfig ?: return
        val unitId = config.name ?: return
        val rig = rig(unitId) ?: return
        if (rig.entryType != "ini" || rig.worldSize <= 0f) return
        val lod = chooseLod(rig, gameEngine.zoom)
        val lt = runtimeFor(unitId)?.lodTextures(lod) ?: return
        val barrel = lt.raw("barrel") ?: return
        val ge = gameEngine.renderGraphicsEngine ?: return
        val paint = unit.getRenderPaint()
        val levels = unit.movementLevels ?: return
        val count = minOf(unit.getTechLevel(), levels.size)
        if (count <= 0) return
        val teamIndex = unit.team?.getTeamColorIndex() ?: 0
        val tex = lt.teamVariant("barrel", teamIndex) ?: barrel
        val scale = rig.resolvedTurretWorldSize() / lt.size
        for (i in 0 until count) {
            val pos = unit.F(i)
            val sx = pos.x - gameEngine.viewpointXSnapped
            val sy = (pos.y - gameEngine.viewpointYSnapped) - unit.posZ - pos.z
            ge.k()
            if (scale != 1f) ge.a(scale, scale, sx, sy)
            ge.a(levels[i].targetX + 90.0f, sx, sy)
            ge.b(tex, (sx - tex.t) - unit.h(i), (sy - tex.u) - unit.i(i), paint)
            ge.l()
        }
    }

    // ------------------------------------------------------------------ classic mobile units

    /** Hook at the top of OrderableUnit.c(float). Returns true when the unit was drawn by the style pack. */
    @JvmStatic
    fun drawClassicUnit(unit: OrderableUnit?, gameEngine: GameEngine?): Boolean {
        if (unit == null || gameEngine == null || !isEnabled()) return false
        if (unit is CustomUnit) return false
        val unitId = (unit.r() as? UnitTypeEnum)?.name ?: return false
        val rig = rig(unitId) ?: return false
        if (rig.entryType != "classic" || rig.building || rig.worldSize <= 0f) return false
        val rt = runtimeFor(unitId) ?: return false
        val ge = gameEngine.renderGraphicsEngine ?: return false
        val lt = rt.lodTextures(chooseLod(rig, gameEngine.zoom)) ?: return false

        val scale = (rig.worldSize / lt.size) * unit.getRenderScale()
        if (scale <= 0f) return true
        val offset = unit.getRenderOffset()
        val sx = unit.posX + offset.x - gameEngine.viewpointXSnapped
        val sy = unit.posY + offset.y - unit.posZ - gameEngine.viewpointYSnapped
        val rot = unit.getRenderRotation(false) - 90.0f

        if (!unit.isDead) {
            val shadow = lt.shadow
            if (shadow != null && unit.canDrawShadow()) {
                ge.k()
                if (scale != 1f) ge.a(scale, scale, sx + 2f, sy + 2f)
                ge.a(shadow, sx + 2f, sy + 2f, rot, null)
                ge.l()
            }
        }
        val teamIndex = unit.team?.getTeamColorIndex() ?: 0
        val tex = if (unit.isDead) {
            lt.raw("wreak")
        } else {
            lt.teamVariant("body", teamIndex) ?: lt.raw("body")
        }
        if (tex != null) {
            ge.k()
            if (scale != 1f) ge.a(scale, scale, sx, sy)
            ge.a(tex, sx, sy, rot, unit.getRenderPaint())
            ge.l()
        }
        return true
    }

    // ------------------------------------------------------------------ classic buildings

    private fun classicBuildingRuntime(building: BaseBuilding): Pair<StyleUnitRig, UnitRuntime>? {
        if (!isEnabled()) return null
        val unitId = (building.r() as? UnitTypeEnum)?.name ?: return null
        val rig = rig(unitId) ?: return null
        if (rig.entryType != "classic" || !rig.building || rig.worldSize <= 0f) return null
        val rt = runtimeFor(unitId) ?: return null
        return rig to rt
    }

    /** Hook at the top of BaseBuilding.c(float). Returns true when the building was drawn by the style pack. */
    @JvmStatic
    fun drawClassicBuilding(building: BaseBuilding?, gameEngine: GameEngine?): Boolean {
        if (building == null || gameEngine == null) return false
        val (rig, rt) = classicBuildingRuntime(building) ?: return false
        val ge = gameEngine.renderGraphicsEngine ?: return false
        val lt = rt.lodTextures(chooseLod(rig, gameEngine.zoom)) ?: return false
        val teamIndex = building.team?.getTeamColorIndex() ?: 0
        val tex = if (building.isDead) {
            lt.raw("wreak") ?: return false
        } else {
            lt.teamVariant("body", teamIndex) ?: lt.raw("body") ?: return false
        }
        val half = rig.worldSize * 0.5f
        val cx = building.posX - gameEngine.viewpointXSnapped
        val cy = building.posY - gameEngine.viewpointYSnapped
        val src = Rect(0, 0, tex.width(), tex.height())
        lt.shadow?.let { shadow ->
            val sd = RectF(cx - half + 2.5f, cy - half + 2.5f, cx + half + 2.5f, cy + half + 2.5f)
            ge.a(shadow, src, sd, null)
        }
        val dst = RectF(cx - half, cy - half, cx + half, cy + half)
        ge.a(tex, src, dst, building.getBuildingPaint())
        return true
    }

    /** True when the building is drawn by the style pack, so legacy overlay layers must be skipped. */
    @JvmStatic
    fun isClassicBuildingStyled(building: BaseBuilding?): Boolean {
        if (building == null) return false
        return classicBuildingRuntime(building) != null
    }
}
