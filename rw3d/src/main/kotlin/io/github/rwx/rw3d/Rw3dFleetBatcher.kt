package io.github.rwx.rw3d

import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL20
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

private class TransformBuffer(initialCapacity: Int = 8) {
    var data = FloatArray(initialCapacity * 4)
    var count = 0

    fun clear() {
        count = 0
    }

    fun add(tx: Float, ty: Float, tz: Float, yawDeg: Float) {
        val needed = (count + 1) * 4
        if (needed > data.size) {
            data = data.copyOf(maxOf(needed, data.size * 2))
        }
        val o = count * 4
        data[o] = tx
        data[o + 1] = ty
        data[o + 2] = tz
        data[o + 3] = yawDeg
        count++
    }
}

private class FleetBatchGroup {
    var key: FleetBatchKey? = null
    var gpu: Rw3dGpuMesh? = null
    var motorKind: Float = 0f
    var motorFinishY: Float = 0f
    var shieldAmt: Float = 0f
    val transforms = TransformBuffer(8)

    fun reset(
        key: FleetBatchKey,
        gpu: Rw3dGpuMesh,
        motorKind: Float,
        motorFinishY: Float,
        shieldAmt: Float,
    ) {
        this.key = key
        this.gpu = gpu
        this.motorKind = motorKind
        this.motorFinishY = motorFinishY
        this.shieldAmt = shieldAmt
        this.transforms.clear()
    }

    fun release() {
        this.key = null
        this.gpu = null
        this.transforms.clear()
    }
}

private class ShadowBatchGroup {
    var gpu: Rw3dGpuMesh? = null
    val transforms = TransformBuffer(16)

    fun reset(gpu: Rw3dGpuMesh) {
        this.gpu = gpu
        this.transforms.clear()
    }

    fun release() {
        this.gpu = null
        this.transforms.clear()
    }
}

/**
 * Zero-allocation pooled instancing batcher emitting identical static `RWM3` hull instances
 * in batches of up to 48 via `fleet.vert` (main pass) and `shadowFleet` (depth-only shadow pass).
 * Singletons (`count == 1`) draw via `solidHullProgram` / fixed-function shadow pass.
 */
class Rw3dFleetBatcher {
    private val groups = LinkedHashMap<FleetBatchKey, FleetBatchGroup>()
    private val groupPool = ArrayList<FleetBatchGroup>()

    private val shadowGroups = LinkedHashMap<Long, ShadowBatchGroup>()
    private val shadowGroupPool = ArrayList<ShadowBatchGroup>()

    private val matrixScratch = FloatArray(MAX_INSTANCES * 16)
    private val matrixBuf: FloatBuffer =
        ByteBuffer.allocateDirect(MAX_INSTANCES * 16 * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()

    val groupCount: Int get() = groups.size
    val shadowGroupCount: Int get() = shadowGroups.size

    fun clear() {
        if (groups.isNotEmpty()) {
            for (g in groups.values) {
                g.release()
                groupPool.add(g)
            }
            groups.clear()
        }
        clearShadow()
    }

    fun clearShadow() {
        if (shadowGroups.isNotEmpty()) {
            for (g in shadowGroups.values) {
                g.release()
                shadowGroupPool.add(g)
            }
            shadowGroups.clear()
        }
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
        var group = groups[key]
        if (group == null) {
            group = if (groupPool.isNotEmpty()) groupPool.removeAt(groupPool.lastIndex) else FleetBatchGroup()
            group.reset(key, gpu, motorKind, motorFinishY, shieldAmt)
            groups[key] = group
        }
        group.transforms.add(tx, ty, tz, yawDeg)
    }

    fun enqueueShadow(
        meshId: Int,
        partIndex: Int,
        gpu: Rw3dGpuMesh,
        tx: Float,
        ty: Float,
        tz: Float,
        yawDeg: Float,
    ) {
        val shadowKey = (meshId.toLong() shl 16) or (partIndex.toLong() and 0xFFFFL)
        var group = shadowGroups[shadowKey]
        if (group == null) {
            group = if (shadowGroupPool.isNotEmpty()) shadowGroupPool.removeAt(shadowGroupPool.lastIndex) else ShadowBatchGroup()
            group.reset(gpu)
            shadowGroups[shadowKey] = group
        }
        group.transforms.add(tx, ty, tz, yawDeg)
    }

    /**
     * Emits all queued main-pass groups inside an active `Rw3dGpuMesh.beginCompactBatch()` block.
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
                val tb = group.transforms
                if (tb.count < 2) continue
                val key = group.key ?: continue
                val gpu = group.gpu ?: continue
                if (!instancedBound) {
                    if (!lighting.beginFleet(eyeX, eyeY, eyeZ, seconds)) break
                    lighting.setDynamicLights(lightBank)
                    instancedBound = true
                    hullBound = false
                }
                lighting.setTeamColor(key.teamRgb)
                lighting.setSourcePaint(key.finishRgb)
                lighting.setMotorFinish(group.motorKind, group.motorFinishY, 0.25f)
                lighting.setWrecked(key.wrecked)
                lighting.setShieldCoat(group.shieldAmt, 0f)

                var start = 0
                val td = tb.data
                while (start < tb.count) {
                    val batchCount = (tb.count - start).coerceAtMost(MAX_INSTANCES)
                    for (i in 0 until batchCount) {
                        val o = (start + i) * 4
                        writeModelMatrix(matrixScratch, i * 16, td[o], td[o + 1], td[o + 2], td[o + 3])
                    }
                    matrixBuf.clear()
                    matrixBuf.put(matrixScratch, 0, batchCount * 16)
                    matrixBuf.flip()
                    lighting.setFleetPoses(matrixBuf, batchCount)
                    gpu.drawInstancedInCompactBatch(batchCount)
                    start += batchCount
                }
            }
        }

        // Pass 2: singletons (or all groups if instancing is disabled/unsupported)
        for (group in groups.values) {
            val tb = group.transforms
            if (allowInstancing && tb.count >= 2) continue
            val key = group.key ?: continue
            val gpu = group.gpu ?: continue
            if (!hullBound) {
                lighting.beginHull(eyeX, eyeY, eyeZ, seconds, unitAtlasTexId = 0)
                lighting.setDynamicLights(lightBank)
                hullBound = true
                instancedBound = false
            }
            lighting.setTeamColor(key.teamRgb)
            lighting.setSourcePaint(key.finishRgb)
            lighting.setMotorFinish(group.motorKind, group.motorFinishY, 0.25f)
            lighting.setWrecked(key.wrecked)
            lighting.setShieldCoat(group.shieldAmt, 0f)
            val td = tb.data
            for (i in 0 until tb.count) {
                val o = i * 4
                GL11.glPushMatrix()
                GL11.glTranslatef(td[o], td[o + 1], td[o + 2])
                GL11.glRotatef(td[o + 3], 0f, 0f, 1f)
                gpu.drawInCompactBatch()
                GL11.glPopMatrix()
            }
        }

        for (g in groups.values) {
            g.release()
            groupPool.add(g)
        }
        groups.clear()
    }

    /**
     * Emits all queued shadow-pass hull groups inside an active `Rw3dGpuMesh.beginShadowBatch()` block.
     * Always leaves `GL20.glUseProgram(0)` bound before returning.
     */
    fun flushShadow(lighting: Rw3dLighting) {
        if (shadowGroups.isEmpty()) return
        val allowInstancing = lighting.supportsShadowInstancing && !Rw3dConfig.unbatched
        var instancedBound = false

        if (allowInstancing) {
            for (group in shadowGroups.values) {
                val tb = group.transforms
                if (tb.count < 2) continue
                val gpu = group.gpu ?: continue
                if (!instancedBound) {
                    if (!lighting.beginShadowFleet()) break
                    instancedBound = true
                }
                var start = 0
                val td = tb.data
                while (start < tb.count) {
                    val batchCount = (tb.count - start).coerceAtMost(MAX_INSTANCES)
                    for (i in 0 until batchCount) {
                        val o = (start + i) * 4
                        writeModelMatrix(matrixScratch, i * 16, td[o], td[o + 1], td[o + 2], td[o + 3])
                    }
                    matrixBuf.clear()
                    matrixBuf.put(matrixScratch, 0, batchCount * 16)
                    matrixBuf.flip()
                    lighting.setShadowFleetPoses(matrixBuf, batchCount)
                    gpu.drawInstancedPositionOnlyInBatch(batchCount)
                    start += batchCount
                }
            }
        }

        if (instancedBound) {
            GL20.glUseProgram(0)
        }

        for (group in shadowGroups.values) {
            val tb = group.transforms
            if (allowInstancing && tb.count >= 2) continue
            val gpu = group.gpu ?: continue
            val td = tb.data
            for (i in 0 until tb.count) {
                val o = i * 4
                GL11.glPushMatrix()
                GL11.glTranslatef(td[o], td[o + 1], td[o + 2])
                GL11.glRotatef(td[o + 3], 0f, 0f, 1f)
                gpu.drawPositionOnlyInBatch()
                GL11.glPopMatrix()
            }
        }

        clearShadow()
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
