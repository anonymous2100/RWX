package io.github.rwx.rw3d

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Pure-math 3D perspective camera built specifically for Rusted Warfare's
 * world coordinate system (`+X = East/Right`, `+Y = South/Down`, `-Y = North/Up`, `+Z = Sky/Up`).
 *
 * Usage with RW3D's `scene.vert` (which expects `world` in `GL_MODELVIEW`):
 * - Load [viewProjectionBuffer] into `GL_PROJECTION`.
 * - Keep `GL_MODELVIEW` strictly for Model transforms (`Identity` for terrain/overlays).
 */
class Rw3dCamera {
    var yawDegrees: Float = DEFAULT_YAW
    var pitchDegrees: Float = DEFAULT_PITCH
    var fovDegrees: Float = DEFAULT_FOV
    var distanceScale: Float = 1.0f
    var nearPlane: Float = 10.0f
    var farPlane: Float = 20000.0f

    var targetX: Float = 0f
    var targetY: Float = 0f
    var targetZ: Float = 0f
    var distance: Float = 900f

    var eyeX: Float = 0f
        private set
    var eyeY: Float = 0f
        private set
    var eyeZ: Float = 900f
        private set

    var rightX: Float = 1f
        private set
    var rightY: Float = 0f
        private set
    var rightZ: Float = 0f
        private set

    var upX: Float = 0f
        private set
    var upY: Float = -0.788f
        private set
    var upZ: Float = 0.616f
        private set

    var backX: Float = 0f
        private set
    var backY: Float = 0.616f
        private set
    var backZ: Float = 0.788f
        private set

    private val matrixBuf: FloatBuffer =
        ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val visBoundsOut = FloatArray(4)

    fun reset() {
        yawDegrees = DEFAULT_YAW
        pitchDegrees = DEFAULT_PITCH
        fovDegrees = DEFAULT_FOV
        distanceScale = 1.0f
    }

    fun orbit(deltaX: Float, deltaY: Float) {
        yawDegrees = (yawDegrees - deltaX * 0.35f) % 360f
        pitchDegrees = (pitchDegrees + deltaY * 0.3f).coerceIn(18f, 88f)
    }

    fun zoomWheel(change: Int) {
        val factor = if (change > 0) 0.9f else 1.1f
        distanceScale = (distanceScale * factor).coerceIn(0.35f, 3.5f)
    }

    fun syncFromViewport(
        centerWorldX: Float,
        centerWorldY: Float,
        zoom2d: Float,
        viewportHeight: Float,
    ) {
        targetX = centerWorldX
        targetY = centerWorldY
        targetZ = 0f
        val safeZoom = zoom2d.coerceAtLeast(0.15f)
        val safeHeight = viewportHeight.coerceAtLeast(240f)
        val halfFovRad = Math.toRadians((fovDegrees * 0.5f).toDouble())
        val baseDist = (safeHeight * 0.5f / tan(halfFovRad).toFloat()) / safeZoom
        distance = (baseDist * distanceScale).coerceIn(80f, 12000f)
        updateEyePosition()
    }

    private fun updateEyePosition() {
        val yawRad = Math.toRadians(yawDegrees.toDouble())
        val pitchRad = Math.toRadians(pitchDegrees.toDouble())
        val sy = sin(yawRad).toFloat()
        val cy = cos(yawRad).toFloat()
        val sp = sin(pitchRad).toFloat()
        val cp = cos(pitchRad).toFloat()
        val horiz = cp * distance
        eyeX = targetX - sy * horiz
        eyeY = targetY + cy * horiz
        eyeZ = targetZ + sp * distance

        rightX = cy
        rightY = sy
        rightZ = 0f

        upX = sy * sp
        upY = -cy * sp
        upZ = cp

        backX = -sy * cp
        backY = cy * cp
        backZ = sp
    }

    fun buildPerspectiveMatrix(aspect: Float): FloatArray {
        val safeAspect = aspect.coerceAtLeast(0.1f)
        val f = 1.0f / tan(Math.toRadians((fovDegrees * 0.5f).toDouble())).toFloat()
        val nf = 1.0f / (nearPlane - farPlane)
        val m = FloatArray(16)
        m[0] = f / safeAspect
        m[5] = f
        m[10] = (farPlane + nearPlane) * nf
        m[11] = -1.0f
        m[14] = (2.0f * farPlane * nearPlane) * nf
        return m
    }

    /**
     * Exact orthonormal view basis for `(X=right, Y=south, Z=up)` world space.
     * Prevents horizontal mirroring so the 3D view matches the 2D minimap 1:1.
     */
    fun buildViewMatrix(): FloatArray {
        updateEyePosition()
        val rx = rightX; val ry = rightY; val rz = rightZ
        val ux = upX; val uy = upY; val uz = upZ
        val bx = backX; val by = backY; val bz = backZ

        val m = FloatArray(16)
        m[0] = rx; m[4] = ry; m[8] = rz;  m[12] = -(rx * eyeX + ry * eyeY + rz * eyeZ)
        m[1] = ux; m[5] = uy; m[9] = uz;  m[13] = -(ux * eyeX + uy * eyeY + uz * eyeZ)
        m[2] = bx; m[6] = by; m[10] = bz; m[14] = -(bx * eyeX + by * eyeY + bz * eyeZ)
        m[3] = 0f; m[7] = 0f; m[11] = 0f; m[15] = 1f
        return m
    }

    fun buildViewProjectionMatrix(aspect: Float): FloatArray =
        multiply(buildPerspectiveMatrix(aspect), buildViewMatrix())

    fun perspectiveBuffer(aspect: Float): FloatBuffer = fillMatrixBuffer(buildPerspectiveMatrix(aspect))

    fun viewBuffer(): FloatBuffer = fillMatrixBuffer(buildViewMatrix())

    fun viewProjectionBuffer(aspect: Float): FloatBuffer = fillMatrixBuffer(buildViewProjectionMatrix(aspect))

    /**
     * Returns `[minX, minY, maxX, maxY]` of the visible ground footprint on `Z = 0`
     * expanded by [margin], using the 4 viewport corners and center ray.
     */
    fun visibleGroundBounds(viewportW: Float, viewportH: Float, margin: Float = 160f): FloatArray {
        val w = viewportW.coerceAtLeast(1f)
        val h = viewportH.coerceAtLeast(1f)
        val mvp = buildViewProjectionMatrix(w / h)
        val inv = invert4x4(mvp)
        if (inv == null) {
            val r = (distance * 2.2f + margin).coerceAtLeast(600f)
            visBoundsOut[0] = targetX - r; visBoundsOut[1] = targetY - r
            visBoundsOut[2] = targetX + r; visBoundsOut[3] = targetY + r
            return visBoundsOut
        }
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var validCount = 0
        val cornersX = floatArrayOf(0f, w, w, 0f)
        val cornersY = floatArrayOf(0f, 0f, h, h)
        val maxSpan = distance * 3.8f + 1200f
        for (i in 0 until 4) {
            val ndcX = (2f * cornersX[i] / w) - 1f
            val ndcY = 1f - (2f * cornersY[i] / h)
            val nearP = transformPoint(inv, ndcX, ndcY, -1f)
            val farP = transformPoint(inv, ndcX, ndcY, 1f)
            val dz = farP[2] - nearP[2]
            if (abs(dz) > 1e-5f) {
                val t = -nearP[2] / dz
                val wx = (nearP[0] + (farP[0] - nearP[0]) * t).coerceIn(targetX - maxSpan, targetX + maxSpan)
                val wy = (nearP[1] + (farP[1] - nearP[1]) * t).coerceIn(targetY - maxSpan, targetY + maxSpan)
                if (wx.isFinite() && wy.isFinite()) {
                    if (wx < minX) minX = wx
                    if (wx > maxX) maxX = wx
                    if (wy < minY) minY = wy
                    if (wy > maxY) maxY = wy
                    validCount++
                }
            }
        }
        if (validCount < 4) {
            val r = (distance * 2.2f + margin).coerceAtLeast(600f)
            visBoundsOut[0] = targetX - r; visBoundsOut[1] = targetY - r
            visBoundsOut[2] = targetX + r; visBoundsOut[3] = targetY + r
        } else {
            visBoundsOut[0] = minX - margin
            visBoundsOut[1] = minY - margin
            visBoundsOut[2] = maxX + margin
            visBoundsOut[3] = maxY + margin
        }
        return visBoundsOut
    }

    /**
     * Writes the 4 clockwise ground-projected viewport corners `[x0,y0, x1,y1, x2,y2, x3,y3]`
     * on `Z = 0` into [outWorldXY8] for minimap 3D frustum rendering.
     */
    fun viewportGroundQuad(viewportW: Float, viewportH: Float, outWorldXY8: FloatArray): Boolean {
        if (outWorldXY8.size < 8) return false
        val w = viewportW.coerceAtLeast(1f)
        val h = viewportH.coerceAtLeast(1f)
        val mvp = buildViewProjectionMatrix(w / h)
        val inv = invert4x4(mvp) ?: return false
        val cornersX = floatArrayOf(0f, w, w, 0f)
        val cornersY = floatArrayOf(0f, 0f, h, h)
        val maxSpan = distance * 3.8f + 1200f
        for (i in 0 until 4) {
            val ndcX = (2f * cornersX[i] / w) - 1f
            val ndcY = 1f - (2f * cornersY[i] / h)
            val nearP = transformPoint(inv, ndcX, ndcY, -1f)
            val farP = transformPoint(inv, ndcX, ndcY, 1f)
            val dz = farP[2] - nearP[2]
            if (abs(dz) < 1e-5f) return false
            val t = -nearP[2] / dz
            val wx = (nearP[0] + (farP[0] - nearP[0]) * t).coerceIn(targetX - maxSpan, targetX + maxSpan)
            val wy = (nearP[1] + (farP[1] - nearP[1]) * t).coerceIn(targetY - maxSpan, targetY + maxSpan)
            if (!wx.isFinite() || !wy.isFinite()) return false
            outWorldXY8[i * 2] = wx
            outWorldXY8[i * 2 + 1] = wy
        }
        return true
    }

    /** Projects world point `(wx, wy, wz)` to NDC `(-1..1, -1..1, -1..1)`. */
    fun projectToNdc(wx: Float, wy: Float, wz: Float, aspect: Float): FloatArray {
        val mvp = buildViewProjectionMatrix(aspect)
        return transformPoint(mvp, wx, wy, wz)
    }

    /**
     * Unprojects screen pixel `(screenX, screenY)` (top-left origin) onto the horizontal
     * plane `Z = planeZ` using the inverse View-Projection matrix.
     */
    fun screenToWorldOnGround(
        screenX: Float,
        screenY: Float,
        viewportW: Float,
        viewportH: Float,
        planeZ: Float = 0f,
    ): Pair<Float, Float>? {
        val w = viewportW.coerceAtLeast(1f)
        val h = viewportH.coerceAtLeast(1f)
        val ndcX = (2f * screenX / w) - 1f
        val ndcY = 1f - (2f * screenY / h)

        val mvp = buildViewProjectionMatrix(w / h)
        val inv = invert4x4(mvp) ?: return null

        val nearP = transformPoint(inv, ndcX, ndcY, -1f)
        val farP = transformPoint(inv, ndcX, ndcY, 1f)
        val dz = farP[2] - nearP[2]
        if (abs(dz) < 1e-6f) return null
        val t = (planeZ - nearP[2]) / dz
        return Pair(nearP[0] + (farP[0] - nearP[0]) * t, nearP[1] + (farP[1] - nearP[1]) * t)
    }

    private fun transformPoint(m: FloatArray, x: Float, y: Float, z: Float): FloatArray {
        val rx = m[0] * x + m[4] * y + m[8] * z + m[12]
        val ry = m[1] * x + m[5] * y + m[9] * z + m[13]
        val rz = m[2] * x + m[6] * y + m[10] * z + m[14]
        val rw = m[3] * x + m[7] * y + m[11] * z + m[15]
        val invW = if (abs(rw) > 1e-8f) 1f / rw else 1f
        return floatArrayOf(rx * invW, ry * invW, rz * invW)
    }

    private fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (col in 0 until 4) {
            for (row in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) {
                    sum += a[k * 4 + row] * b[col * 4 + k]
                }
                out[col * 4 + row] = sum
            }
        }
        return out
    }

    private fun invert4x4(m: FloatArray): FloatArray? {
        val inv = FloatArray(16)
        inv[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] + m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10]
        inv[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] - m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10]
        inv[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] + m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9]
        inv[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] - m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9]
        inv[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] - m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10]
        inv[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] + m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10]
        inv[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] - m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9]
        inv[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] + m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9]
        inv[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] + m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6]
        inv[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] - m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6]
        inv[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] + m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5]
        inv[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] - m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5]
        inv[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] - m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6]
        inv[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] + m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6]
        inv[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] - m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5]
        inv[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] + m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5]

        var det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12]
        if (abs(det) < 1e-12f) return null
        det = 1f / det
        for (i in 0 until 16) inv[i] *= det
        return inv
    }

    private fun fillMatrixBuffer(values: FloatArray): FloatBuffer {
        matrixBuf.clear()
        matrixBuf.put(values)
        matrixBuf.flip()
        return matrixBuf
    }

    companion object {
        const val DEFAULT_YAW = 0f
        const val DEFAULT_PITCH = 52f
        const val DEFAULT_FOV = 42f
    }
}
