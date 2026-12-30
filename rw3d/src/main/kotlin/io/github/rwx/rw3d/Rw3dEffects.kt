package io.github.rwx.rw3d

import com.corrodinggames.rts.game.Projectile
import com.corrodinggames.rts.game.units.BaseUnit
import com.corrodinggames.rts.gameFramework.GameObject
import com.corrodinggames.rts.gameFramework.effects.EffectManager
import org.lwjgl.opengl.GL11
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

class AtomicCloudInstance(
    val x: Float,
    val y: Float,
    val z: Float,
    var age: Float = 0f,
    val scale: Float = 165f,
)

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
 * volumetric camera-facing laser beams, nano-build sparks, 3D Fresnel shield domes,
 * compact 3D explosion flares, and raymarched `column.frag` atomic mushroom clouds.
 */
object Rw3dEffects {
    private const val FRAME_NANO_RECLAIM = 5
    private const val FRAME_NANO_BUILD = 6
    const val ATOMIC_MAX_AGE = 4.3f
    private const val MAX_ATOMIC_CLOUDS = 8

    private val atomicLock = Any()
    private val atomicClouds = ArrayList<AtomicCloudInstance>(MAX_ATOMIC_CLOUDS)

    private const val SHIELD_LON_SEGS = 16
    private const val SHIELD_LAT_SEGS = 6
    private val SHIELD_LAT_SIN = FloatArray(SHIELD_LAT_SEGS + 1) { sin((it.toDouble() / SHIELD_LAT_SEGS) * (PI * 0.5)).toFloat() }
    private val SHIELD_LAT_COS = FloatArray(SHIELD_LAT_SEGS + 1) { cos((it.toDouble() / SHIELD_LAT_SEGS) * (PI * 0.5)).toFloat() }
    private val SHIELD_LON_SIN = FloatArray(SHIELD_LON_SEGS + 1) { sin((it.toDouble() / SHIELD_LON_SEGS) * (2.0 * PI)).toFloat() }
    private val SHIELD_LON_COS = FloatArray(SHIELD_LON_SEGS + 1) { cos((it.toDouble() / SHIELD_LON_SEGS) * (2.0 * PI)).toFloat() }

    fun spawnAtomicCloud(x: Float, y: Float, z: Float, scale: Float = 165f) {
        synchronized(atomicLock) {
            if (atomicClouds.size >= MAX_ATOMIC_CLOUDS) {
                atomicClouds.removeAt(0)
            }
            atomicClouds.add(AtomicCloudInstance(x, y, z, age = 0f, scale = scale))
        }
    }

    fun updateAtomicClouds(deltaSeconds: Float) {
        val dt = deltaSeconds.coerceIn(0f, 0.25f)
        if (dt <= 0f) return
        synchronized(atomicLock) {
            val it = atomicClouds.iterator()
            while (it.hasNext()) {
                val c = it.next()
                c.age += dt
                if (c.age >= ATOMIC_MAX_AGE) {
                    it.remove()
                }
            }
        }
    }

    fun activeAtomicCloudCount(): Int = synchronized(atomicLock) { atomicClouds.size }

    fun clearAtomicClouds() {
        synchronized(atomicLock) { atomicClouds.clear() }
    }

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

        synchronized(atomicLock) {
            for (i in atomicClouds.indices) {
                val c = atomicClouds[i]
                if (c.age >= 3.2f) continue
                val dx = c.x - centerX
                val dy = c.y - centerY
                if (dx * dx + dy * dy > maxRangeSq * 2.5f) continue
                val fade = (1f - c.age / 3.2f).coerceIn(0f, 1f)
                val strength = (0.6f + 1.8f * exp(-c.age * 1.4f)) * fade
                val gz = elevationAt(c.x, c.y).coerceAtLeast(0f) + c.z.coerceAtLeast(0f) + 28f + c.age * 20f
                bank.add(c.x, c.y, gz, 380f, 1.0f, 0.68f, 0.28f, strength)
            }
        }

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
        eyeX: Float,
        eyeY: Float,
        eyeZ: Float,
        elevationAt: (Float, Float) -> Float,
        restoreDepthMask: Boolean = true,
        restoreBlend: Boolean = false,
    ) {
        GL11.glEnable(GL11.GL_BLEND)
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE)
        GL11.glDepthMask(false)

        // 1. Projectiles as bright 3D tracer bolts
        GL11.glLineWidth(2.4f)
        GL11.glBegin(GL11.GL_LINES)
        val projectiles = Projectile.a
        for (i in 0 until projectiles.size) {
            val p = projectiles.get(i) ?: continue
            if (p.isDestroyed || p.lifeTimer <= 0f || p.isBeam) continue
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

        // 2. Camera-facing 3D volumetric laser beams (Effect.isLaser & Projectile.isBeam)
        GL11.glBegin(GL11.GL_QUADS)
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
            emitVolumetricBeam(
                e.posX, e.posY, z0,
                e.laserTargetX, e.laserTargetY, z1,
                eyeX, eyeY, eyeZ,
                r, g, b, a,
                outerHalfW = 4.6f,
                innerHalfW = 1.6f,
            )
        }
        for (i in 0 until projectiles.size) {
            val p = projectiles.get(i) ?: continue
            if (p.isDestroyed || p.lifeTimer <= 0f) continue
            if (!p.isBeam && p.template?.hasBeamImage != true) continue
            val tx: Float
            val ty: Float
            val tzRaw: Float
            val target = p.targetUnit
            if (target != null) {
                tx = target.posX + p.trackOffsetX
                ty = target.posY + p.trackOffsetY
                tzRaw = target.posZ
            } else {
                tx = p.targetX + p.trackOffsetX
                ty = p.targetY + p.trackOffsetY
                tzRaw = p.targetZ
            }
            val z0 = elevationAt(p.posX, p.posY).coerceAtLeast(0f) + p.posZ.coerceAtLeast(0f) + 5f
            val z1 = elevationAt(tx, ty).coerceAtLeast(0f) + tzRaw.coerceAtLeast(0f) + 5f
            val rgb = p.color
            val r = if (rgb != 0) ((rgb ushr 16) and 0xFF) / 255f else 0.45f
            val g = if (rgb != 0) ((rgb ushr 8) and 0xFF) / 255f else 0.90f
            val b = if (rgb != 0) (rgb and 0xFF) / 255f else 1.0f
            emitVolumetricBeam(
                p.posX, p.posY, z0,
                tx, ty, z1,
                eyeX, eyeY, eyeZ,
                r, g, b, 0.92f,
                outerHalfW = 5.4f,
                innerHalfW = 1.9f,
            )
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

        GL11.glDepthMask(restoreDepthMask)
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA)
        if (!restoreBlend) GL11.glDisable(GL11.GL_BLEND)
    }

    /**
     * Draws translucent Fresnel 3D energy shield domes around units with active shields.
     * Complements `hull.frag`'s surface `shieldCoat`.
     */
    fun drawShieldDomes(
        renderList: Array<GameObject>,
        count: Int,
        camera: Rw3dCamera,
        seconds: Float,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        elevationAt: (Float, Float) -> Float,
        restoreDepthMask: Boolean = true,
        restoreBlend: Boolean = false,
    ) {
        val limit = count.coerceAtMost(renderList.size)

        var anyStarted = false
        val eyeX = camera.eyeX
        val eyeY = camera.eyeY
        val eyeZ = camera.eyeZ

        for (i in 0 until limit) {
            val unit = renderList[i] as? BaseUnit ?: continue
            if (unit.isDead || unit.shield <= 0f || unit.unitEnergyMax <= 0f) continue
            val r = (unit.radius.takeIf { it > 1f } ?: 14f) * 1.32f
            if (unit.posX < minX - r || unit.posX > maxX + r ||
                unit.posY < minY - r || unit.posY > maxY + r
            ) {
                continue
            }
            if (!anyStarted) {
                GL11.glEnable(GL11.GL_BLEND)
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE)
                GL11.glDepthMask(false)
                GL11.glBegin(GL11.GL_QUADS)
                anyStarted = true
            }

            val ratio = (unit.shield / unit.unitEnergyMax).coerceIn(0.08f, 1f)
            val cx = unit.posX
            val cy = unit.posY
            val cz = elevationAt(cx, cy).coerceAtLeast(0f) + unit.posZ.coerceAtLeast(0f)
            val domeH = r * 0.92f
            val scanZ = ((seconds * 0.85f) % 1.0f)

            for (la in 0 until SHIELD_LAT_SEGS) {
                val sp0 = SHIELD_LAT_SIN[la]; val cp0 = SHIELD_LAT_COS[la]
                val sp1 = SHIELD_LAT_SIN[la + 1]; val cp1 = SHIELD_LAT_COS[la + 1]

                for (lo in 0 until SHIELD_LON_SEGS) {
                    val ct0 = SHIELD_LON_COS[lo]; val st0 = SHIELD_LON_SIN[lo]
                    val ct1 = SHIELD_LON_COS[lo + 1]; val st1 = SHIELD_LON_SIN[lo + 1]

                    emitShieldVertex(cx, cy, cz, r, domeH, cp0 * ct0, cp0 * st0, sp0, eyeX, eyeY, eyeZ, ratio, scanZ)
                    emitShieldVertex(cx, cy, cz, r, domeH, cp0 * ct1, cp0 * st1, sp0, eyeX, eyeY, eyeZ, ratio, scanZ)
                    emitShieldVertex(cx, cy, cz, r, domeH, cp1 * ct1, cp1 * st1, sp1, eyeX, eyeY, eyeZ, ratio, scanZ)
                    emitShieldVertex(cx, cy, cz, r, domeH, cp1 * ct0, cp1 * st0, sp1, eyeX, eyeY, eyeZ, ratio, scanZ)
                }
            }
        }

        if (anyStarted) {
            GL11.glEnd()
            GL11.glDepthMask(restoreDepthMask)
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA)
            if (!restoreBlend) GL11.glDisable(GL11.GL_BLEND)
        }
    }

    /** Renders active raymarched `column.frag` atomic mushroom clouds sorted back-to-front. */
    fun drawAtomicClouds(
        camera: Rw3dCamera,
        lighting: Rw3dLighting,
        elevationAt: (Float, Float) -> Float,
        restoreDepthMask: Boolean = true,
        restoreBlend: Boolean = false,
    ) {
        val snapshot: List<AtomicCloudInstance> = synchronized(atomicLock) {
            if (atomicClouds.isEmpty()) return
            atomicClouds.map { AtomicCloudInstance(it.x, it.y, it.z, it.age, it.scale) }
        }
        val eyeX = camera.eyeX
        val eyeY = camera.eyeY
        val eyeZ = camera.eyeZ

        val sorted = snapshot.sortedByDescending { c ->
            val dx = c.x - eyeX
            val dy = c.y - eyeY
            val dz = c.z - eyeZ
            dx * dx + dy * dy + dz * dz
        }

        GL11.glEnable(GL11.GL_BLEND)
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA)
        GL11.glDepthMask(false)

        val stepSize = if (Rw3dConfig.quality >= 2) 0.048f else 0.065f
        for (c in sorted) {
            val baseZ = elevationAt(c.x, c.y).coerceAtLeast(0f) + c.z.coerceAtLeast(0f)
            val open = 1f - exp(-c.age * 3.3f)
            val hFrac = 0.14f + 0.56f * open + 0.26f * c.age
            val centerZ = baseZ + c.scale * hFrac * 0.62f

            var lx = eyeX - c.x
            var ly = eyeY - c.y
            var lz = eyeZ - centerZ
            val lLen = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(1e-4f)
            lx /= lLen; ly /= lLen; lz /= lLen

            // Orthonormal billboard basis matching `column.frag`'s rightward/upward/look
            val worldUpZ = if (abs(lz) > 0.94f) 0f else 1f
            val worldUpY = if (abs(lz) > 0.94f) 1f else 0f
            var rx = worldUpY * lz - worldUpZ * ly
            var ry = worldUpZ * lx
            var rz = -worldUpY * lx
            val rLen = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-4f)
            rx /= rLen; ry /= rLen; rz /= rLen

            val ux = ly * rz - lz * ry
            val uy = lz * rx - lx * rz
            val uz = lx * ry - ly * rx

            val halfSpan = c.scale * 1.15f
            val usedShader = lighting.beginColumn(rx, ry, rz, ux, uy, uz, lx, ly, lz, c.age, stepSize)
            if (usedShader) {
                GL11.glBegin(GL11.GL_QUADS)
                GL11.glTexCoord2f(-1f, -1f)
                GL11.glVertex3f(c.x - rx * halfSpan - ux * halfSpan, c.y - ry * halfSpan - uy * halfSpan, centerZ - rz * halfSpan - uz * halfSpan)
                GL11.glTexCoord2f(1f, -1f)
                GL11.glVertex3f(c.x + rx * halfSpan - ux * halfSpan, c.y + ry * halfSpan - uy * halfSpan, centerZ + rz * halfSpan - uz * halfSpan)
                GL11.glTexCoord2f(1f, 1f)
                GL11.glVertex3f(c.x + rx * halfSpan + ux * halfSpan, c.y + ry * halfSpan + uy * halfSpan, centerZ + rz * halfSpan + uz * halfSpan)
                GL11.glTexCoord2f(-1f, 1f)
                GL11.glVertex3f(c.x - rx * halfSpan + ux * halfSpan, c.y - ry * halfSpan + uy * halfSpan, centerZ - rz * halfSpan + uz * halfSpan)
                GL11.glEnd()
                lighting.endProgram()
            } else {
                // Fixed-function fireball fallback when column shader is unavailable
                val fade = (1f - (c.age / ATOMIC_MAX_AGE)).coerceIn(0f, 1f)
                val rad = c.scale * (0.28f + 0.35f * open)
                GL11.glColor4f(1.0f, 0.56f, 0.16f, fade * 0.72f)
                GL11.glBegin(GL11.GL_QUADS)
                GL11.glVertex3f(c.x - rx * rad - ux * rad, c.y - ry * rad - uy * rad, centerZ - rz * rad - uz * rad)
                GL11.glVertex3f(c.x + rx * rad - ux * rad, c.y + ry * rad - uy * rad, centerZ + rz * rad - uz * rad)
                GL11.glVertex3f(c.x + rx * rad + ux * rad, c.y + ry * rad + uy * rad, centerZ + rz * rad + uz * rad)
                GL11.glVertex3f(c.x - rx * rad + ux * rad, c.y - ry * rad + uy * rad, centerZ - rz * rad + uz * rad)
                GL11.glEnd()
            }
        }

        GL11.glDepthMask(restoreDepthMask)
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA)
        if (!restoreBlend) GL11.glDisable(GL11.GL_BLEND)
    }

    private fun emitVolumetricBeam(
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        eyeX: Float, eyeY: Float, eyeZ: Float,
        r: Float, g: Float, b: Float,
        alpha: Float,
        outerHalfW: Float,
        innerHalfW: Float,
    ) {
        val dx = x1 - x0; val dy = y1 - y0; val dz = z1 - z0
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 0.5f) return
        val ux = dx / len; val uy = dy / len; val uz = dz / len
        val mx = (x0 + x1) * 0.5f; val my = (y0 + y1) * 0.5f; val mz = (z0 + z1) * 0.5f
        val vx = eyeX - mx; val vy = eyeY - my; val vz = eyeZ - mz
        // Side vector perpendicular to beam direction and view ray
        var sx = uy * vz - uz * vy
        var sy = uz * vx - ux * vz
        var sz = ux * vy - uy * vx
        val sLen = sqrt(sx * sx + sy * sy + sz * sz)
        if (sLen < 1e-4f) {
            sx = 1f; sy = 0f; sz = 0f
        } else {
            sx /= sLen; sy /= sLen; sz /= sLen
        }

        // Outer soft colored glow ribbon
        GL11.glColor4f(r, g, b, alpha * 0.36f)
        GL11.glVertex3f(x0 - sx * outerHalfW, y0 - sy * outerHalfW, z0 - sz * outerHalfW)
        GL11.glVertex3f(x1 - sx * outerHalfW, y1 - sy * outerHalfW, z1 - sz * outerHalfW)
        GL11.glVertex3f(x1 + sx * outerHalfW, y1 + sy * outerHalfW, z1 + sz * outerHalfW)
        GL11.glVertex3f(x0 + sx * outerHalfW, y0 + sy * outerHalfW, z0 + sz * outerHalfW)

        // Bright inner core ribbon
        GL11.glColor4f(0.94f, 0.99f, 1.0f, alpha * 0.92f)
        GL11.glVertex3f(x0 - sx * innerHalfW, y0 - sy * innerHalfW, z0 - sz * innerHalfW)
        GL11.glVertex3f(x1 - sx * innerHalfW, y1 - sy * innerHalfW, z1 - sz * innerHalfW)
        GL11.glVertex3f(x1 + sx * innerHalfW, y1 + sy * innerHalfW, z1 + sz * innerHalfW)
        GL11.glVertex3f(x0 + sx * innerHalfW, y0 + sy * innerHalfW, z0 + sz * innerHalfW)

        // Small endpoint impact flare
        val fSz = outerHalfW * 1.4f
        GL11.glColor4f(1.0f, 0.96f, 0.88f, alpha * 0.72f)
        GL11.glVertex3f(x1 - sx * fSz, y1 - sy * fSz, z1 - sz * fSz)
        GL11.glVertex3f(x1 - ux * fSz, y1 - uy * fSz, z1 - uz * fSz)
        GL11.glVertex3f(x1 + sx * fSz, y1 + sy * fSz, z1 + sz * fSz)
        GL11.glVertex3f(x1 + ux * fSz, y1 + uy * fSz, z1 + uz * fSz)
    }

    private fun emitShieldVertex(
        cx: Float, cy: Float, cz: Float,
        r: Float, domeH: Float,
        nx: Float, ny: Float, nz: Float,
        eyeX: Float, eyeY: Float, eyeZ: Float,
        ratio: Float,
        scanZ: Float,
    ) {
        val wx = cx + nx * r
        val wy = cy + ny * r
        val wz = cz + nz * domeH
        var vx = eyeX - wx; var vy = eyeY - wy; var vz = eyeZ - wz
        val vLen = sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(1e-4f)
        vx /= vLen; vy /= vLen; vz /= vLen
        val ndotv = abs(nx * vx + ny * vy + nz * vz).coerceIn(0f, 1f)
        val fresnel = (1f - ndotv) * (1f - ndotv)
        val scanBand = (1f - (abs(nz - scanZ) * 6f).coerceIn(0f, 1f)) * 0.16f
        val alpha = ((0.03f + 0.34f * fresnel + scanBand) * (0.45f + 0.55f * ratio)).coerceIn(0f, 0.65f)
        GL11.glColor4f(0.22f, 0.72f, 1.0f, alpha)
        GL11.glVertex3f(wx, wy, wz)
    }
}
