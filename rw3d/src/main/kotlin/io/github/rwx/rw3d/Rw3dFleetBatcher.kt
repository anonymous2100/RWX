package io.github.rwx.rw3d

import org.lwjgl.opengl.GL11
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.cos
import kotlin.math.sin

data class FleetBatchKey(
    val meshId: Int,
    val partIndex: Int,
    val teamRgb: Int,
    val finishRgb: Int,
    val motorKindBits: Int,
    val motorFinishYBits: Int,
    val wrecked: Boolean,
    val shieldBucket: Int,
)

private class FleetBatchGroup(
    val key: FleetBatchKey,
    val gpu: Rw3dGpuMesh,
    val motorKind: Float,
    val motorFinishY: Float,
    val shieldAmt: Float,
) {
    val transforms = ArrayList<FleetInstance>(8)
}

class FleetInstance(
    val tx: Float,
    val ty: Float,
    val tz: Float,
    val yawDeg: Float,
)

/**
 * Collects identical static `RWM3` hull instances and emits them in batches of up to 48
 * via `fleet.vert` (`uniform mat4 pose[48]`) and `GL_ARB_draw_instanced`.
 * Singletons (`count == 1`) draw cleanly via `hullProgram` to avoid extra shader switches.
 */
class Rw3dFleetBatcher {
    private val groups = LinkedHashMap<FleetBatchKey, FleetBatchGroup>()
    private val matrixScratch = FloatArray(MAX_INSTANCES * 16)
    private val matrixBuf: FloatBuffer =
        ByteBuffer.allocateDirect(MAX_INSTANCES * 16 * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()

    val groupCount: Int get() = groups.size

    fun clear() {
        groups.clear()
    }

    fun enqueue(
        key: FleetBatchKey,
        gpu: Rw3dGpuMesh,
        motorKind: Float,
        motorFinishY: Float,
        shieldAmt: Float,
        tx: Float,
        ty: Float,
        tz: Float,
        yawDeg: Float,
    ) {
        val group = groups.getOrPut(key) {
            FleetBatchGroup(key, gpu, motorKind, motorFinishY, shieldAmt)
        }
        group.transforms.add(FleetInstance(tx, ty, tz, yawDeg))
    }

    /**
     * Emits all queued groups inside an active `Rw3dGpuMesh.beginCompactBatch()` block.
     * Uses `fleetProgram` for groups with >= 2 instances when supported and enabled,
     * falling back to `hullProgram` for singletons or when instancing is unavailable/disabled.
     */
    fun flush(
        lighting: Rw3dLighting,
        lightBank: DynamicLightBank,
        eyeX: Float,
        eyeY: Float,
        eyeZ: Float,
        seconds: Float,
    ) {
        if (groups.isEmpty()) return
        val allowInstancing = lighting.supportsInstancedFleet && !Rw3dConfig.unbatched && !Rw3dConfig.wireframe

        var instancedBound = false
        var hullBound = false

        // Pass 1: instanced groups (>= 2 instances)
        if (allowInstancing) {
            for (group in groups.values) {
                val list = group.transforms
                if (list.size < 2) continue
                if (!instancedBound) {
                    if (!lighting.beginFleet(eyeX, eyeY, eyeZ, seconds)) break
                    lighting.setDynamicLights(lightBank)
                    instancedBound = true
                    hullBound = false
                }
                lighting.setTeamColor(group.key.teamRgb)
                lighting.setSourcePaint(group.key.finishRgb)
                lighting.setMotorFinish(group.motorKind, group.motorFinishY, 0.25f)
                lighting.setWrecked(group.key.wrecked)
                lighting.setShieldCoat(group.shieldAmt, 0f)

                var start = 0
                while (start < list.size) {
                    val count = (list.size - start).coerceAtMost(MAX_INSTANCES)
                    for (i in 0 until count) {
                        val inst = list[start + i]
                        writeModelMatrix(matrixScratch, i * 16, inst.tx, inst.ty, inst.tz, inst.yawDeg)
                    }
                    matrixBuf.clear()
                    matrixBuf.put(matrixScratch, 0, count * 16)
                    matrixBuf.flip()
                    lighting.setFleetPoses(matrixBuf, count)
                    group.gpu.drawInstancedInCompactBatch(count)
                    start += count
                }
            }
        }

        // Pass 2: singletons (or all groups if instancing is disabled/unsupported)
        for (group in groups.values) {
            val list = group.transforms
            if (allowInstancing && list.size >= 2) continue
            if (!hullBound) {
                lighting.beginHull(eyeX, eyeY, eyeZ, seconds, unitAtlasTexId = 0)
                lighting.setDynamicLights(lightBank)
                hullBound = true
                instancedBound = false
            }
            lighting.setTeamColor(group.key.teamRgb)
            lighting.setSourcePaint(group.key.finishRgb)
            lighting.setMotorFinish(group.motorKind, group.motorFinishY, 0.25f)
            lighting.setWrecked(group.key.wrecked)
            lighting.setShieldCoat(group.shieldAmt, 0f)
            for (i in 0 until list.size) {
                val inst = list[i]
                GL11.glPushMatrix()
                GL11.glTranslatef(inst.tx, inst.ty, inst.tz)
                GL11.glRotatef(inst.yawDeg, 0f, 0f, 1f)
                group.gpu.drawInCompactBatch()
                GL11.glPopMatrix()
            }
        }

        groups.clear()
    }

    companion object {
        const val MAX_INSTANCES = 48

        /** Writes a column-major 4x4 translation + Z-rotation matrix at [offset]. */
        fun writeModelMatrix(
            out: FloatArray,
            offset: Int,
            tx: Float,
            ty: Float,
            tz: Float,
            yawDeg: Float,
        ) {
            val rad = Math.toRadians(yawDeg.toDouble())
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            out[offset + 0] = c;  out[offset + 1] = s;  out[offset + 2] = 0f; out[offset + 3] = 0f
            out[offset + 4] = -s; out[offset + 5] = c;  out[offset + 6] = 0f; out[offset + 7] = 0f
            out[offset + 8] = 0f; out[offset + 9] = 0f; out[offset + 10] = 1f; out[offset + 11] = 0f
            out[offset + 12] = tx; out[offset + 13] = ty; out[offset + 14] = tz; out[offset + 15] = 1f
        }
    }
}
