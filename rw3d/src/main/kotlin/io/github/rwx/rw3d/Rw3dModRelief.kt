package io.github.rwx.rw3d

import com.corrodinggames.rts.game.units.custom.CustomUnit
import com.corrodinggames.rts.gameFramework.graphics.Texture
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class ReliefIndexedMesh(
    val positions: FloatArray,
    val normals: FloatArray,
    val colors: FloatArray,
    val props: FloatArray,
    val sourceUv: FloatArray,
    val indices: IntArray,
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3
}

class ModTurretPart(
    val turretIndex: Int,
    val offsetX: Float,
    val offsetY: Float,
    val offsetZ: Float,
    val gpu: Rw3dGpuMesh,
)

class GpuModReliefUnit(
    val hull: Rw3dGpuMesh,
    val turrets: List<ModTurretPart>,
    val motorKind: Float,
    val isStructure: Boolean,
    val hasLegs: Boolean,
) {
    fun dispose() {
        hull.dispose()
        turrets.forEach { it.gpu.dispose() }
    }
}

/**
 * Pure-JVM 2D-to-3D relief extruder for arbitrary third-party Mod units (`CustomUnit`).
 * Mirrors RW3D's `Relief` + `FusionModel`: computes a beveled distance-field top surface
 * (`sourceUV.z = +1`) mapped into `Rw3dUnitAtlas` and automatically extrudes louvered metal
 * side walls (`sourceUV.z = -1`) so Mod units integrate seamlessly with `hull.frag`.
 */
object Rw3dModRelief {
    private const val MAX_GRID_DIM = 40
    private const val MAX_TURRETS = 12

    fun extrudeSprite(
        argb: IntArray,
        imgW: Int,
        imgH: Int,
        subX: Int,
        subY: Int,
        subW: Int,
        subH: Int,
        atlasRegion: AtlasRegion,
        worldScale: Float = 1.0f,
        baseZ: Float = 0.0f,
        thickness: Float = 9.0f,
    ): ReliefIndexedMesh? {
        if (imgW <= 0 || imgH <= 0 || subW <= 0 || subH <= 0) return null
        val step = max(1, (max(subW, subH) + MAX_GRID_DIM - 1) / MAX_GRID_DIM)
        val gw = ((subW + step - 1) / step).coerceAtLeast(1)
        val gh = ((subH + step - 1) / step).coerceAtLeast(1)
        val cellCount = gw * gh

        val solid = BooleanArray(cellCount)
        val luma = FloatArray(cellCount)
        var solidCount = 0
        for (gy in 0 until gh) {
            val sy = (subY + gy * step).coerceIn(0, imgH - 1)
            val rowOff = sy * imgW
            for (gx in 0 until gw) {
                val sx = (subX + gx * step).coerceIn(0, imgW - 1)
                val px = argb[rowOff + sx]
                val a = (px ushr 24) and 0xFF
                val idx = gy * gw + gx
                if (a >= 96) {
                    solid[idx] = true
                    solidCount++
                    val r = ((px ushr 16) and 0xFF) / 255f
                    val g = ((px ushr 8) and 0xFF) / 255f
                    val b = (px and 0xFF) / 255f
                    luma[idx] = 0.24f * r + 0.65f * g + 0.11f * b
                }
            }
        }
        if (solidCount == 0) return null

        // 2-pass Manhattan distance field to alpha silhouette edge
        val maxDist = (max(gw, gh) + 1)
        val dist = IntArray(cellCount) { if (solid[it]) maxDist else 0 }
        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                val i = gy * gw + gx
                if (!solid[i]) continue
                var d = dist[i]
                if (gx == 0 || gy == 0 || gx == gw - 1 || gy == gh - 1) {
                    d = 1
                } else {
                    d = min(d, dist[i - 1] + 1)
                    d = min(d, dist[i - gw] + 1)
                }
                dist[i] = d
            }
        }
        for (gy in gh - 1 downTo 0) {
            for (gx in gw - 1 downTo 0) {
                val i = gy * gw + gx
                if (!solid[i]) continue
                var d = dist[i]
                if (gx < gw - 1) d = min(d, dist[i + 1] + 1)
                if (gy < gh - 1) d = min(d, dist[i + gw] + 1)
                dist[i] = d
            }
        }

        // Compute beveled height field per cell
        val zTop = FloatArray(cellCount)
        val bevelSpan = max(2.2f, min(gw, gh) * 0.22f)
        for (i in 0 until cellCount) {
            if (!solid[i]) continue
            val t = (dist[i].toFloat() / bevelSpan).coerceIn(0f, 1f)
            val bevel = 0.42f + 0.58f * sqrt(t)
            zTop[i] = baseZ + thickness * (bevel + 0.18f * luma[i])
        }

        val cellW = (subW.toFloat() / gw.toFloat()) * worldScale
        val cellH = (subH.toFloat() / gh.toFloat()) * worldScale
        val halfWorldW = (subW * worldScale) * 0.5f
        val halfWorldH = (subH * worldScale) * 0.5f

        val positions = FloatArrayList(solidCount * 16)
        val normals = FloatArrayList(solidCount * 16)
        val colors = FloatArrayList(solidCount * 16)
        val props = FloatArrayList(solidCount * 16)
        val sourceUv = FloatArrayList(solidCount * 16)
        val indices = IntArrayList(solidCount * 12)

        fun emitVertex(
            x: Float, y: Float, z: Float,
            nx: Float, ny: Float, nz: Float,
            cr: Float, cg: Float, cb: Float,
            team: Float, rough: Float, emit: Float,
            su: Float, sv: Float, sw: Float,
        ): Int {
            val idx = positions.size / 3
            positions.add3(x, y, z)
            normals.add3(nx, ny, nz)
            colors.add3(cr, cg, cb)
            props.add3(team, rough, emit)
            sourceUv.add3(su, sv, sw)
            return idx
        }

        fun heightOrEdge(gx: Int, gy: Int, fallback: Float): Float =
            if (gx in 0 until gw && gy in 0 until gh && solid[gy * gw + gx]) zTop[gy * gw + gx] else fallback

        for (gy in 0 until gh) {
            // In Rusted Warfare 2D sprites, row 0 is UP (-Y in world/RWM3 convention)
            val y0 = -halfWorldH + gy * cellH
            val y1 = y0 + cellH
            val vCenter = atlasRegion.y + ((gy + 0.5f) / gh) * atlasRegion.h

            for (gx in 0 until gw) {
                val i = gy * gw + gx
                if (!solid[i]) continue
                val x0 = -halfWorldW + gx * cellW
                val x1 = x0 + cellW
                val zc = zTop[i]
                val uCenter = atlasRegion.x + ((gx + 0.5f) / gw) * atlasRegion.w

                val zl = heightOrEdge(gx - 1, gy, zc - thickness * 0.25f)
                val zr = heightOrEdge(gx + 1, gy, zc - thickness * 0.25f)
                val zu = heightOrEdge(gx, gy - 1, zc - thickness * 0.25f)
                val zd = heightOrEdge(gx, gy + 1, zc - thickness * 0.25f)
                var nx = (zl - zr) / (2f * cellW.coerceAtLeast(0.1f))
                var ny = (zu - zd) / (2f * cellH.coerceAtLeast(0.1f))
                var nz = 1f
                val nLen = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                nx /= nLen; ny /= nLen; nz /= nLen

                // Top face (`sourceUV.z = +1.0` triggers hull.frag atlas sampling)
                val v0 = emitVertex(x0, y0, zc, nx, ny, nz, 0.76f, 0.78f, 0.80f, 0f, 0.56f, 0f, uCenter, vCenter, 1.0f)
                val v1 = emitVertex(x1, y0, zc, nx, ny, nz, 0.76f, 0.78f, 0.80f, 0f, 0.56f, 0f, uCenter, vCenter, 1.0f)
                val v2 = emitVertex(x1, y1, zc, nx, ny, nz, 0.76f, 0.78f, 0.80f, 0f, 0.56f, 0f, uCenter, vCenter, 1.0f)
                val v3 = emitVertex(x0, y1, zc, nx, ny, nz, 0.76f, 0.78f, 0.80f, 0f, 0.56f, 0f, uCenter, vCenter, 1.0f)
                indices.addTri(v0, v3, v2)
                indices.addTri(v0, v2, v1)

                // Exposed side walls (`sourceUV.z = -1.0` triggers hull.frag louvered metal side panels)
                fun emitSide(ax: Float, ay: Float, bx: Float, by: Float, snx: Float, sny: Float) {
                    val s0 = emitVertex(ax, ay, baseZ, snx, sny, 0f, 0.36f, 0.39f, 0.42f, 0.12f, 0.52f, 0f, uCenter, vCenter, -1.0f)
                    val s1 = emitVertex(bx, by, baseZ, snx, sny, 0f, 0.36f, 0.39f, 0.42f, 0.12f, 0.52f, 0f, uCenter, vCenter, -1.0f)
                    val s2 = emitVertex(bx, by, zc, snx, sny, 0f, 0.36f, 0.39f, 0.42f, 0.12f, 0.52f, 0f, uCenter, vCenter, -1.0f)
                    val s3 = emitVertex(ax, ay, zc, snx, sny, 0f, 0.36f, 0.39f, 0.42f, 0.12f, 0.52f, 0f, uCenter, vCenter, -1.0f)
                    indices.addTri(s0, s1, s2)
                    indices.addTri(s0, s2, s3)
                }

                if (gx == 0 || !solid[i - 1]) emitSide(x0, y1, x0, y0, -1f, 0f)
                if (gx == gw - 1 || !solid[i + 1]) emitSide(x1, y0, x1, y1, 1f, 0f)
                if (gy == 0 || !solid[i - gw]) emitSide(x0, y0, x1, y0, 0f, -1f)
                if (gy == gh - 1 || !solid[i + gw]) emitSide(x1, y1, x0, y1, 0f, 1f)
            }
        }

        if (indices.size == 0) return null
        return ReliefIndexedMesh(
            positions = positions.toArray(),
            normals = normals.toArray(),
            colors = colors.toArray(),
            props = props.toArray(),
            sourceUv = sourceUv.toArray(),
            indices = indices.toArray(),
        )
    }

    /** Attempts to pack and extrude a Mod `CustomUnit` (body + up to 12 turrets). */
    fun buildForCustomUnit(unit: CustomUnit, atlas: Rw3dUnitAtlas): GpuModReliefUnit? {
        val cfg = unit.unitConfig ?: return null
        val baseTex = cfg.baseTexture ?: return null
        val imgW = baseTex.m()
        val imgH = baseTex.l()
        if (imgW <= 0 || imgH <= 0) return null
        val argb = runCatching { baseTex.argbPixelsCopy }.getOrNull() ?: return null
        if (argb.size < imgW * imgH) return null

        val fw = if (cfg.frameWidth in 1..imgW) cfg.frameWidth else imgW
        val fh = if (cfg.frameHeight in 1..imgH) cfg.frameHeight else imgH
        val cols = (imgW / fw).coerceAtLeast(1)
        val frameIdx = cfg.default_frame.coerceAtLeast(0)
        val subX = ((frameIdx % cols) * fw).coerceIn(0, imgW - fw)
        val subY = ((frameIdx / cols) * fh).coerceIn(0, imgH - fh)

        val keyBase = cfg.name ?: unit.unitType.unitTypeDescriptionShort ?: "mod_${cfg.configHash}"
        val bodyRegion = atlas.allocateAndPack("$keyBase#body", argb, imgW, imgH, subX, subY, fw, fh) ?: return null

        val isStructure = cfg.isBuildingUnit
        val isFlying = unit.isAirborne
        val thickness = when {
            isStructure -> 15.0f
            isFlying -> 5.5f
            else -> 8.5f
        }
        val baseZ = if (cfg.legConfig != null && cfg.legConfig.isNotEmpty()) 6.0f else 0.0f
        val hullMesh = extrudeSprite(
            argb, imgW, imgH, subX, subY, fw, fh, bodyRegion,
            worldScale = 1.0f, baseZ = baseZ, thickness = thickness,
        ) ?: return null

        val hullGpu = Rw3dGpuMesh.fromIndexedWithSourceUv(
            hullMesh.positions, hullMesh.normals, hullMesh.colors, hullMesh.props, hullMesh.sourceUv, hullMesh.indices,
        )

        val turrets = ArrayList<ModTurretPart>()
        val cfgTurrets = cfg.turrets
        if (cfgTurrets != null) {
            val maxCount = cfgTurrets.size.coerceAtMost(MAX_TURRETS)
            for (i in 0 until maxCount) {
                val tc = cfgTurrets[i] ?: continue
                val tTex: Texture = tc.image ?: cfg.image_turret ?: continue
                val tw = tTex.m()
                val th = tTex.l()
                if (tw <= 0 || th <= 0) continue
                val tArgb = runCatching { tTex.argbPixelsCopy }.getOrNull() ?: continue
                if (tArgb.size < tw * th) continue
                val tRegion = atlas.allocateAndPack("$keyBase#turret$i", tArgb, tw, th) ?: continue
                val tMesh = extrudeSprite(
                    tArgb, tw, th, 0, 0, tw, th, tRegion,
                    worldScale = 1.0f, baseZ = 0f, thickness = if (isStructure) 5.5f else 4.2f,
                ) ?: continue
                val tGpu = Rw3dGpuMesh.fromIndexedWithSourceUv(
                    tMesh.positions, tMesh.normals, tMesh.colors, tMesh.props, tMesh.sourceUv, tMesh.indices,
                )
                turrets.add(
                    ModTurretPart(
                        turretIndex = tc.turretIndex.coerceAtLeast(i),
                        offsetX = tc.offsetX,
                        offsetY = tc.offsetY,
                        offsetZ = baseZ + thickness * 0.92f + tc.offsetHeight,
                        gpu = tGpu,
                    ),
                )
            }
        }

        return GpuModReliefUnit(
            hull = hullGpu,
            turrets = turrets,
            motorKind = if (isStructure) 2.0f else 0.85f,
            isStructure = isStructure,
            hasLegs = cfg.legConfig != null && cfg.legConfig.isNotEmpty(),
        )
    }

    private class FloatArrayList(initialCap: Int) {
        private var data = FloatArray(initialCap.coerceAtLeast(64))
        var size = 0
            private set

        fun add3(a: Float, b: Float, c: Float) {
            if (size + 3 > data.size) data = data.copyOf(data.size * 2)
            data[size++] = a; data[size++] = b; data[size++] = c
        }

        fun toArray(): FloatArray = if (size == data.size) data else data.copyOf(size)
    }

    private class IntArrayList(initialCap: Int) {
        private var data = IntArray(initialCap.coerceAtLeast(64))
        var size = 0
            private set

        fun addTri(a: Int, b: Int, c: Int) {
            if (size + 3 > data.size) data = data.copyOf(data.size * 2)
            data[size++] = a; data[size++] = b; data[size++] = c
        }

        fun toArray(): IntArray = if (size == data.size) data else data.copyOf(size)
    }
}
