package io.github.rwx.rw3d

import com.corrodinggames.rts.game.GameLogic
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
