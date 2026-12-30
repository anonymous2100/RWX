package io.github.rwx.rw3d

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class Rwm3Pivot(
    val x: Float,
    val y: Float,
    val code: Int,
    val param: Float,
)

data class Rwm3Entry(
    val id: Int,
    val meshId: Int,
    val name: String,
    val flags: Int,
    val finishColorRgb: Int,
    val pivots: List<Rwm3Pivot>,
) {
    val isAir: Boolean get() = (flags and 1) != 0
    val isNaval: Boolean get() = (flags and 2) != 0
    val isHover: Boolean get() = (flags and 4) != 0
    val isStructure: Boolean get() = (flags and 8) != 0
    val isSub: Boolean get() = (flags and 256) != 0
}

enum class Rwm3PartKind {
    HULL,
    TURRET,
    BARREL,
    SPINNER_Z,
    SPINNER_YZ,
    BIPED_LEG,
    SPIDER_LEG,
}

class IndexedPartMesh(
    val positions: FloatArray,
    val normals: FloatArray,
    val colors: FloatArray,
    val props: FloatArray,
    val indices: IntArray,
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3
}

data class Rwm3PartData(
    val kind: Rwm3PartKind,
    val pivotX: Float,
    val pivotY: Float,
    val turretIndex: Int,
    val spinSpeed: Float,
    val indexed: IndexedPartMesh,
    val pivotZ: Float = 0f,
    val legIndex: Int = -1,
    val stridePhase: Float = 0f,
    val strideAmp: Float = 0f,
) {
    val vertexCount: Int get() = indexed.vertexCount
    val triangleCount: Int get() = indexed.triangleCount
}

data class Rwm3UnitData(
    val entry: Rwm3Entry,
    val parts: List<Rwm3PartData>,
    val radius: Float,
) {
    val motorKind: Float get() = if (entry.isStructure) 2.0f else 0.85f
    val motorFinishY: Float get() = if (entry.isAir) -2.0f else 0.2f
    val finishColorRgb: Int get() = entry.finishColorRgb
}

class GpuRwm3Part(val part: Rwm3PartData, val gpu: Rw3dGpuMesh)

class GpuRwm3Unit(val data: Rwm3UnitData) {
    val entry: Rwm3Entry get() = data.entry
    val radius: Float get() = data.radius
    val motorKind: Float get() = data.motorKind
    val motorFinishY: Float get() = data.motorFinishY
    val finishColorRgb: Int get() = data.finishColorRgb
    val parts: List<GpuRwm3Part> = data.parts.filter { it.triangleCount > 0 }.map { part ->
        val im = part.indexed
        GpuRwm3Part(part, Rw3dGpuMesh.fromIndexed(im.positions, im.normals, im.colors, im.props, im.indices))
    }

    fun dispose() {
        parts.forEach { it.gpu.dispose() }
    }
}

class DecodedRwm3(
    val vertexCount: Int,
    val indexCount: Int,
    val vertices: ByteArray,
    val indices: IntArray,
)

/**
 * Pure-JVM loader for RW3D-1.4.7's authentic full-color, full-material `RWM3` unit meshes
 * (`rw3d/units/<meshId>-2.bin`) and `rw3d/registry.txt`.
 */
object Rw3dRwm3Loader {
    private const val BLOCK_BYTES = 131072
    private const val VERTEX_STRIDE = 16
    private const val RWM3_MAGIC_0 = 0x52.toByte() // 'R'
    private const val RWM3_MAGIC_1 = 0x57.toByte() // 'W'
    private const val RWM3_MAGIC_2 = 0x4D.toByte() // 'M'
    private const val RWM3_MAGIC_3 = 0x33.toByte() // '3'

    val ALIASES: Map<String, String> = mapOf(
        "tank" to "c_tank",
        "experimentaltank" to "c_experimentaltank",
        "mammothtank" to "c_mammothtank",
        "artillery" to "c_artillery",
        "lasertank" to "c_lasertank",
        "helicopter" to "c_helicopter",
        "extractor" to "extractort1",
        "fabricator" to "fabricatort1",
        "turret" to "c_turret_t1",
        "turrett2" to "c_turret_t2_gun",
        "turrett3" to "c_turret_t3_gun",
        "turret_artillery" to "c_turret_t1_artillery",
        "turret_flamethrower" to "c_turret_t2_flame",
        "antiairturret" to "c_antiairturret",
        "antiairturrett2" to "c_antiairturrett2",
        "antiairturrett3" to "c_antiairturrett3",
        "nukelaucher" to "nukelauncherc",
        "nukelauncher" to "nukelauncherc",
        "antinukelaucher" to "antinukelauncherc",
        "antinukelauncher" to "antinukelauncherc",
        "outpost" to "outpostt1",
        "experimentalcarrier" to "experiementalcarrier",
    )

    fun loadRegistry(): Map<String, Rwm3Entry> {
        val entries = LinkedHashMap<String, Rwm3Entry>()
        Rw3dAssetLoader.openResource("registry.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                val p = line.split('|')
                if (p.size < 10) continue
                val id = p[0].toIntOrNull() ?: continue
                val meshId = p[1].toIntOrNull() ?: continue
                val name = p[7].trim().lowercase(Locale.ROOT)
                if (name.isEmpty()) continue
                val finishColor = p[6].toIntOrNull() ?: 0
                val flags = p[9].toIntOrNull() ?: 0
                val pivots = parsePivots(p[4])
                entries[name] = Rwm3Entry(id, meshId, name, flags, finishColor, pivots)
            }
        }
        return entries
    }

    private fun parsePivots(raw: String): List<Rwm3Pivot> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val parts = trimmed.split(',')
        if (parts.size < 4) return emptyList()
        val result = ArrayList<Rwm3Pivot>(parts.size / 4)
        var i = 0
        while (i + 3 < parts.size) {
            val x = parts[i].toFloatOrNull() ?: 0f
            val y = parts[i + 1].toFloatOrNull() ?: 0f
            val code = parts[i + 2].toFloatOrNull()?.toInt() ?: 0
            val param = parts[i + 3].toFloatOrNull() ?: 0f
            result.add(Rwm3Pivot(x, y, code, param))
            i += 4
        }
        return result
    }

    fun resolveEntry(catalog: Map<String, Rwm3Entry>, rawKey: String): Rwm3Entry? {
        val key = rawKey.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return null
        catalog[key]?.let { return it }
        ALIASES[key]?.let { catalog[it]?.let { e -> return e } }
        catalog["c_$key"]?.let { return it }
        catalog["${key}t1"]?.let { return it }
        if (key.startsWith("c_")) {
            catalog[key.removePrefix("c_")]?.let { return it }
        }
        return null
    }

    private val preloadCache = ConcurrentHashMap<Int, Rwm3UnitData>()
    private val preloadStarted = AtomicBoolean(false)

    private val PRELOAD_PRIORITY_KEYS = listOf(
        "c_tank", "builder", "commandcenter",
        "extractort1", "extractort2", "extractort3",
        "landfactory", "airfactory", "seafactory", "mechfactory",
        "c_turret_t1", "c_turret_t2_gun", "c_turret_t3_gun", "c_antiairturret",
        "hovertank", "heavytank", "c_artillery", "c_helicopter", "gunship", "battleship",
        "crystalresource", "crystal_mid", "tree",
    )

    /**
     * Lossless background pre-decoder: parses full-detail LOD2 unit meshes on a low-priority
     * daemon thread so newly spawned units upload to GPU without causing frame hitches.
     */
    fun startBackgroundPreload(catalog: Map<String, Rwm3Entry>) {
        if (catalog.isEmpty() || !preloadStarted.compareAndSet(false, true)) return
        val ordered = LinkedHashMap<Int, Rwm3Entry>()
        for (key in PRELOAD_PRIORITY_KEYS) {
            catalog[key]?.let { ordered.putIfAbsent(it.meshId, it) }
        }
        for (entry in catalog.values) {
            ordered.putIfAbsent(entry.meshId, entry)
        }
        val thread = Thread({
            for (entry in ordered.values) {
                if (Thread.currentThread().isInterrupted) break
                if (preloadCache.containsKey(entry.meshId)) continue
                runCatching {
                    preloadCache.putIfAbsent(entry.meshId, loadUnitMesh(entry, lod = 2))
                }
            }
        }, "rw3d-mesh-preloader")
        thread.isDaemon = true
        thread.priority = Thread.MIN_PRIORITY
        thread.start()
    }

    /** Retrieves and removes a pre-decoded LOD2 mesh so CPU memory is freed after GPU upload. */
    fun takePreloadedMesh(meshId: Int): Rwm3UnitData? = preloadCache.remove(meshId)

    /** Clears any remaining pre-decoded meshes and allows restarting preload after shutdown. */
    fun clearPreloadCache() {
        preloadCache.clear()
        preloadStarted.set(false)
    }

    fun loadUnitMesh(entry: Rwm3Entry, lod: Int = 2): Rwm3UnitData {
        val primary = "units/${entry.meshId}-$lod.bin"
        val resPath = if (lod != 2 && Rw3dRwm3Loader::class.java.getResource("/rw3d/$primary") == null) {
            "units/${entry.meshId}-2.bin"
        } else {
            primary
        }
        val bytes = Rw3dAssetLoader.openResource(resPath).use { it.readBytes() }
        val decoded = decodeRwm3(bytes)
        return buildUnitData(entry, decoded)
    }

    fun decodeRwm3(data: ByteArray): DecodedRwm3 {
        val isRwm3 = data.size >= 12 &&
            data[0] == RWM3_MAGIC_0 &&
            data[1] == RWM3_MAGIC_1 &&
            data[2] == RWM3_MAGIC_2 &&
            data[3] == RWM3_MAGIC_3

        if (!isRwm3) {
            require(data.size >= 8) { "RWM3 stream too short: ${data.size}" }
            val vc = readIntLE(data, 0)
            val ic = readIntLE(data, 4)
            require(vc > 0 && ic > 0) { "Invalid raw mesh counts: vc=$vc ic=$ic" }
            val unit = if (vc <= 65535) 2 else 4
            val vBytesLen = vc * VERTEX_STRIDE
            val iBytesLen = ic * unit
            require(data.size >= 8 + vBytesLen + iBytesLen) { "Raw mesh truncated" }
            val verts = data.copyOfRange(8, 8 + vBytesLen)
            val indices = IntArray(ic)
            var p = 8 + vBytesLen
            if (unit == 2) {
                for (i in 0 until ic) {
                    indices[i] = (data[p].toInt() and 0xFF) or ((data[p + 1].toInt() and 0xFF) shl 8)
                    p += 2
                }
            } else {
                for (i in 0 until ic) {
                    indices[i] = readIntLE(data, p)
                    p += 4
                }
            }
            return DecodedRwm3(vc, ic, verts, indices)
        }

        val vc = readIntLE(data, 4)
        val ic = readIntLE(data, 8)
        require(vc > 0 && ic > 0) { "Invalid RWM3 counts: vc=$vc ic=$ic" }
        val unit = if (vc <= 65535) 2 else 4
        val expectedLen = 12L + vc.toLong() * VERTEX_STRIDE.toLong() + ic.toLong() * unit.toLong()
        require(data.size.toLong() == expectedLen) {
            "RWM3 length mismatch: actual=${data.size}, expected=$expectedLen (vc=$vc, ic=$ic)"
        }

        val verts = ByteArray(vc * VERTEX_STRIDE)
        val maxVertsPerBlock = BLOCK_BYTES / VERTEX_STRIDE
        var pos = 12
        var vDone = 0
        while (vDone < vc) {
            val cnt = min(vc - vDone, maxVertsPerBlock)
            val outBase = vDone * VERTEX_STRIDE
            // 3 int16 lanes at vertex offsets 0, 2, 4
            for (k in intArrayOf(0, 2, 4)) {
                var acc = 0
                var p = pos + k * cnt
                var dp = outBase + k
                for (i in 0 until cnt) {
                    val delta = (data[p].toInt() and 0xFF) or ((data[p + cnt].toInt() and 0xFF) shl 8)
                    acc = (acc + delta) and 0xFFFF
                    verts[dp] = (acc and 0xFF).toByte()
                    verts[dp + 1] = ((acc ushr 8) and 0xFF).toByte()
                    p++
                    dp += VERTEX_STRIDE
                }
            }
            // 10 byte lanes at vertex offsets 6..15
            for (k in 6 until VERTEX_STRIDE) {
                var acc = 0
                var p = pos + k * cnt
                var dp = outBase + k
                for (i in 0 until cnt) {
                    acc = (acc + data[p].toInt()) and 0xFF
                    verts[dp] = acc.toByte()
                    p++
                    dp += VERTEX_STRIDE
                }
            }
            pos += cnt * VERTEX_STRIDE
            vDone += cnt
        }

        val indices = IntArray(ic)
        val maxIdxPerBlock = BLOCK_BYTES / unit
        var iDone = 0
        while (iDone < ic) {
            val cnt = min(ic - iDone, maxIdxPerBlock)
            if (unit == 2) {
                var acc = 0
                for (i in 0 until cnt) {
                    val lo = data[pos + i].toInt() and 0xFF
                    val hi = data[pos + i + cnt].toInt() and 0xFF
                    acc = (acc + (lo or (hi shl 8))) and 0xFFFF
                    indices[iDone + i] = acc
                }
            } else {
                var acc = 0
                for (i in 0 until cnt) {
                    val b0 = data[pos + i].toInt() and 0xFF
                    val b1 = data[pos + i + cnt].toInt() and 0xFF
                    val b2 = data[pos + i + 2 * cnt].toInt() and 0xFF
                    val b3 = data[pos + i + 3 * cnt].toInt() and 0xFF
                    acc += b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
                    indices[iDone + i] = acc
                }
            }
            pos += cnt * unit
            iDone += cnt
        }

        return DecodedRwm3(vc, ic, verts, indices)
    }

    private fun buildUnitData(entry: Rwm3Entry, decoded: DecodedRwm3): Rwm3UnitData {
        val vc = decoded.vertexCount
        val vb = decoded.vertices
        val pivots = entry.pivots
        val isTree = entry.name == "tree"

        // Unpack all vertices once into SOA arrays (with code==8 tracks & code==10/12 rough unpacked)
        val vx = FloatArray(vc)
        val vy = FloatArray(vc)
        val vz = FloatArray(vc)
        val vnx = FloatArray(vc)
        val vny = FloatArray(vc)
        val vnz = FloatArray(vc)
        val vr = FloatArray(vc)
        val vg = FloatArray(vc)
        val vbl = FloatArray(vc)
        val vTeam = FloatArray(vc)
        val vRough = FloatArray(vc)
        val vEmit = FloatArray(vc)
        val vSlot = IntArray(vc)

        for (i in 0 until vc) {
            val o = i * VERTEX_STRIDE
            var x = readShortLE(vb, o) / 160f
            var y = readShortLE(vb, o + 2) / 160f
            var z = readShortLE(vb, o + 4) / 160f

            var nx = vb[o + 6].toInt() / 127f
            var ny = vb[o + 7].toInt() / 127f
            var nz = vb[o + 8].toInt() / 127f
            val nLen = sqrt(nx * nx + ny * ny + nz * nz)
            if (nLen > 1e-4f) {
                nx /= nLen; ny /= nLen; nz /= nLen
            } else {
                nx = 0f; ny = 0f; nz = 1f
            }

            val r = (vb[o + 9].toInt() and 0xFF) / 255f
            val g = (vb[o + 10].toInt() and 0xFF) / 255f
            val b = (vb[o + 11].toInt() and 0xFF) / 255f
            val p0 = (vb[o + 12].toInt() and 0xFF) / 255f
            val p1 = (vb[o + 13].toInt() and 0xFF) / 255f
            val p2 = (vb[o + 14].toInt() and 0xFF) / 255f
            val slot = vb[o + 15].toInt() and 0xFF

            var team = p0
            var rough = p1
            var emit = if (isTree) 0f else (p2 * 2.0f).coerceIn(0f, 1.65f)

            if (slot in 1..pivots.size) {
                val spec = pivots[slot - 1]
                when (spec.code) {
                    8 -> {
                        val h = spec.y
                        val rad = spec.param
                        val loopLen = 4f * h + (2.0 * PI).toFloat() * rad
                        if (loopLen > 1e-4f && rad > 1e-4f) {
                            val rawT = loopLen * p0 / max(0.0001f, p2)
                            val t = ((rawT % loopLen) + loopLen) % loopLen
                            val piF = PI.toFloat()
                            val along: Float
                            var up = rad + 0.34f
                            val theta: Float
                            when {
                                t < 2f * h -> {
                                    along = t - h
                                    up -= rad
                                    theta = 0f
                                }
                                t < 2f * h + piF * rad -> {
                                    theta = (t - 2f * h) / rad
                                    along = h + sin(theta) * rad
                                    up -= cos(theta) * rad
                                }
                                t < 4f * h + piF * rad -> {
                                    theta = piF
                                    along = 3f * h + piF * rad - t
                                    up += rad
                                }
                                else -> {
                                    theta = (t - 4f * h) / rad
                                    along = -h + sin(theta) * rad
                                    up -= cos(theta) * rad
                                }
                            }
                            val c = cos(theta)
                            val s = sin(theta)
                            val ry = c * y - s * z + spec.x + along
                            val rz = s * y + c * z + up
                            val rny = c * ny - s * nz
                            val rnz = s * ny + c * nz
                            y = ry; z = rz
                            ny = rny; nz = rnz
                        }
                        team = 0f
                        emit = 0f
                    }
                    10 -> {
                        val slide = if (p1 >= 0.5f) 1f else 0f
                        rough = ((255f * p1 - 128f * slide) / 127f).coerceIn(0.05f, 0.98f)
                    }
                    12 -> {
                        val packedRole = floor(255f * p1 + 0.5f)
                        rough = ((packedRole % 32f) / 31f).coerceIn(0.05f, 0.98f)
                    }
                }
            }

            vx[i] = x; vy[i] = y; vz[i] = z
            vnx[i] = nx; vny[i] = ny; vnz[i] = nz
            vr[i] = r; vg[i] = g; vbl[i] = b
            vTeam[i] = team; vRough[i] = rough; vEmit[i] = emit
            vSlot[i] = slot
        }

        // Precompute part metadata per slot (key 0 = static hull)
        val slotToPartKey = IntArray(256)
        val partMeta = LinkedHashMap<Int, Rwm3PartMeta>()
        partMeta[0] = Rwm3PartMeta(Rwm3PartKind.HULL, 0f, 0f, -1, 0f)

        val turretPivots = ArrayList<Triple<Float, Float, Int>>() // (px, py, turretIdx)
        var nextTurretIdx = 0
        var nextBipedLeg = 0
        var nextSpiderLeg = 0
        for (idx in pivots.indices) {
            val slot = idx + 1
            val spec = pivots[idx]
            when (spec.code) {
                1 -> {
                    val tIdx = nextTurretIdx++
                    turretPivots.add(Triple(spec.x, spec.y, tIdx))
                    slotToPartKey[slot] = slot
                    partMeta[slot] = Rwm3PartMeta(Rwm3PartKind.TURRET, spec.x, spec.y, tIdx, 0f)
                }
                10 -> {
                    val matched = turretPivots.firstOrNull { (px, py, _) ->
                        hypot((px - spec.x).toDouble(), (py - spec.y).toDouble()) <= 1.5
                    }
                    val tIdx = matched?.third ?: nextTurretIdx++
                    if (matched == null) turretPivots.add(Triple(spec.x, spec.y, tIdx))
                    slotToPartKey[slot] = slot
                    partMeta[slot] = Rwm3PartMeta(Rwm3PartKind.BARREL, spec.x, spec.y, tIdx, 0f)
                }
                2 -> {
                    slotToPartKey[slot] = slot
                    partMeta[slot] = Rwm3PartMeta(Rwm3PartKind.SPINNER_Z, spec.x, spec.y, -1, spec.param)
                }
                6 -> {
                    slotToPartKey[slot] = slot
                    partMeta[slot] = Rwm3PartMeta(Rwm3PartKind.SPINNER_YZ, spec.x, spec.y, -1, spec.param)
                }
                7 -> {
                    val lIdx = nextBipedLeg++
                    slotToPartKey[slot] = slot
                    partMeta[slot] = Rwm3PartMeta(
                        Rwm3PartKind.BIPED_LEG, 0f, spec.y, -1, 0f,
                        legIndex = lIdx, stridePhase = spec.x, strideAmp = spec.param,
                    )
                }
                12 -> {
                    val lIdx = nextSpiderLeg++
                    slotToPartKey[slot] = slot
                    partMeta[slot] = Rwm3PartMeta(
                        Rwm3PartKind.SPIDER_LEG, spec.x, spec.y, -1, 0f,
                        legIndex = lIdx,
                    )
                }
                else -> {
                    slotToPartKey[slot] = 0
                }
            }
        }

        // Bucket triangles by part key
        val triCounts = HashMap<Int, Int>()
        val idxArr = decoded.indices
        val triTotal = idxArr.size / 3
        for (t in 0 until triTotal) {
            val i0 = idxArr[t * 3]
            val slot = if (i0 in 0 until vc) vSlot[i0] else 0
            val key = if (slot in 0..255) slotToPartKey[slot] else 0
            triCounts[key] = (triCounts[key] ?: 0) + 1
        }

        val builders = HashMap<Int, IndexedPartBuilder>()
        for ((key, tCount) in triCounts) {
            if (tCount > 0) builders[key] = IndexedPartBuilder(vc, tCount * 3)
        }

        var maxRadiusSq = 100f
        for (i in 0 until vc) {
            val r2 = vx[i] * vx[i] + vy[i] * vy[i]
            if (r2 > maxRadiusSq) maxRadiusSq = r2
        }

        for (t in 0 until triTotal) {
            val i0 = idxArr[t * 3]
            val i1 = idxArr[t * 3 + 1]
            val i2 = idxArr[t * 3 + 2]
            if (i0 !in 0 until vc || i1 !in 0 until vc || i2 !in 0 until vc) continue
            val slot = vSlot[i0]
            val key = if (slot in 0..255) slotToPartKey[slot] else 0
            val b = builders[key] ?: continue
            b.emitVertex(i0, vx, vy, vz, vnx, vny, vnz, vr, vg, vbl, vTeam, vRough, vEmit)
            b.emitVertex(i1, vx, vy, vz, vnx, vny, vnz, vr, vg, vbl, vTeam, vRough, vEmit)
            b.emitVertex(i2, vx, vy, vz, vnx, vny, vnz, vr, vg, vbl, vTeam, vRough, vEmit)
        }

        val parts = ArrayList<Rwm3PartData>(builders.size)
        for ((key, builder) in builders) {
            val meta = partMeta[key] ?: continue
            val indexed = builder.build()
            if (indexed.triangleCount > 0) {
                var pivotZ = 0f
                if (meta.kind == Rwm3PartKind.BARREL || meta.kind == Rwm3PartKind.BIPED_LEG) {
                    var sumZ = 0f
                    var maxZ = Float.NEGATIVE_INFINITY
                    val vcPart = indexed.vertexCount
                    for (vi in 0 until vcPart) {
                        val zv = indexed.positions[vi * 3 + 2]
                        sumZ += zv
                        if (zv > maxZ) maxZ = zv
                    }
                    pivotZ = if (meta.kind == Rwm3PartKind.BIPED_LEG) maxZ else (sumZ / vcPart.coerceAtLeast(1))
                }
                parts.add(
                    Rwm3PartData(
                        kind = meta.kind,
                        pivotX = meta.px,
                        pivotY = meta.py,
                        turretIndex = meta.turretIndex,
                        spinSpeed = meta.spinSpeed,
                        indexed = indexed,
                        pivotZ = pivotZ,
                        legIndex = meta.legIndex,
                        stridePhase = meta.stridePhase,
                        strideAmp = meta.strideAmp,
                    ),
                )
            }
        }
        return Rwm3UnitData(entry, parts, sqrt(maxRadiusSq))
    }

    private fun readIntLE(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun readShortLE(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)).toShort().toInt()

    private class Rwm3PartMeta(
        val kind: Rwm3PartKind,
        val px: Float,
        val py: Float,
        val turretIndex: Int,
        val spinSpeed: Float,
        val legIndex: Int = -1,
        val stridePhase: Float = 0f,
        val strideAmp: Float = 0f,
    )

    private class IndexedPartBuilder(sourceVertexCount: Int, indexCapacity: Int) {
        private val remap = IntArray(sourceVertexCount) { -1 }
        private val positions = FloatArray(min(sourceVertexCount, indexCapacity) * 3)
        private val normals = FloatArray(positions.size)
        private val colors = FloatArray(positions.size)
        private val props = FloatArray(positions.size)
        private val indices = IntArray(indexCapacity)
        private var vertCount = 0
        private var idxCount = 0

        fun emitVertex(
            srcIdx: Int,
            vx: FloatArray, vy: FloatArray, vz: FloatArray,
            vnx: FloatArray, vny: FloatArray, vnz: FloatArray,
            vr: FloatArray, vg: FloatArray, vbl: FloatArray,
            vTeam: FloatArray, vRough: FloatArray, vEmit: FloatArray,
        ) {
            var localIdx = remap[srcIdx]
            if (localIdx < 0) {
                localIdx = vertCount++
                remap[srcIdx] = localIdx
                val o = localIdx * 3
                positions[o] = vx[srcIdx]; positions[o + 1] = vy[srcIdx]; positions[o + 2] = vz[srcIdx]
                normals[o] = vnx[srcIdx]; normals[o + 1] = vny[srcIdx]; normals[o + 2] = vnz[srcIdx]
                colors[o] = vr[srcIdx]; colors[o + 1] = vg[srcIdx]; colors[o + 2] = vbl[srcIdx]
                props[o] = vTeam[srcIdx]; props[o + 1] = vRough[srcIdx]; props[o + 2] = vEmit[srcIdx]
            }
            indices[idxCount++] = localIdx
        }

        fun build(): IndexedPartMesh {
            val vLen = vertCount * 3
            return IndexedPartMesh(
                positions = if (vLen == positions.size) positions else positions.copyOf(vLen),
                normals = if (vLen == normals.size) normals else normals.copyOf(vLen),
                colors = if (vLen == colors.size) colors else colors.copyOf(vLen),
                props = if (vLen == props.size) props else props.copyOf(vLen),
                indices = if (idxCount == indices.size) indices else indices.copyOf(idxCount),
            )
        }
    }
}
