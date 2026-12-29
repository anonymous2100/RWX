package io.github.rwx.rw3d

import com.corrodinggames.rts.game.units.custom.CustomUnit
import org.lwjgl.opengl.GL11
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

data class LegTransform(
    val dx: Float,
    val dy: Float,
    val dz: Float,
    val pitchDeg: Float,
)

/**
 * Pure-math gait solver for biped mechs (`code == 7`) and multi-legged spiders (`code == 12`),
 * plus a lightweight two-segment 3D leg drawer for extruded Mod units with `LegInstance[]`.
 */
object Rw3dStride {
    fun computeBipedLeg(
        walkPhase: Float,
        legPhase: Float,
        strideAmp: Float,
        moveBlend: Float,
    ): LegTransform {
        val blend = moveBlend.coerceIn(0f, 1f)
        if (blend <= 0.001f || strideAmp <= 0.001f) {
            return LegTransform(0f, 0f, 0f, 0f)
        }
        val phase = walkPhase + legPhase
        val dy = sin(phase) * strideAmp * 0.42f * blend
        val dz = max(0f, cos(phase)) * (strideAmp * 0.35f).coerceAtMost(4.5f) * blend
        val pitchDeg = sin(phase) * 14f * blend
        return LegTransform(0f, dy, dz, pitchDeg)
    }

    /**
     * Transforms a world-space foot coordinate `(footWorldX, footWorldY)` into RWM3 local space
     * (rotated by `-hullYawDeg`) and returns the clamped offset from `(restLocalX, restLocalY)`.
     */
    fun computeSpiderLeg(
        unitX: Float,
        unitY: Float,
        hullYawDeg: Float,
        restLocalX: Float,
        restLocalY: Float,
        footWorldX: Float,
        footWorldY: Float,
        footHeight: Float,
        moving: Boolean,
    ): LegTransform {
        val wx = footWorldX - unitX
        val wy = footWorldY - unitY
        val rad = Math.toRadians((-hullYawDeg).toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val localX = wx * c - wy * s
        val localY = wx * s + wy * c
        val dx = (localX - restLocalX).coerceIn(-18f, 18f)
        val dy = (localY - restLocalY).coerceIn(-18f, 18f)
        val dz = (footHeight.coerceIn(0f, 12f) + if (moving) 1.5f else 0f) * 0.65f
        val pitchDeg = (dy * 0.65f).coerceIn(-12f, 12f)
        return LegTransform(dx, dy, dz, pitchDeg)
    }

    /** Draws simple two-segment 3D mechanical legs for Mod relief units carrying `legInstances`. */
    fun drawModCustomLegs(
        unit: CustomUnit,
        baseZ: Float,
        elevationAt: (Float, Float) -> Float,
    ) {
        val legs = unit.legInstances ?: return
        val cfgLegs = unit.unitConfig?.legConfig ?: return
        val count = legs.size.coerceAtMost(cfgLegs.size)
        if (count == 0) return

        val bodyRad = Math.toRadians(unit.direction.toDouble())
        val bc = cos(bodyRad).toFloat()
        val bs = sin(bodyRad).toFloat()
        val hipZ = baseZ + 6.5f

        GL11.glLineWidth(3.0f)
        GL11.glColor3f(0.24f, 0.27f, 0.30f)
        GL11.glBegin(GL11.GL_LINES)
        for (i in 0 until count) {
            val leg = legs[i] ?: continue
            val lc = cfgLegs[i] ?: continue
            // Attach point rotated with unit body
            val hx = unit.posX + lc.attachX * bc - lc.attachY * bs
            val hy = unit.posY + lc.attachX * bs + lc.attachY * bc
            val fx = leg.x
            val fy = leg.y
            val fz = elevationAt(fx, fy).coerceAtLeast(0f) + leg.height.coerceIn(0f, 14f)
            val kx = (hx + fx) * 0.5f
            val ky = (hy + fy) * 0.5f
            val kz = max(hipZ, fz) + 5.5f

            GL11.glVertex3f(hx, hy, hipZ)
            GL11.glVertex3f(kx, ky, kz)
            GL11.glVertex3f(kx, ky, kz)
            GL11.glVertex3f(fx, fy, fz)
        }
        GL11.glEnd()
        GL11.glLineWidth(1.0f)
    }
}

class StrideTracker {
    private class Entry(var phase: Float, var blend: Float, var lastSeenFrame: Long)

    private val entries = HashMap<Long, Entry>()
    private var frameCounter = 0L

    fun beginFrame() {
        frameCounter++
        if (frameCounter % 300L == 0L && entries.size > 64) {
            val cutoff = frameCounter - 180L
            entries.entries.removeAll { it.value.lastSeenFrame < cutoff }
        }
    }

    fun sample(unitId: Long, vx: Float, vy: Float, dtSeconds: Float): Pair<Float, Float> {
        val e = entries.getOrPut(unitId) { Entry(0f, 0f, frameCounter) }
        e.lastSeenFrame = frameCounter
        val speed = hypot(vx.toDouble(), vy.toDouble()).toFloat()
        val dt = dtSeconds.coerceIn(0f, 0.1f)
        if (speed > 0.08f) {
            e.phase += speed * dt * 6.5f
            if (e.phase > TWO_PI) e.phase -= TWO_PI
            e.blend = (e.blend + dt * 6.0f).coerceAtMost(1f)
        } else {
            e.blend = (e.blend - dt * 5.0f).coerceAtLeast(0f)
        }
        return e.phase to e.blend
    }

    fun clear() {
        entries.clear()
        frameCounter = 0L
    }

    companion object {
        private const val TWO_PI = (Math.PI * 2.0).toFloat()
    }
}
