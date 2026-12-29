package io.github.rwx.rw3d

import com.corrodinggames.rts.game.GameLogic
import com.corrodinggames.rts.game.units.UnitType
import com.corrodinggames.rts.gameFramework.GameObject

/**
 * Zero-OpenGL SPI hook allowing the desktop :rw3d (LWJGL 3) module to attach a 3D renderer
 * into :core without introducing LWJGL dependencies on :core or :android.
 */
interface Rw3dRendererHook {
    val isEnabled: Boolean
    var quality: Int
    var wireframe: Boolean

    fun setEnabled(enabled: Boolean)

    fun onDrawWorld(
        game: GameLogic,
        renderList: Array<GameObject>,
        count: Int,
        unitIcons: Boolean,
        delta: Float,
    ): Boolean

    /**
     * Remaps a 2D screen pointer coordinate `(screenX, screenY)` (logical game coords)
     * onto the tilted 3D world ground plane and writes the virtual 2D screen coordinate
     * into `out[0], out[1]`. Returns `false` if 3D is off or pointer is over HUD/minimap.
     */
    fun mapPointerCoords(screenX: Float, screenY: Float, out: FloatArray): Boolean

    fun onMouseButton(button: Int, x: Float, y: Float, pressed: Boolean): Boolean

    fun onMouseDragged(oldX: Float, oldY: Float, newX: Float, newY: Float): Boolean

    fun onMouseWheel(change: Int): Boolean

    fun onKeyPressed(key: Int): Boolean

    /**
     * Writes the 4 clockwise ground-projected viewport corners `[x0,y0, x1,y1, x2,y2, x3,y3]`
     * into [outWorldXY8]. Returns `false` if 3D mode is off or unprojection fails.
     */
    fun getViewportQuad(outWorldXY8: FloatArray): Boolean = false

    /**
     * Submits a building placement preview for 3D holographic rendering. Returns `true`
     * when the 3D renderer handles drawing so the caller skips the 2D preview overlay.
     */
    fun submitPlacementPreview(
        unitType: UnitType,
        worldX: Float,
        worldY: Float,
        radius: Float,
        canPlace: Boolean,
        engageRange: Float,
        footprintLeft: Float,
        footprintTop: Float,
        footprintRight: Float,
        footprintBottom: Float,
        hasFootprint: Boolean,
    ): Boolean = false

    fun clearPlacementPreviews() {}

    fun onAtomicDetonation(worldX: Float, worldY: Float, worldZ: Float) {}

    fun onShutdown()
}

object Rw3dBridge {
    @Volatile
    private var hook: Rw3dRendererHook? = null

    @Volatile
    private var pendingEnabled: Boolean? = null

    @Volatile
    private var pendingQuality: Int? = null

    @Volatile
    private var pendingWireframe: Boolean? = null

    @JvmStatic
    fun register(renderer: Rw3dRendererHook) {
        pendingEnabled?.let { renderer.setEnabled(it) }
        pendingQuality?.let { renderer.quality = it }
        pendingWireframe?.let { renderer.wireframe = it }
        hook = renderer
    }

    @JvmStatic
    fun unregister() {
        Rw3dPortraits.clearCache()
        hook?.onShutdown()
        hook = null
    }

    @JvmStatic
    fun isEnabled(): Boolean = hook?.isEnabled ?: pendingEnabled ?: false

    @JvmStatic
    fun setEnabled(enabled: Boolean) {
        pendingEnabled = enabled
        hook?.setEnabled(enabled)
    }

    @JvmStatic
    fun getQuality(): Int = hook?.quality ?: pendingQuality ?: 1

    @JvmStatic
    fun setQuality(quality: Int) {
        val clamped = quality.coerceIn(0, 2)
        pendingQuality = clamped
        hook?.quality = clamped
    }

    @JvmStatic
    fun isWireframe(): Boolean = hook?.wireframe ?: pendingWireframe ?: false

    @JvmStatic
    fun setWireframe(wireframe: Boolean) {
        pendingWireframe = wireframe
        hook?.wireframe = wireframe
    }

    @JvmStatic
    fun mapPointerCoords(screenX: Float, screenY: Float, out: FloatArray): Boolean {
        val current = hook ?: return false
        if (!current.isEnabled) return false
        return current.mapPointerCoords(screenX, screenY, out)
    }

    @JvmStatic
    fun getViewportQuad(outWorldXY8: FloatArray): Boolean {
        val current = hook ?: return false
        if (!current.isEnabled || outWorldXY8.size < 8) return false
        return current.getViewportQuad(outWorldXY8)
    }

    @JvmStatic
    fun submitPlacementPreview(
        unitType: UnitType,
        worldX: Float,
        worldY: Float,
        radius: Float,
        canPlace: Boolean,
        engageRange: Float,
        footprintLeft: Float,
        footprintTop: Float,
        footprintRight: Float,
        footprintBottom: Float,
        hasFootprint: Boolean,
    ): Boolean {
        val current = hook ?: return false
        if (!current.isEnabled) return false
        return current.submitPlacementPreview(
            unitType, worldX, worldY, radius, canPlace, engageRange,
            footprintLeft, footprintTop, footprintRight, footprintBottom, hasFootprint,
        )
    }

    @JvmStatic
    fun clearPlacementPreviews() {
        hook?.clearPlacementPreviews()
    }

    @JvmStatic
    fun onAtomicDetonation(worldX: Float, worldY: Float, worldZ: Float) {
        val current = hook ?: return
        if (!current.isEnabled) return
        current.onAtomicDetonation(worldX, worldY, worldZ)
    }

    @JvmStatic
    fun onDrawWorld(
        game: GameLogic,
        renderList: Array<GameObject>,
        count: Int,
        unitIcons: Boolean,
        delta: Float,
    ): Boolean {
        val current = hook ?: return false
        if (!current.isEnabled) return false
        return current.onDrawWorld(game, renderList, count, unitIcons, delta)
    }

    @JvmStatic
    fun onMouseButton(button: Int, x: Float, y: Float, pressed: Boolean): Boolean =
        hook?.onMouseButton(button, x, y, pressed) == true

    @JvmStatic
    fun onMouseDragged(oldX: Float, oldY: Float, newX: Float, newY: Float): Boolean =
        hook?.onMouseDragged(oldX, oldY, newX, newY) == true

    @JvmStatic
    fun onMouseWheel(change: Int): Boolean =
        hook?.onMouseWheel(change) == true

    @JvmStatic
    fun onKeyPressed(key: Int): Boolean =
        hook?.onKeyPressed(key) == true

    @JvmStatic
    fun onShutdown() {
        hook?.onShutdown()
    }
}
