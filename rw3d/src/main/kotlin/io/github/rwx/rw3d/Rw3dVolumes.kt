package io.github.rwx.rw3d

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class SolidPart(
    val id: Int,
    val px: Float,
    val py: Float,
    val joint: Int,
    val jy: Float,
    val jz: Float,
    val scale: Float,
    val idle: Float,
    val triangleCoords: ShortArray,
) {
    val triangleCount: Int get() = triangleCoords.size / 9

    /** Backward-compatible uniform-material conversion. */
    fun toMeshData(teamWeight: Float = 0.5f, roughness: Float = 0.55f): MeshData =
        toMaterialMeshData(kind = "", bodyMinZ = 0f, bodyMaxZ = 10f, bodyHalfW = 10f, fallbackTeam = teamWeight, fallbackRough = roughness)

    /**
     * Converts quantized `short / 128.0f` SOL3 triangles into a material-shaded [MeshData]
     * with outward-oriented normals ready for `hull.frag`.
     */
    fun toMaterialMeshData(
        kind: String,
        bodyMinZ: Float,
        bodyMaxZ: Float,
        bodyHalfW: Float,
        fallbackTeam: Float = 0.72f,
        fallbackRough: Float = 0.55f,
    ): MeshData {
        val verts = triangleCount * 3
        val positions = FloatArray(verts * 3)
        val normals = FloatArray(verts * 3)
        val colors = FloatArray(verts * 3)
        val props = FloatArray(verts * 3)
        val plateUv = FloatArray(verts * 4)
        val localPos = FloatArray(verts * 3)

        if (triangleCount == 0) {
            return MeshData(positions, normals, colors, props, plateUv, localPos)
        }

        // Compute part bounding-box center so inward-wound mirrored faces can be flipped outward
        var mnx = Float.POSITIVE_INFINITY; var mxx = Float.NEGATIVE_INFINITY
        var mny = Float.POSITIVE_INFINITY; var mxy = Float.NEGATIVE_INFINITY
        var mnz = Float.POSITIVE_INFINITY; var mxz = Float.NEGATIVE_INFINITY
        for (i in 0 until verts) {
            val b = i * 3
            val x = triangleCoords[b] / 128f
            val y = triangleCoords[b + 1] / 128f
            val z = triangleCoords[b + 2] / 128f
            if (x < mnx) mnx = x; if (x > mxx) mxx = x
            if (y < mny) mny = y; if (y > mxy) mxy = y
            if (z < mnz) mnz = z; if (z > mxz) mxz = z
        }
        val partCx = (mnx + mxx) * 0.5f
        val partCy = (mny + mxy) * 0.5f
        val partCz = (mnz + mxz) * 0.5f

        val isStructure = kind in STRUCTURE_KINDS
        val isTank = kind == "tank"
        val isShip = kind == "ship" || kind == "sub"
        val isPlane = kind == "plane"
        val h = (bodyMaxZ - bodyMinZ).coerceAtLeast(1f)

        var v = 0
        for (t in 0 until triangleCount) {
            val base = t * 9
            val ax = triangleCoords[base] / 128f
            val ay = triangleCoords[base + 1] / 128f
            val az = triangleCoords[base + 2] / 128f
            val bx = triangleCoords[base + 3] / 128f
            val by = triangleCoords[base + 4] / 128f
            val bz = triangleCoords[base + 5] / 128f
            val cx = triangleCoords[base + 6] / 128f
            val cy = triangleCoords[base + 7] / 128f
            val cz = triangleCoords[base + 8] / 128f

            val abx = bx - ax; val aby = by - ay; val abz = bz - az
            val acx = cx - ax; val acy = cy - ay; val acz = cz - az
            var nx = aby * acz - abz * acy
            var ny = abz * acx - abx * acz
            var nz = abx * acy - aby * acx
            val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
            nx /= len; ny /= len; nz /= len

            val mx = (ax + bx + cx) / 3f
            val my = (ay + by + cy) / 3f
            val mz = (az + bz + cz) / 3f
            // Orient winding outward away from the part centroid
            val outDot = nx * (mx - partCx) + ny * (my - partCy) + nz * (mz - partCz)
            if (outDot < 0f) {
                nx = -nx; ny = -ny; nz = -nz
            }

            // Assign realistic hull.frag material channels per part zone
            val r: Float; val g: Float; val b: Float
            val team: Float; val rough: Float
            when {
                isStructure -> {
                    val zFrac = (mz - bodyMinZ) / h
                    if (zFrac < 0.25f) {
                        r = 0.50f; g = 0.48f; b = 0.44f
                        team = 0f; rough = 0.111f // concrete pad
                    } else if (zFrac > 0.62f || (abs(nx) < 0.5f && abs(ny) < 0.5f && nz > 0.5f)) {
                        r = 0.78f; g = 0.80f; b = 0.82f
                        team = 0.72f; rough = 0.52f // team-painted roof/armor
                    } else {
                        r = 0.42f; g = 0.45f; b = 0.48f
                        team = 0.20f; rough = 0.58f // industrial steel
                    }
                }
                id >= 0 -> {
                    // Turret / barrel parts (RW3D forward axis is -Y)
                    if (my < py - 3.8f) {
                        r = 0.34f; g = 0.36f; b = 0.39f
                        team = 0.16f; rough = 0.70f // dark gunmetal barrel
                    } else {
                        r = 0.78f; g = 0.80f; b = 0.82f
                        team = 0.82f; rough = 0.58f // team-painted turret
                    }
                }
                isTank -> {
                    val zFrac = (mz - bodyMinZ) / h
                    if (zFrac < 0.42f && abs(mx) > bodyHalfW * 0.42f) {
                        r = 0.17f; g = 0.18f; b = 0.19f
                        team = 0f; rough = 0.18f // rubber/dark track pods
                    } else {
                        r = 0.78f; g = 0.80f; b = 0.81f
                        team = 0.82f; rough = 0.56f // armored hull
                    }
                }
                isShip -> {
                    val zFrac = (mz - bodyMinZ) / h
                    if (zFrac < 0.35f) {
                        r = 0.28f; g = 0.31f; b = 0.35f
                        team = 0.12f; rough = 0.55f // lower steel hull
                    } else {
                        r = 0.76f; g = 0.78f; b = 0.80f
                        team = 0.76f; rough = 0.58f // deck & bridge
                    }
                }
                isPlane -> {
                    r = 0.78f; g = 0.80f; b = 0.82f
                    team = 0.80f; rough = 0.66f
                }
                else -> {
                    r = 0.76f; g = 0.78f; b = 0.80f
                    team = fallbackTeam; rough = fallbackRough
                }
            }

            fun emit(x: Float, y: Float, z: Float) {
                val i3 = v * 3
                positions[i3] = x; positions[i3 + 1] = y; positions[i3 + 2] = z
                localPos[i3] = x; localPos[i3 + 1] = y; localPos[i3 + 2] = z
                normals[i3] = nx; normals[i3 + 1] = ny; normals[i3 + 2] = nz
                colors[i3] = r; colors[i3 + 1] = g; colors[i3 + 2] = b
                props[i3] = team; props[i3 + 1] = rough; props[i3 + 2] = 0f
                v++
            }
            emit(ax, ay, az)
            emit(bx, by, bz)
            emit(cx, cy, cz)
        }
        return MeshData(positions, normals, colors, props, plateUv, localPos)
    }

    companion object {
        val STRUCTURE_KINDS = setOf("hq", "factory", "mine", "tower")
    }
}

data class SolidBody(
    val name: String,
    val kind: String,
    val turns: Boolean,
    val polyX: FloatArray,
    val polyY: FloatArray,
    val reach: Float,
    val roofHeight: Float,
    val parts: List<SolidPart>,
) {
    val isStructure: Boolean get() = kind in SolidPart.STRUCTURE_KINDS

    /** Builds material-shaded [MeshData] for every part in this unit body. */
    fun buildPartMeshes(): List<Pair<SolidPart, MeshData>> {
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        var halfW = 0f
        for (p in parts) {
            val c = p.triangleCoords
            var i = 0
            while (i < c.size) {
                val x = abs(c[i] / 128f)
                val z = c[i + 2] / 128f
                if (x > halfW) halfW = x
                if (z < minZ) minZ = z
                if (z > maxZ) maxZ = z
                i += 3
            }
        }
        if (!minZ.isFinite()) {
            minZ = 0f; maxZ = 10f
        }
        return parts.filter { it.triangleCount > 0 }.map { part ->
            part to part.toMaterialMeshData(kind, minZ, maxZ, halfW.coerceAtLeast(1f))
        }
    }
}

class GpuSolidPart(val part: SolidPart, val gpu: Rw3dGpuMesh)

class GpuSolidUnit(val body: SolidBody) {
    val motorKind: Float = if (body.isStructure) 2.0f else 0.85f
    val parts: List<GpuSolidPart> = body.buildPartMeshes().map { (part, mesh) ->
        GpuSolidPart(part, Rw3dGpuMesh(mesh))
    }

    fun dispose() {
        parts.forEach { it.gpu.dispose() }
    }
}

/**
 * Full pure-JVM parser for RW3D-1.4.7's GZIP-compressed `SOL3` `volumes.dat`.
 * Mirrors `Solid$Store`, `Solid$Body`, and `Solid$Part` binary formats exactly.
 */
object Rw3dVolumes {
    fun loadAll(): Map<String, SolidBody> {
        val bodies = LinkedHashMap<String, SolidBody>()
        Rw3dAssetLoader.openResource("volumes.dat").use { raw ->
            GZIPInputStream(raw, 65536).use { gz ->
                DataInputStream(BufferedInputStream(gz)).use { input ->
                    val magic = input.readInt()
                    check(magic == Rw3dAssetLoader.SOL3_MAGIC) {
                        "Invalid volumes.dat magic: 0x${magic.toString(16)}"
                    }
                    while (true) {
                        val name = input.readUTF()
                        if (name.isEmpty()) break
                        val body = readBody(name, input)
                        bodies[name] = body
                    }
                }
            }
        }
        return bodies
    }

    private fun readBody(name: String, input: DataInputStream): SolidBody {
        val kind = input.readUTF()
        val turns = input.readBoolean()
        val polyCount = input.readUnsignedByte()
        val polyX = FloatArray(polyCount)
        val polyY = FloatArray(polyCount)
        var reach = 0f
        for (i in 0 until polyCount) {
            val x = input.readShort() / 128f
            val y = input.readShort() / 128f
            polyX[i] = x
            polyY[i] = y
            reach = max(reach, hypot(x.toDouble(), y.toDouble()).toFloat())
        }
        val partCount = input.readInt()
        require(partCount in 0..1024) { "Invalid partCount $partCount in $name" }
        val parts = ArrayList<SolidPart>(partCount)
        var roof = 0f
        for (i in 0 until partCount) {
            val id = input.readInt()
            val px = input.readFloat()
            val py = input.readFloat()
            val joint = input.readInt()
            val jy = input.readFloat()
            val jz = input.readFloat()
            val scale = input.readFloat()
            val idle = input.readFloat()
            val triCount = input.readInt()
            require(triCount in 0..1_000_000) { "Bad triangle count $triCount in $name" }
            val coords = ShortArray(triCount * 9)
            for (k in coords.indices) {
                val c = input.readShort()
                coords[k] = c
                if (k % 3 == 2) {
                    roof = max(roof, c / 128f)
                }
            }
            parts.add(SolidPart(id, px, py, joint, jy, jz, scale, idle, coords))
        }
        return SolidBody(name, kind, turns, polyX, polyY, reach, roof, parts)
    }
}
