package io.github.rwx.rw3d

/**
 * Runtime configuration and toggle state for the LWJGL 3 RW3D renderer.
 * Matches RW3D-1.4.7's `-Drw.*` spirit using a clean `rw3d.*` namespace.
 */
object Rw3dConfig {
    @Volatile
    var enabled: Boolean = readBoolean("rw3d.enabled", false)

    @Volatile
    var wireframe: Boolean = readBoolean("rw3d.wireframe", false)

    @Volatile
    var quality: Int = readInt("rw3d.quality", 1).coerceIn(0, 2)

    @Volatile
    var unbatched: Boolean = readBoolean("rw3d.unbatched", false)

    /** Opt-in LOD3 mesh simplification for distant units; defaults to false for 100% lossless quality. */
    @Volatile
    var allowLod3: Boolean = readBoolean("rw3d.lod3", false)

    fun toggleEnabled(): Boolean {
        val next = !enabled
        enabled = next
        return next
    }

    fun toggleWireframe(): Boolean {
        val next = !wireframe
        wireframe = next
        return next
    }

    fun cycleQuality(): Int {
        val next = (quality + 1) % 3
        quality = next
        return next
    }

    private fun readBoolean(key: String, default: Boolean): Boolean {
        val raw = System.getProperty(key)?.trim()?.lowercase() ?: return default
        return when (raw) {
            "1", "true", "yes", "on" -> true
            "0", "false", "no", "off" -> false
            else -> default
        }
    }

    private fun readInt(key: String, default: Int): Int =
        System.getProperty(key)?.trim()?.toIntOrNull() ?: default
}
