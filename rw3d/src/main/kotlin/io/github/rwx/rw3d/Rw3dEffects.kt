package io.github.rwx.rw3d

import com.corrodinggames.rts.game.Projectile
import com.corrodinggames.rts.gameFramework.effects.EffectManager
import org.lwjgl.opengl.GL11
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class DynamicLight(
    val x: Float,
    val y: Float,
    val z: Float,
    val invRadiusSq: Float,
    val r: Float,
    val g: Float,
    val b: Float,
    val strength: Float,
)

/**
 * Bounded bank of up to 6 dynamic world lights matching `common.glsl`:
 * `uniform int flashCount; uniform vec4 flashPosition[6], flashColour[6];`
 */
class DynamicLightBank {
    private val items = ArrayList<DynamicLight>(MAX_LIGHTS + 4)

    val count: Int get() = items.size

    operator fun get(index: Int): DynamicLight = items[index]

    fun clear() {
        items.clear()
    }

    fun add(x: Float, y: Float, z: Float, radius: Float, r: Float, g: Float, b: Float, strength: Float = 1f) {
        if (radius <= 1f || strength <= 0.01f) return
        val invR2 = 1f / (radius * radius)
        val candidate = DynamicLight(x, y, z, invR2, r, g, b, strength)
        if (items.size < MAX_LIGHTS) {
            items.add(candidate)
            return
        }
        var weakestIdx = 0
        var weakestScore = items[0].strength
        for (i in 1 until items.size) {
            if (items[i].strength < weakestScore) {
                weakestScore = items[i].strength
                weakestIdx = i
            }
        }
        if (candidate.strength > weakestScore) {
            items[weakestIdx] = candidate
        }
    }

    companion object {
        const val MAX_LIGHTS = 6
    }
}

/**
 * Collects restrained dynamic explosion/muzzle/work lights and renders 3D tracer bolts,
 * laser beams, sleek cyan/amber nano-build sparks, and compact 3D explosion flares.
 */
object Rw3dEffects {
    private const val FRAME_NANO_RECLAIM = 5
    private const val FRAME_NANO_BUILD = 6

    fun collectDynamicLights(
        bank: DynamicLightBank,
        centerX: Float,
        centerY: Float,
        maxRange: Float,
        elevationAt: (Float, Float) -> Float,
    ) {
        bank.clear()
        val maxRangeSq = maxRange * maxRange
        var addedBuildLight = false
        var addedReclaimLight = false

        val effects = EffectManager.effects
        for (i in effects.indices) {
            val e = effects[i] ?: continue
            if (!e.isActive || e.isUiEffect) continue
            val dx = e.posX - centerX
            val dy = e.posY - centerY
            if (dx * dx + dy * dy > maxRangeSq) continue

            if (e.frameIndex == FRAME_NANO_BUILD) {
                if (!addedBuildLight) {
                    val gz = elevationAt(e.posX, e.posY).coerceAtLeast(0f) + e.posZ.coerceAtLeast(0f) + 6f
                    bank.add(e.posX, e.posY, gz, 48f, 0.20f, 0.90f, 0.65f, 0.28f)
                    addedBuildLight = true
                }
                continue
            }
            if (e.frameIndex == FRAME_NANO_RECLAIM) {
                if (!addedReclaimLight) {
                    val gz = elevationAt(e.posX, e.posY).coerceAtLeast(0f) + e.posZ.coerceAtLeast(0f) + 6f
                    bank.add(e.posX, e.posY, gz, 42f, 0.95f, 0.58f, 0.18f, 0.22f)
                    addedReclaimLight = true
                }
                continue
            }

            if (!e.isLight && !e.isLaser) continue
            if (e.alpha <= 0.25f) continue

            val rgb = e.startColor
            val r = (((rgb ushr 16) and 0xFF) / 255f).coerceAtLeast(0.45f)
            val g = (((rgb ushr 8) and 0xFF) / 255f).coerceAtLeast(0.25f)
            val b = ((rgb and 0xFF) / 255f).coerceAtLeast(0.10f)
            val strength = (e.alpha * if (e.isLight) 1.6f else 0.75f).coerceIn(0.2f, 2.0f)
            val radius = (if (e.isLight) 160f else 90f) * e.scaleFrom.coerceIn(0.6f, 2.2f)
            val gz = elevationAt(e.posX, e.posY).coerceAtLeast(0f) + e.posZ.coerceAtLeast(0f) + 6f
            bank.add(e.posX, e.posY, gz, radius, r, g, b, strength)
        }

        val projectiles = Projectile.a
        for (i in 0 until projectiles.size) {
            val p = projectiles.get(i) ?: continue
            if (p.isDestroyed || p.lifeTimer <= 0f) continue
            val dx = p.posX - centerX
            val dy = p.posY - centerY
            if (dx * dx + dy * dy > maxRangeSq) continue
            val rgb = p.color
            val r = if (rgb != 0) ((rgb ushr 16) and 0xFF) / 255f else 1.0f
            val g = if (rgb != 0) ((rgb ushr 8) and 0xFF) / 255f else 0.72f
            val b = if (rgb != 0) (rgb and 0xFF) / 255f else 0.25f
            val gz = elevationAt(p.posX, p.posY).coerceAtLeast(0f) + p.posZ.coerceAtLeast(0f) + 4f
            bank.add(p.posX, p.posY, gz, 90f, r, g, b, 0.70f)
        }
    }

    fun drawProjectilesAndEffects(
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        elevationAt: (Float, Float) -> Float,
    ) {
        val prevBlend = GL11.glIsEnabled(GL11.GL_BLEND)
        val prevDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK)

        GL11.glEnable(GL11.GL_BLEND)
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE)
        GL11.glDepthMask(false)

        // 1. Projectiles as bright 3D tracer bolts
        GL11.glLineWidth(2.4f)
        GL11.glBegin(GL11.GL_LINES)
        val projectiles = Projectile.a
        for (i in 0 until projectiles.size) {
            val p = projectiles.get(i) ?: continue
            if (p.isDestroyed || p.lifeTimer <= 0f) continue
            if (p.posX < minX || p.posX > maxX || p.posY < minY || p.posY > maxY) continue

            val z = elevationAt(p.posX, p.posY).coerceAtLeast(0f) + p.posZ.coerceAtLeast(0f) + 4f
            val vx = p.velocityX
            val vy = p.velocityY
            val vz = p.velocityZ
            val vLen = sqrt(vx * vx + vy * vy + vz * vz)
            val tailLen = if (p.isInstantHit) 32f else 14f
            val tx: Float
            val ty: Float
            val tz: Float
            if (vLen > 1e-3f) {
                tx = p.posX - (vx / vLen) * tailLen
                ty = p.posY - (vy / vLen) * tailLen
                tz = z - (vz / vLen) * tailLen
            } else {
                tx = p.posX
                ty = p.posY
                tz = z - 4f
            }

            val rgb = p.color
            val r = if (rgb != 0) ((rgb ushr 16) and 0xFF) / 255f else 1.0f
            val g = if (rgb != 0) ((rgb ushr 8) and 0xFF) / 255f else 0.80f
            val b = if (rgb != 0) (rgb and 0xFF) / 255f else 0.25f

            GL11.glColor4f(r, g, b, 0.95f)
            GL11.glVertex3f(p.posX, p.posY, z)
            GL11.glColor4f(r * 0.6f, g * 0.4f, b * 0.2f, 0.15f)
            GL11.glVertex3f(tx, ty, tz)
        }
        GL11.glEnd()

        val effects = EffectManager.effects

        // 2. 3D Laser beams (outer colored glow + crisp white core)
        GL11.glLineWidth(3.6f)
        GL11.glBegin(GL11.GL_LINES)
        for (i in effects.indices) {
            val e = effects[i] ?: continue
            if (!e.isActive || e.isUiEffect || !e.isLaser) continue
            val a = e.alpha.coerceIn(0f, 1f)
            if (a <= 0.04f) continue
            val z0 = elevationAt(e.posX, e.posY).coerceAtLeast(0f) + e.posZ.coerceAtLeast(0f) + 5f
            val z1 = elevationAt(e.laserTargetX, e.laserTargetY).coerceAtLeast(0f) + e.laserTargetZ.coerceAtLeast(0f) + 5f
            val rgb = e.startColor
            val r = if (rgb != 0) ((rgb ushr 16) and 0xFF) / 255f else 0.35f
            val g = if (rgb != 0) ((rgb ushr 8) and 0xFF) / 255f else 0.92f
            val b = if (rgb != 0) (rgb and 0xFF) / 255f else 1.0f
            GL11.glColor4f(r, g, b, a * 0.55f)
            GL11.glVertex3f(e.posX, e.posY, z0)
            GL11.glVertex3f(e.laserTargetX, e.laserTargetY, z1)
        }
        GL11.glEnd()

        GL11.glLineWidth(1.4f)
        GL11.glBegin(GL11.GL_LINES)
        for (i in effects.indices) {
            val e = effects[i] ?: continue
            if (!e.isActive || e.isUiEffect || !e.isLaser) continue
            val a = e.alpha.coerceIn(0f, 1f)
            if (a <= 0.04f) continue
            val z0 = elevationAt(e.posX, e.posY).coerceAtLeast(0f) + e.posZ.coerceAtLeast(0f) + 5f
            val z1 = elevationAt(e.laserTargetX, e.laserTargetY).coerceAtLeast(0f) + e.laserTargetZ.coerceAtLeast(0f) + 5f
            GL11.glColor4f(0.92f, 1.0f, 1.0f, a * 0.95f)
            GL11.glVertex3f(e.posX, e.posY, z0)
            GL11.glVertex3f(e.laserTargetX, e.laserTargetY, z1)
        }
        GL11.glEnd()
        GL11.glLineWidth(1.0f)

        // 3. Nano build/repair/reclaim streaks & real explosion/light 3D star flares
        GL11.glBegin(GL11.GL_TRIANGLES)
        for (i in effects.indices) {
            val e = effects[i] ?: continue
            if (!e.isActive || e.isUiEffect || e.isLaser) continue
            if (e.posX < minX || e.posX > maxX || e.posY < minY || e.posY > maxY) continue
            val a = e.alpha.coerceIn(0f, 1f)
            if (a <= 0.05f) continue

            val frame = e.frameIndex
            if (frame == FRAME_NANO_BUILD || frame == FRAME_NANO_RECLAIM) {
                val z = elevationAt(e.posX, e.posY).coerceAtLeast(0f) + e.posZ.coerceAtLeast(0f) + 6f
                val vx = e.velocityX
                val vy = e.velocityY
                val spd = sqrt(vx * vx + vy * vy)
                val dx = if (spd > 0.05f) vx / spd else 1f
                val dy = if (spd > 0.05f) vy / spd else 0f
                val px = -dy
                val py = dx
                val len = (5.0f + spd * 1.1f).coerceIn(5f, 9f)
                val halfW = 1.05f

                val isBuild = frame == FRAME_NANO_BUILD
                val r = if (isBuild) 0.22f else 1.0f
                val g = if (isBuild) 0.96f else 0.68f
                val b = if (isBuild) 0.72f else 0.22f

                val tipX = e.posX + dx * (len * 0.45f)
                val tipY = e.posY + dy * (len * 0.45f)
                val tailX = e.posX - dx * (len * 0.55f)
                val tailY = e.posY - dy * (len * 0.55f)

                // Tapered glowing energy streak
                GL11.glColor4f(r, g, b, a * 0.85f)
                GL11.glVertex3f(tipX, tipY, z)
                GL11.glColor4f(r * 0.5f, g * 0.6f, b * 0.5f, 0.05f)
                GL11.glVertex3f(tailX + px * halfW, tailY + py * halfW, z)
                GL11.glVertex3f(tailX - px * halfW, tailY - py * halfW, z)

                // Small bright tip spark diamond
                val cr = if (isBuild) 0.85f else 1.0f
                val cg = if (isBuild) 1.0f else 0.93f
                val cb = if (isBuild) 0.95f else 0.72f
                val spark = 0.85f
                GL11.glColor4f(cr, cg, cb, a * 0.95f)
                GL11.glVertex3f(tipX - spark, tipY, z + spark)
                GL11.glVertex3f(tipX + spark, tipY, z)
                GL11.glVertex3f(tipX, tipY, z - spark)
                continue
            }

            // Skip plain grey/white smoke/dust particles in the additive flash pass
            val rgb = e.startColor
            val cr = ((rgb ushr 16) and 0xFF) / 255f
            val cg = ((rgb ushr 8) and 0xFF) / 255f
            val cb = (rgb and 0xFF) / 255f
            val chroma = max(cr, max(cg, cb)) - min(cr, min(cg, cb))
            if (!e.isLight && (rgb == 0 || chroma < 0.14f)) continue

            val lifeMax = e.lifeMax.coerceAtLeast(1f)
            val progress = (1f - (e.lifeTimer / lifeMax)).coerceIn(0f, 1f)
            val scale = (e.scaleFrom + (e.scaleTo - e.scaleFrom) * progress).coerceIn(0.35f, 2.6f)
            val sz = (if (e.isLight) 12f else 6.5f) * scale
            val z = elevationAt(e.posX, e.posY).coerceAtLeast(0f) + e.posZ.coerceAtLeast(0f) + 5f

            val r = if (rgb != 0) cr else 1.0f
            val g = if (rgb != 0) cg else 0.58f
            val b = if (rgb != 0) cb else 0.20f

            // Compact crossed 3D star flare
            GL11.glColor4f(r, g, b, a * 0.60f)
            // X-axis fin
            GL11.glVertex3f(e.posX - sz, e.posY, z)
            GL11.glVertex3f(e.posX + sz, e.posY, z)
            GL11.glVertex3f(e.posX, e.posY + sz * 0.22f, z + sz * 0.35f)
            // Y-axis fin
            GL11.glVertex3f(e.posX, e.posY - sz, z)
            GL11.glVertex3f(e.posX, e.posY + sz, z)
            GL11.glVertex3f(e.posX + sz * 0.22f, e.posY, z + sz * 0.35f)
            // Vertical spike
            GL11.glVertex3f(e.posX - sz * 0.28f, e.posY, z)
            GL11.glVertex3f(e.posX + sz * 0.28f, e.posY, z)
            GL11.glVertex3f(e.posX, e.posY, z + sz * 1.15f)
            // Subtle warm inner horizontal cross
            if (abs(sz) > 2f) {
                GL11.glColor4f(1.0f, 0.92f, 0.72f, a * 0.45f)
                GL11.glVertex3f(e.posX - sz * 0.45f, e.posY, z)
                GL11.glVertex3f(e.posX + sz * 0.45f, e.posY, z)
                GL11.glVertex3f(e.posX, e.posY + sz * 0.45f, z)
            }
        }
        GL11.glEnd()

        GL11.glDepthMask(prevDepthMask)
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA)
        if (!prevBlend) GL11.glDisable(GL11.GL_BLEND)
    }
}
