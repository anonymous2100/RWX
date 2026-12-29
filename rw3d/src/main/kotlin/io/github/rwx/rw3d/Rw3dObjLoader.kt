package io.github.rwx.rw3d

import java.io.InputStream
import java.nio.charset.StandardCharsets
import kotlin.math.sqrt

/**
 * Pure-JVM Wavefront `.obj` loader producing full [MeshData] compatible with `Rw3dGpuMesh`
 * and `hull.frag` materials (supports `v`, `vn`, `f` with `v`, `v/vt`, `v//vn`, `v/vt/vn`,
 * negative indices, and fan-triangulated quads/n-gons).
 */
object Rw3dObjLoader {
    fun load(
        stream: InputStream,
        scale: Float = 1f,
        yUpToZUp: Boolean = true,
        teamWeight: Float = 0.65f,
        roughness: Float = 0.55f,
    ): MeshData = parse(
        source = stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() },
        scale = scale,
        yUpToZUp = yUpToZUp,
        teamWeight = teamWeight,
        roughness = roughness,
    )

    fun parse(
        source: String,
        scale: Float = 1f,
        yUpToZUp: Boolean = true,
        teamWeight: Float = 0.65f,
        roughness: Float = 0.55f,
    ): MeshData {
        val rawVerts = ArrayList<FloatArray>()
        val rawNorms = ArrayList<FloatArray>()

        val posList = ArrayList<Float>()
        val nrmList = ArrayList<Float>()
        val colList = ArrayList<Float>()
        val propList = ArrayList<Float>()
        val plateList = ArrayList<Float>()
        val localList = ArrayList<Float>()

        fun convertVec(x: Float, y: Float, z: Float, isPos: Boolean): FloatArray {
            val s = if (isPos) scale else 1f
            return if (yUpToZUp) {
                floatArrayOf(x * s, -z * s, y * s)
            } else {
                floatArrayOf(x * s, y * s, z * s)
            }
        }

        fun resolveIndex(rawIdx: Int, size: Int): Int {
            val idx = if (rawIdx < 0) size + rawIdx else rawIdx - 1
            require(idx in 0 until size) { "OBJ index $rawIdx out of bounds for size $size" }
            return idx
        }

        for (rawLine in source.lineSequence()) {
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val parts = line.split(WHITESPACE)
            when (parts[0]) {
                "v" -> if (parts.size >= 4) {
                    rawVerts.add(convertVec(parts[1].toFloat(), parts[2].toFloat(), parts[3].toFloat(), isPos = true))
                }
                "vn" -> if (parts.size >= 4) {
                    val v = convertVec(parts[1].toFloat(), parts[2].toFloat(), parts[3].toFloat(), isPos = false)
                    val len = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).coerceAtLeast(1e-6f)
                    rawNorms.add(floatArrayOf(v[0] / len, v[1] / len, v[2] / len))
                }
                "f" -> if (parts.size >= 4) {
                    val faceVerts = ArrayList<Int>(parts.size - 1)
                    val faceNorms = ArrayList<Int>(parts.size - 1)
                    for (i in 1 until parts.size) {
                        val tokens = parts[i].split('/')
                        faceVerts.add(resolveIndex(tokens[0].toInt(), rawVerts.size))
                        val nIdx = if (tokens.size >= 3 && tokens[2].isNotEmpty()) {
                            resolveIndex(tokens[2].toInt(), rawNorms.size)
                        } else {
                            -1
                        }
                        faceNorms.add(nIdx)
                    }
                    // Fan triangulate polygon (0, i, i+1)
                    for (i in 1 until faceVerts.size - 1) {
                        val a = rawVerts[faceVerts[0]]
                        val b = rawVerts[faceVerts[i]]
                        val c = rawVerts[faceVerts[i + 1]]

                        val abx = b[0] - a[0]; val aby = b[1] - a[1]; val abz = b[2] - a[2]
                        val acx = c[0] - a[0]; val acy = c[1] - a[1]; val acz = c[2] - a[2]
                        var fnx = aby * acz - abz * acy
                        var fny = abz * acx - abx * acz
                        var fnz = abx * acy - aby * acx
                        val flen = sqrt(fnx * fnx + fny * fny + fnz * fnz).coerceAtLeast(1e-6f)
                        fnx /= flen; fny /= flen; fnz /= flen

                        val triV = arrayOf(a, b, c)
                        val triN = intArrayOf(faceNorms[0], faceNorms[i], faceNorms[i + 1])
                        for (k in 0..2) {
                            val p = triV[k]
                            val ni = triN[k]
                            val n = if (ni >= 0) rawNorms[ni] else floatArrayOf(fnx, fny, fnz)
                            posList.add(p[0]); posList.add(p[1]); posList.add(p[2])
                            localList.add(p[0]); localList.add(p[1]); localList.add(p[2])
                            nrmList.add(n[0]); nrmList.add(n[1]); nrmList.add(n[2])
                            colList.add(0.76f); colList.add(0.78f); colList.add(0.79f)
                            propList.add(teamWeight); propList.add(roughness); propList.add(0f)
                            plateList.add(0f); plateList.add(0f); plateList.add(0f); plateList.add(0f)
                        }
                    }
                }
            }
        }

        return MeshData(
            positions = posList.toFloatArray(),
            normals = nrmList.toFloatArray(),
            colors = colList.toFloatArray(),
            props = propList.toFloatArray(),
            plateUv = plateList.toFloatArray(),
            localPos = localList.toFloatArray(),
        )
    }

    private val WHITESPACE = Regex("\\s+")
}
