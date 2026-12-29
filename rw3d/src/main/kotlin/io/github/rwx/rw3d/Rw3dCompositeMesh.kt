package io.github.rwx.rw3d

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class MeshData(
    val positions: FloatArray,
    val normals: FloatArray,
    val colors: FloatArray,
    val props: FloatArray = FloatArray(positions.size),
    val plateUv: FloatArray = FloatArray((positions.size / 3) * 4),
    val localPos: FloatArray = positions.copyOf(),
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = vertexCount / 3
}

/**
 * Pure-JVM procedural geometry builder mirroring RW3D-1.4.7's `CompositeMesh` matrix stack.
 * Emits positions, normals, colors, `props` (teamWeight, roughness, emissive), face-local
 * `plateUV` (u, v, faceW, faceH) for `hull.frag` panel seams/rivets, and `localPos` so
 * weathering stays anchored in part space.
 */
class Rw3dCompositeMesh {
    private val stack = ArrayDeque<FloatArray>()
    private var matrix = identity()
    private var cr = 0.7f
    private var cg = 0.75f
    private var cb = 0.8f
    private var pTeam = 0f
    private var pRough = 0.45f
    private var pEmit = 0f

    private val posList = ArrayList<Float>(1024)
    private val nrmList = ArrayList<Float>(1024)
    private val colList = ArrayList<Float>(1024)
    private val propList = ArrayList<Float>(1024)
    private val plateList = ArrayList<Float>(1365)
    private val localList = ArrayList<Float>(1024)

    fun reset() {
        stack.clear()
        matrix = identity()
        pTeam = 0f
        pRough = 0.45f
        pEmit = 0f
        posList.clear()
        nrmList.clear()
        colList.clear()
        propList.clear()
        plateList.clear()
        localList.clear()
    }

    fun pushMatrix() {
        stack.addLast(matrix.copyOf())
    }

    fun popMatrix() {
        matrix = if (stack.isNotEmpty()) stack.removeLast() else identity()
    }

    fun color(r: Float, g: Float, b: Float) {
        cr = r.coerceIn(0f, 1f)
        cg = g.coerceIn(0f, 1f)
        cb = b.coerceIn(0f, 1f)
    }

    fun colorArgb(argb: Int) {
        cr = ((argb ushr 16) and 0xFF) / 255f
        cg = ((argb ushr 8) and 0xFF) / 255f
        cb = (argb and 0xFF) / 255f
    }

    fun props(teamWeight: Float, roughness: Float, emissive: Float = 0f) {
        pTeam = teamWeight
        pRough = roughness
        pEmit = emissive
    }

    /** Marks subsequent geometry to pick up `uniform vec3 teamColor` in `hull.frag`. */
    fun teamPaint(roughness: Float = 0.55f) {
        color(0.76f, 0.78f, 0.79f)
        props(1.0f, roughness, 0f)
    }

    fun steel(r: Float = 0.36f, g: Float = 0.40f, b: Float = 0.43f, roughness: Float = 0.62f) {
        color(r, g, b)
        props(0f, roughness, 0f)
    }

    fun darkTrack() {
        color(0.16f, 0.17f, 0.18f)
        props(0f, 0.18f, 0f)
    }

    /** Matches `hull.frag`'s windscreen branch (`props.b > .18 && props.b < .21`). */
    fun glass() {
        color(0.16f, 0.28f, 0.36f)
        props(0f, 0.90f, 0.195f)
    }

    fun concrete() {
        color(0.50f, 0.48f, 0.43f)
        props(0f, 0.111f, 0f)
    }

    fun glow(r: Float, g: Float, b: Float, strength: Float = 0.85f) {
        color(r, g, b)
        props(0f, 0.5f, strength)
    }

    fun translate(x: Float, y: Float, z: Float) {
        val t = identity()
        t[12] = x; t[13] = y; t[14] = z
        matrix = multiply(matrix, t)
    }

    fun scale(x: Float, y: Float, z: Float) {
        val s = identity()
        s[0] = x; s[5] = y; s[10] = z
        matrix = multiply(matrix, s)
    }

    fun rotateX(degrees: Float) {
        val rad = Math.toRadians(degrees.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val r = identity()
        r[5] = c;  r[9] = -s
        r[6] = s;  r[10] = c
        matrix = multiply(matrix, r)
    }

    fun rotateY(degrees: Float) {
        val rad = Math.toRadians(degrees.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val r = identity()
        r[0] = c;  r[8] = s
        r[2] = -s; r[10] = c
        matrix = multiply(matrix, r)
    }

    fun rotateZ(degrees: Float) {
        val rad = Math.toRadians(degrees.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val r = identity()
        r[0] = c;  r[4] = -s
        r[1] = s;  r[5] = c
        matrix = multiply(matrix, r)
    }

    fun box(cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float) {
        val hx = sx * 0.5f
        val hy = sy * 0.5f
        val hz = sz * 0.5f
        val x0 = cx - hx; val x1 = cx + hx
        val y0 = cy - hy; val y1 = cy + hy
        val z0 = cz - hz; val z1 = cz + hz

        quadPlate(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0f, 0f, 1f, sx, sy)
        quadPlate(x0, y1, z0, x1, y1, z0, x1, y0, z0, x0, y0, z0, 0f, 0f, -1f, sx, sy)
        quadPlate(x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0f, 1f, 0f, sx, sz)
        quadPlate(x1, y0, z1, x0, y0, z1, x0, y0, z0, x1, y0, z0, 0f, -1f, 0f, sx, sz)
        quadPlate(x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1f, 0f, 0f, sy, sz)
        quadPlate(x0, y1, z1, x0, y1, z0, x0, y0, z0, x0, y0, z1, -1f, 0f, 0f, sy, sz)
    }

    fun slab(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float) {
        box((x0 + x1) * 0.5f, (y0 + y1) * 0.5f, (z0 + z1) * 0.5f, x1 - x0, y1 - y0, z1 - z0)
    }

    /** Trapezoidal armored hull prism centered in XY, resting on `zBase`. */
    fun slopedHull(
        length: Float,
        width: Float,
        height: Float,
        frontSlope: Float = length * 0.18f,
        rearSlope: Float = length * 0.12f,
        zBase: Float = 0f,
    ) {
        val hy = width * 0.5f
        val bx0 = -length * 0.5f
        val bx1 = length * 0.5f
        val tx0 = bx0 + rearSlope.coerceIn(0f, length * 0.4f)
        val tx1 = bx1 - frontSlope.coerceIn(0f, length * 0.4f)
        val z0 = zBase
        val z1 = zBase + height

        quadPlate(tx0, -hy, z1, tx1, -hy, z1, tx1, hy, z1, tx0, hy, z1, 0f, 0f, 1f, tx1 - tx0, width)
        quadPlate(bx0, hy, z0, bx1, hy, z0, bx1, -hy, z0, bx0, -hy, z0, 0f, 0f, -1f, length, width)

        val fdx = bx1 - tx1
        val fLen = sqrt(fdx * fdx + height * height).coerceAtLeast(1e-5f)
        quadPlate(tx1, -hy, z1, bx1, -hy, z0, bx1, hy, z0, tx1, hy, z1, height / fLen, 0f, fdx / fLen, fLen, width)

        val rdx = tx0 - bx0
        val rLen = sqrt(rdx * rdx + height * height).coerceAtLeast(1e-5f)
        quadPlate(bx0, -hy, z0, tx0, -hy, z1, tx0, hy, z1, bx0, hy, z0, -height / rLen, 0f, rdx / rLen, rLen, width)

        quadPlate(tx0, hy, z1, tx1, hy, z1, bx1, hy, z0, bx0, hy, z0, 0f, 1f, 0f, length, height)
        quadPlate(tx1, -hy, z1, tx0, -hy, z1, bx0, -hy, z0, bx1, -hy, z0, 0f, -1f, 0f, length, height)
    }

    /** Armored track casing with rubber tread band and road-wheel ribs. */
    fun trackPod(xCenter: Float, yOffset: Float, length: Float, width: Float, height: Float) {
        pushMatrix()
        translate(xCenter, yOffset, 0f)
        darkTrack()
        slopedHull(length, width, height * 0.85f, length * 0.12f, length * 0.12f, 0f)
        steel(0.28f, 0.31f, 0.33f, 0.45f)
        box(0f, 0f, height * 0.82f, length * 0.92f, width * 1.08f, height * 0.24f)
        val wheelCount = 4
        val step = (length * 0.72f) / (wheelCount - 1)
        val startX = -length * 0.36f
        darkTrack()
        for (i in 0 until wheelCount) {
            box(startX + i * step, 0f, height * 0.34f, height * 0.42f, width * 1.06f, height * 0.42f)
        }
        popMatrix()
    }

    /** Horizontal gun barrel pointing along +X with muzzle collar. */
    fun barrel(x0: Float, y0: Float, z0: Float, length: Float, radius: Float, segments: Int = 10) {
        pushMatrix()
        translate(x0, y0, z0)
        rotateY(90f)
        cylinder(0f, 0f, 0f, length, radius, segments)
        cylinder(0f, 0f, length * 0.82f, length, radius * 1.32f, segments)
        popMatrix()
    }

    /** Swept aircraft wing prism mirrored along Y by `mirrorSide` (+1 or -1). */
    fun wing(
        rootX: Float,
        rootY: Float,
        rootZ: Float,
        span: Float,
        rootChord: Float,
        tipChord: Float,
        sweepX: Float,
        thickness: Float,
        mirrorSide: Float,
    ) {
        val y0 = rootY * mirrorSide
        val y1 = (rootY + span) * mirrorSide
        val rLead = rootX + rootChord * 0.5f
        val rTrail = rootX - rootChord * 0.5f
        val tLead = rootX + sweepX + tipChord * 0.5f
        val tTrail = rootX + sweepX - tipChord * 0.5f
        val z0 = rootZ - thickness * 0.5f
        val z1 = rootZ + thickness * 0.5f
        if (mirrorSide >= 0f) {
            quadPlate(rTrail, y0, z1, rLead, y0, z1, tLead, y1, z1, tTrail, y1, z1, 0f, 0f, 1f, rootChord, span)
            quadPlate(rLead, y0, z0, rTrail, y0, z0, tTrail, y1, z0, tLead, y1, z0, 0f, 0f, -1f, rootChord, span)
            quad(rLead, y0, z1, rLead, y0, z0, tLead, y1, z0, tLead, y1, z1, 1f, 0.25f, 0f)
            quad(tTrail, y1, z1, tTrail, y1, z0, rTrail, y0, z0, rTrail, y0, z1, -1f, -0.15f, 0f)
            quad(tLead, y1, z1, tLead, y1, z0, tTrail, y1, z0, tTrail, y1, z1, 0f, 1f, 0f)
        } else {
            quadPlate(rLead, y0, z1, rTrail, y0, z1, tTrail, y1, z1, tLead, y1, z1, 0f, 0f, 1f, rootChord, span)
            quadPlate(rTrail, y0, z0, rLead, y0, z0, tLead, y1, z0, tTrail, y1, z0, 0f, 0f, -1f, rootChord, span)
            quad(tLead, y1, z1, tLead, y1, z0, rLead, y0, z0, rLead, y0, z1, 1f, -0.25f, 0f)
            quad(rTrail, y0, z1, rTrail, y0, z0, tTrail, y1, z0, tTrail, y1, z1, -1f, 0.15f, 0f)
            quad(tTrail, y1, z1, tTrail, y1, z0, tLead, y1, z0, tLead, y1, z1, 0f, -1f, 0f)
        }
    }

    /** Low-poly dome/cupola useful for turrets, radar dishes, and reactor caps. */
    fun dome(cx: Float, cy: Float, cz: Float, radius: Float, height: Float, segments: Int = 10) {
        val seg = segments.coerceAtLeast(4)
        val step = (2.0 * PI) / seg
        val rMid = radius * 0.62f
        val zMid = cz + height * 0.62f
        val zTop = cz + height
        for (i in 0 until seg) {
            val a0 = i * step
            val a1 = (i + 1) * step
            val c0 = cos(a0).toFloat(); val s0 = sin(a0).toFloat()
            val c1 = cos(a1).toFloat(); val s1 = sin(a1).toFloat()
            val mx = (c0 + c1) * 0.5f; val my = (s0 + s1) * 0.5f
            quad(
                cx + c0 * radius, cy + s0 * radius, cz,
                cx + c1 * radius, cy + s1 * radius, cz,
                cx + c1 * rMid, cy + s1 * rMid, zMid,
                cx + c0 * rMid, cy + s0 * rMid, zMid,
                mx * 0.8f, my * 0.8f, 0.6f,
            )
            tri(
                cx + c0 * rMid, cy + s0 * rMid, zMid,
                cx + c1 * rMid, cy + s1 * rMid, zMid,
                cx, cy, zTop,
                mx * 0.35f, my * 0.35f, 0.94f,
            )
        }
    }

    fun cylinder(cx: Float, cy: Float, z0: Float, z1: Float, radius: Float, segments: Int = 12) {
        val seg = segments.coerceAtLeast(3)
        val step = (2.0 * PI) / seg
        for (i in 0 until seg) {
            val a0 = i * step
            val a1 = (i + 1) * step
            val c0 = cos(a0).toFloat(); val s0 = sin(a0).toFloat()
            val c1 = cos(a1).toFloat(); val s1 = sin(a1).toFloat()
            val x0 = cx + c0 * radius; val y0 = cy + s0 * radius
            val x1 = cx + c1 * radius; val y1 = cy + s1 * radius
            val nx = (c0 + c1) * 0.5f
            val ny = (s0 + s1) * 0.5f
            quad(x0, y0, z0, x1, y1, z0, x1, y1, z1, x0, y0, z1, nx, ny, 0f)
            tri(cx, cy, z1, x0, y0, z1, x1, y1, z1, 0f, 0f, 1f)
            tri(cx, cy, z0, x1, y1, z0, x0, y0, z0, 0f, 0f, -1f)
        }
    }

    fun build(): MeshData = MeshData(
        positions = posList.toFloatArray(),
        normals = nrmList.toFloatArray(),
        colors = colList.toFloatArray(),
        props = propList.toFloatArray(),
        plateUv = plateList.toFloatArray(),
        localPos = localList.toFloatArray(),
    )

    private fun quadPlate(
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float,
        nx: Float, ny: Float, nz: Float,
        w: Float, h: Float,
    ) {
        emitVertex(x0, y0, z0, nx, ny, nz, 0f, 0f, w, h)
        emitVertex(x1, y1, z1, nx, ny, nz, w, 0f, w, h)
        emitVertex(x2, y2, z2, nx, ny, nz, w, h, w, h)
        emitVertex(x0, y0, z0, nx, ny, nz, 0f, 0f, w, h)
        emitVertex(x2, y2, z2, nx, ny, nz, w, h, w, h)
        emitVertex(x3, y3, z3, nx, ny, nz, 0f, h, w, h)
    }

    private fun quad(
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float,
        nx: Float, ny: Float, nz: Float,
    ) {
        tri(x0, y0, z0, x1, y1, z1, x2, y2, z2, nx, ny, nz)
        tri(x0, y0, z0, x2, y2, z2, x3, y3, z3, nx, ny, nz)
    }

    private fun tri(
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        nx: Float, ny: Float, nz: Float,
    ) {
        emitVertex(x0, y0, z0, nx, ny, nz, 0f, 0f, 0f, 0f)
        emitVertex(x1, y1, z1, nx, ny, nz, 0f, 0f, 0f, 0f)
        emitVertex(x2, y2, z2, nx, ny, nz, 0f, 0f, 0f, 0f)
    }

    private fun emitVertex(
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        pu: Float, pv: Float, pw: Float, ph: Float,
    ) {
        val m = matrix
        val tx = m[0] * x + m[4] * y + m[8] * z + m[12]
        val ty = m[1] * x + m[5] * y + m[9] * z + m[13]
        val tz = m[2] * x + m[6] * y + m[10] * z + m[14]
        posList.add(tx)
        posList.add(ty)
        posList.add(tz)

        localList.add(tx)
        localList.add(ty)
        localList.add(tz)

        var tnx = m[0] * nx + m[4] * ny + m[8] * nz
        var tny = m[1] * nx + m[5] * ny + m[9] * nz
        var tnz = m[2] * nx + m[6] * ny + m[10] * nz
        val len = sqrt(tnx * tnx + tny * tny + tnz * tnz).coerceAtLeast(1e-6f)
        tnx /= len; tny /= len; tnz /= len
        nrmList.add(tnx)
        nrmList.add(tny)
        nrmList.add(tnz)

        colList.add(cr)
        colList.add(cg)
        colList.add(cb)

        propList.add(pTeam)
        propList.add(pRough)
        propList.add(pEmit)

        plateList.add(pu)
        plateList.add(pv)
        plateList.add(pw)
        plateList.add(ph)
    }

    companion object {
        private fun identity(): FloatArray = FloatArray(16).apply {
            this[0] = 1f; this[5] = 1f; this[10] = 1f; this[15] = 1f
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
    }
}
