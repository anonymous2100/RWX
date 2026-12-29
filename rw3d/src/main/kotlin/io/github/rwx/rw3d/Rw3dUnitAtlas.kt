package io.github.rwx.rw3d

import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL12
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt

data class AtlasRegion(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
)

private class PendingAtlasUpload(
    val region: AtlasRegion,
    val rgba: ByteArray,
)

/**
 * Dynamic 2048x2048 RGBA shelf-packed texture atlas matching `hull.frag`'s
 * `texture2D(unitAtlas, sampleUV / 2048.)` protocol.
 *
 * Encodes Rusted Warfare's green team-color mask directly into the alpha channel
 * (`ink.a`), normalizing team-tinted RGB to neutral luminance so `hull.frag` applies
 * exact team paint with zero green cast.
 */
class Rw3dUnitAtlas {
    private val regions = HashMap<String, AtlasRegion>()
    private val pendingUploads = ArrayList<PendingAtlasUpload>()
    private var cursorX = PADDING
    private var cursorY = PADDING
    private var shelfHeight = 0
    private var texId = 0

    val textureId: Int get() = texId
    val regionCount: Int get() = regions.size

    fun getRegion(key: String): AtlasRegion? = regions[key]

    fun getLastPackedRgbaForTest(key: String): ByteArray? =
        pendingUploads.lastOrNull { it.region == regions[key] }?.rgba

    /**
     * Packs a sub-rectangle of [srcArgb] into the atlas and queues it for GPU upload.
     * Reuses the existing [AtlasRegion] if [key] was already packed.
     */
    fun allocateAndPack(
        key: String,
        srcArgb: IntArray,
        srcW: Int,
        srcH: Int,
        subX: Int = 0,
        subY: Int = 0,
        subW: Int = srcW,
        subH: Int = srcH,
    ): AtlasRegion? {
        regions[key]?.let { return it }
        if (srcW <= 0 || srcH <= 0 || subW <= 0 || subH <= 0) return null
        val clampedX = subX.coerceIn(0, srcW - 1)
        val clampedY = subY.coerceIn(0, srcH - 1)
        val w = subW.coerceIn(1, (srcW - clampedX).coerceAtMost(MAX_ENTRY_SIZE))
        val h = subH.coerceIn(1, (srcH - clampedY).coerceAtMost(MAX_ENTRY_SIZE))

        if (cursorX + w + PADDING > ATLAS_SIZE) {
            cursorX = PADDING
            cursorY += shelfHeight + PADDING
            shelfHeight = 0
        }
        if (cursorY + h + PADDING > ATLAS_SIZE) {
            return null
        }

        val region = AtlasRegion(cursorX, cursorY, w, h)
        cursorX += w + PADDING
        shelfHeight = max(shelfHeight, h)

        val rgba = ByteArray(w * h * 4)
        for (py in 0 until h) {
            val sy = clampedY + py
            val srcRow = sy * srcW
            val dstRow = py * w * 4
            for (px in 0 until w) {
                val sx = clampedX + px
                val argb = srcArgb[srcRow + sx]
                val o = dstRow + px * 4
                val a = (argb ushr 24) and 0xFF
                if (a < 16) {
                    rgba[o] = 0; rgba[o + 1] = 0; rgba[o + 2] = 0; rgba[o + 3] = 0
                    continue
                }
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                val maxRb = max(r, b)
                val greenExcess = g - maxRb
                if (greenExcess > 22 && g > 40) {
                    val teamWeight = (greenExcess.toFloat() / g.toFloat()).coerceIn(0f, 1f)
                    val luma = (0.24f * r + 0.65f * g + 0.11f * b).roundToInt().coerceIn(0, 255)
                    // Neutralize green channel so hull.frag dyes cleanly with uniform teamColor
                    val nr = (r + (luma - r) * teamWeight).roundToInt().coerceIn(0, 255)
                    val ng = (g + (luma - g) * teamWeight).roundToInt().coerceIn(0, 255)
                    val nb = (b + (luma - b) * teamWeight).roundToInt().coerceIn(0, 255)
                    rgba[o] = nr.toByte()
                    rgba[o + 1] = ng.toByte()
                    rgba[o + 2] = nb.toByte()
                    rgba[o + 3] = (teamWeight * 255f).roundToInt().coerceIn(0, 255).toByte()
                } else {
                    rgba[o] = r.toByte()
                    rgba[o + 1] = g.toByte()
                    rgba[o + 2] = b.toByte()
                    rgba[o + 3] = 0
                }
            }
        }

        regions[key] = region
        pendingUploads.add(PendingAtlasUpload(region, rgba))
        return region
    }

    /** Creates the 2048x2048 GL texture on first call and uploads any queued sub-regions. */
    fun ensureUploaded(): Int {
        if (texId == 0) {
            val id = GL11.glGenTextures()
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, id)
            GL11.glTexImage2D(
                GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8,
                ATLAS_SIZE, ATLAS_SIZE, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, null as ByteBuffer?,
            )
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)
            texId = id
        }
        if (pendingUploads.isNotEmpty()) {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId)
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1)
            for (i in pendingUploads.indices) {
                val up = pendingUploads[i]
                val buf = ByteBuffer.allocateDirect(up.rgba.size).order(ByteOrder.nativeOrder())
                buf.put(up.rgba).flip()
                GL11.glTexSubImage2D(
                    GL11.GL_TEXTURE_2D, 0,
                    up.region.x, up.region.y, up.region.w, up.region.h,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf,
                )
            }
            pendingUploads.clear()
        }
        return texId
    }

    fun dispose() {
        if (texId != 0) {
            GL11.glDeleteTextures(texId)
            texId = 0
        }
        pendingUploads.clear()
        regions.clear()
        cursorX = PADDING
        cursorY = PADDING
        shelfHeight = 0
    }

    companion object {
        const val ATLAS_SIZE = 2048
        private const val PADDING = 2
        private const val MAX_ENTRY_SIZE = 256
    }
}
