package io.github.rwx.rw3d

import com.corrodinggames.rts.game.units.UnitType
import com.corrodinggames.rts.gameFramework.GameEngine
import com.corrodinggames.rts.gameFramework.graphics.Texture
import io.github.rwx.geometry.Rect
import io.github.rwx.geometry.RectF
import io.github.rwx.render.canvas.Paint
import java.util.Locale

/**
 * Zero-GL 3D unit portrait overlay for RWX's right sidebar and action tooltips.
 * Loads pre-rendered RW3D-1.4.7 portrait PNGs from `/rw3d/portraits/<key>.png` on desktop
 * only when [Rw3dBridge.isEnabled] is true, keeping 2D mode and `:android` completely unaffected.
 */
object Rw3dPortraits {
    private val cacheLock = Any()
    private val textureCache = HashMap<String, Texture?>()
    private val keyCache = HashMap<String, String?>()
    private val src = Rect()
    private val dst = RectF()
    private val paint = Paint().apply { a(255, 255, 255, 255) }
    private val upgradeSuffixRegex = Regex("t[12]$")

    private val aliases: Map<String, String> = mapOf(
        "nukelaucher" to "nukelauncherc",
        "nukelauncher" to "nukelauncherc",
        "antinukelaucher" to "antinukelauncherc",
        "antinukelauncher" to "antinukelauncherc",
        "experimentalcarrier" to "experiementalcarrier",
        "outpost" to "outpostt1",
        "extractor" to "extractort1",
        "fabricator" to "fabricatort1",
    )

    private fun resolveKey(unitType: UnitType, queueOrTechLevel: Int): String? {
        val base = runCatching { unitType.getUnitTypeDescriptionShort() }
            .getOrNull()?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: return null

        val lookupKey = "$base|$queueOrTechLevel"
        synchronized(cacheLock) {
            if (keyCache.containsKey(lookupKey)) return keyCache[lookupKey]
        }

        val candidates = ArrayList<String>(8)
        if (queueOrTechLevel in 2..3) {
            candidates.add("${base.replaceFirst(upgradeSuffixRegex, "")}t$queueOrTechLevel")
        }
        candidates.add(base)
        aliases[base]?.let { candidates.add(it) }
        candidates.add("c_$base")
        if (base.startsWith("c_")) {
            candidates.add(base.removePrefix("c_"))
        }
        candidates.add("${base}t1")

        val resolved = candidates.firstOrNull { candidate ->
            Rw3dPortraits::class.java.getResource("/rw3d/portraits/$candidate.png") != null
        }
        synchronized(cacheLock) {
            keyCache[lookupKey] = resolved
        }
        return resolved
    }

    private fun loadTexture(key: String): Texture? {
        synchronized(cacheLock) {
            if (textureCache.containsKey(key)) return textureCache[key]
        }
        val engine = GameEngine.getInstance()?.renderGraphicsEngine ?: return null
        val stream = Rw3dPortraits::class.java.getResourceAsStream("/rw3d/portraits/$key.png")
        val loaded = if (stream != null) {
            try {
                runCatching { engine.a(stream, true) }.getOrNull()
            } finally {
                runCatching { stream.close() }
            }
        } else {
            null
        }
        synchronized(cacheLock) {
            textureCache[key] = loaded
        }
        return loaded
    }

    /**
     * Suppresses a unit's 2D custom build icon texture when 3D mode is active and a 3D portrait
     * exists, allowing the sidebar to fall through to [tryDraw].
     */
    @JvmStatic
    fun filterBuildIcon(existingIcon: Texture?, unitType: UnitType?): Texture? {
        if (!Rw3dBridge.isEnabled() || existingIcon == null || unitType == null) return existingIcon
        val key = resolveKey(unitType, 1) ?: return existingIcon
        return if (loadTexture(key) != null) null else existingIcon
    }

    /**
     * Draws a pre-rendered RW3D 3D unit portrait matching `Portraits.draw(...)` placement.
     * Returns `false` if 3D mode is off or no portrait exists, so callers fall back to 2D sprites.
     */
    @JvmStatic
    fun tryDraw(
        unitType: UnitType?,
        centerX: Float,
        centerY: Float,
        maxSize: Float,
        queueLevel: Int,
        buttonRect: Rect?,
    ): Boolean {
        if (!Rw3dBridge.isEnabled() || unitType == null) return false
        val engine = GameEngine.getInstance()?.renderGraphicsEngine ?: return false
        val key = resolveKey(unitType, queueLevel) ?: return false
        val tex = loadTexture(key) ?: return false

        val tw = tex.m().toFloat().coerceAtLeast(1f)
        val th = tex.l().toFloat().coerceAtLeast(1f)
        val maxW = if (buttonRect != null) buttonRect.b().toFloat() * 0.94f else maxSize * 0.93f
        val maxH = if (buttonRect != null) buttonRect.c().toFloat() * 0.697f else maxSize * 0.53f
        val scale = minOf(maxW / tw, maxH / th)
        val drawY = if (buttonRect != null) {
            centerY - buttonRect.c().toFloat() * 0.113f
        } else {
            maxOf(centerY, th * scale * 0.5f + 2f)
        }

        val hw = tw * scale * 0.5f
        val hh = th * scale * 0.5f
        src.a(0, 0, tw.toInt(), th.toInt())
        dst.a(centerX - hw, drawY - hh, centerX + hw, drawY + hh)
        engine.a(tex, src, dst, paint)
        return true
    }

    @JvmStatic
    fun clearCache() {
        synchronized(cacheLock) {
            textureCache.clear()
            keyCache.clear()
        }
    }
}
