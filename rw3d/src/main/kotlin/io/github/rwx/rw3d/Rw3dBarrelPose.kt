package io.github.rwx.rw3d

import com.corrodinggames.rts.game.units.BaseUnit
import kotlin.math.atan2
import kotlin.math.hypot

data class BarrelPose(
    val recoilOffset: Float,
    val pitchDeg: Float,
)

/**
 * Pure-math recoil kickback and elevation pitch solver for gun barrels (`code == 10`).
 * In RWM3 local space, forward is `-Y`, so:
 * - Positive `recoilOffset` slides backward along `+Y`.
 * - Positive `pitchDeg` elevates the muzzle toward `+Z` (applied as `-pitchDeg` around `+X`).
 */
object Rw3dBarrelPose {
    fun computeRecoilOffset(
        cooldownRemaining: Float,
        maxCooldown: Float,
        maxRecoil: Float = 3.2f,
    ): Float {
        if (cooldownRemaining <= 0f || maxCooldown <= 1e-3f || maxRecoil <= 0f) return 0f
        val frac = (cooldownRemaining / maxCooldown).coerceIn(0f, 1f)
        if (frac <= 0.55f) return 0f
        val t = (frac - 0.55f) / 0.45f
        return t * t * maxRecoil
    }

    fun computePitchDegrees(
        dx: Float,
        dy: Float,
        dz: Float,
        maxElevationDeg: Float = 42f,
        minDepressionDeg: Float = -10f,
    ): Float {
        val horiz = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(8f)
        val deg = Math.toDegrees(atan2(dz.toDouble(), horiz.toDouble())).toFloat()
        return deg.coerceIn(minDepressionDeg, maxElevationDeg)
    }
}

class BarrelPoseTracker {
    private class CooldownState(var observedMax: Float, var lastSeenFrame: Long)

    private val states = HashMap<Long, CooldownState>()
    private var frameCounter = 0L

    fun beginFrame() {
        frameCounter++
        if (frameCounter % 300L == 0L && states.size > 128) {
            val cutoff = frameCounter - 240L
            states.entries.removeAll { it.value.lastSeenFrame < cutoff }
        }
    }

    fun resolve(unit: BaseUnit, turretIndex: Int, maxRecoil: Float = 3.2f): BarrelPose {
        val levels = unit.movementLevels ?: return BarrelPose(0f, 0f)
        if (turretIndex !in levels.indices) return BarrelPose(0f, 0f)
        val md = levels[turretIndex] ?: return BarrelPose(0f, 0f)

        val key = (unit.objectId shl 6) xor (turretIndex.toLong() and 0x3FL)
        val st = states.getOrPut(key) { CooldownState(0f, frameCounter) }
        st.lastSeenFrame = frameCounter

        val cd = md.rotation
        if (cd > st.observedMax) {
            st.observedMax = cd
        }
        val recoil = Rw3dBarrelPose.computeRecoilOffset(cd, st.observedMax, maxRecoil)

        val target = md.targetUnit
        val pitch = if (target != null && !target.isDead) {
            Rw3dBarrelPose.computePitchDegrees(
                target.posX - unit.posX,
                target.posY - unit.posY,
                target.posZ - unit.posZ,
            )
        } else {
            0f
        }
        return BarrelPose(recoil, pitch)
    }

    fun clear() {
        states.clear()
        frameCounter = 0L
    }
}
