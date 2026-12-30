package io.github.rwx.rw3d

import com.corrodinggames.rts.game.map.MapLayer
import com.corrodinggames.rts.game.map.TileMap
import com.corrodinggames.rts.game.map.Tileset
import io.github.rwx.geometry.Rect
import org.lwjgl.opengl.GL11
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class MapTextureBake(
    val width: Int,
    val height: Int,
    val fieldRgb: ByteArray,
    val overlayRgb: ByteArray,
)

private class TilesetPixels(
    val width: Int,
    val height: Int,
    val argb: IntArray,
)

enum class LandscapePassMode {
    GROUND,
    SEABED,
    SHADOW_CLIFFS,
}

class TerrainChunkData(
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float,
    val hasWater: Boolean,
    val hasCliff: Boolean,
    val positions: FloatArray,
    val normals: FloatArray,
    val colors: FloatArray,
    val props: FloatArray,
    val indices: IntArray,
)

class TerrainChunk(
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float,
    val hasWater: Boolean,
    val hasCliff: Boolean,
    val gpu: Rw3dGpuMesh,
)

/**
 * Pure-JVM terrain height & material field matching `ground.frag` / `seabed.frag` vertex attributes:
 * - `color` (`rgb`): `(ao, climate, cover)`
 * - `props` (`gl_MultiTexCoord0`): `(wet, heat, rock)`
 */
class TerrainGrid(
    val cols: Int,
    val rows: Int,
    val dx: Float,
    val dy: Float,
    val z: FloatArray,
    val wet: FloatArray,
    val heat: FloatArray,
    val rock: FloatArray,
    val ao: FloatArray,
    val climate: FloatArray,
    val cover: FloatArray,
    val hasWater: Boolean,
) {
    val worldWidth: Float get() = (cols - 1) * dx
    val worldHeight: Float get() = (rows - 1) * dy

    fun index(gx: Int, gy: Int): Int =
        gy.coerceIn(0, rows - 1) * cols + gx.coerceIn(0, cols - 1)

    fun elevationAt(worldX: Float, worldY: Float): Float {
        if (cols < 2 || rows < 2) return 0f
        val fx = (worldX / dx).coerceIn(0f, (cols - 1).toFloat())
        val fy = (worldY / dy).coerceIn(0f, (rows - 1).toFloat())
        val x0 = floor(fx).toInt().coerceAtMost(cols - 2)
        val y0 = floor(fy).toInt().coerceAtMost(rows - 2)
        val tx = fx - x0
        val ty = fy - y0
        val z00 = z[index(x0, y0)]
        val z10 = z[index(x0 + 1, y0)]
        val z01 = z[index(x0, y0 + 1)]
        val z11 = z[index(x0 + 1, y0 + 1)]
        val top = z00 + (z10 - z00) * tx
        val bot = z01 + (z11 - z01) * tx
        return top + (bot - top) * ty
    }

    fun normalAt(gx: Int, gy: Int): FloatArray {
        val zl = z[index(gx - 1, gy)]
        val zr = z[index(gx + 1, gy)]
        val zd = z[index(gx, gy - 1)]
        val zu = z[index(gx, gy + 1)]
        var nx = (zl - zr) / (2f * dx.coerceAtLeast(1f))
        var ny = (zd - zu) / (2f * dy.coerceAtLeast(1f))
        var nz = 1f
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
        nx /= len; ny /= len; nz /= len
        return floatArrayOf(nx, ny, nz)
    }

    fun toMeshData(): MeshData {
        val cellCount = (cols - 1).coerceAtLeast(0) * (rows - 1).coerceAtLeast(0)
        val vertCount = cellCount * 6
        val positions = FloatArray(vertCount * 3)
        val normals = FloatArray(vertCount * 3)
        val colors = FloatArray(vertCount * 3)
        val props = FloatArray(vertCount * 3)
        val plateUv = FloatArray(vertCount * 4)
        val localPos = FloatArray(vertCount * 3)

        var v = 0
        fun emit(gx: Int, gy: Int) {
            val idx = index(gx, gy)
            val wx = gx * dx
            val wy = gy * dy
            val wz = z[idx]
            val n = normalAt(gx, gy)
            val i3 = v * 3
            positions[i3] = wx; positions[i3 + 1] = wy; positions[i3 + 2] = wz
            localPos[i3] = wx; localPos[i3 + 1] = wy; localPos[i3 + 2] = wz
            normals[i3] = n[0]; normals[i3 + 1] = n[1]; normals[i3 + 2] = n[2]
            colors[i3] = ao[idx]; colors[i3 + 1] = climate[idx]; colors[i3 + 2] = cover[idx]
            props[i3] = wet[idx]; props[i3 + 1] = heat[idx]; props[i3 + 2] = rock[idx]
            v++
        }

        for (gy in 0 until rows - 1) {
            for (gx in 0 until cols - 1) {
                emit(gx, gy)
                emit(gx + 1, gy)
                emit(gx + 1, gy + 1)
                emit(gx, gy)
                emit(gx + 1, gy + 1)
                emit(gx, gy + 1)
            }
        }
        return MeshData(positions, normals, colors, props, plateUv, localPos)
    }

    /** Builds indexed terrain chunks for frustum culling and compact GPU drawing. */
    fun buildChunks(chunkTiles: Int = DEFAULT_CHUNK_TILES): List<TerrainChunkData> {
        val cellsX = (cols - 1).coerceAtLeast(0)
        val cellsY = (rows - 1).coerceAtLeast(0)
        if (cellsX == 0 || cellsY == 0) return emptyList()
        val step = chunkTiles.coerceAtLeast(4)
        val out = ArrayList<TerrainChunkData>()

        var y0 = 0
        while (y0 < cellsY) {
            val y1 = (y0 + step).coerceAtMost(cellsY)
            val vyCount = y1 - y0 + 1
            var x0 = 0
            while (x0 < cellsX) {
                val x1 = (x0 + step).coerceAtMost(cellsX)
                val vxCount = x1 - x0 + 1
                val vTotal = vxCount * vyCount
                val positions = FloatArray(vTotal * 3)
                val normals = FloatArray(vTotal * 3)
                val colors = FloatArray(vTotal * 3)
                val props = FloatArray(vTotal * 3)
                val indices = IntArray((x1 - x0) * (y1 - y0) * 6)

                var minZ = Float.POSITIVE_INFINITY
                var maxZ = Float.NEGATIVE_INFINITY
                var hasWater = false
                var hasRock = false
                var vi = 0
                for (gy in y0..y1) {
                    val wy = gy * dy
                    for (gx in x0..x1) {
                        val wx = gx * dx
                        val idx = index(gx, gy)
                        val wz = z[idx]
                        if (wz < minZ) minZ = wz
                        if (wz > maxZ) maxZ = wz
                        if (wet[idx] > 0.08f) hasWater = true
                        if (rock[idx] > 0.15f) hasRock = true
                        val n = normalAt(gx, gy)
                        val o = vi * 3
                        positions[o] = wx; positions[o + 1] = wy; positions[o + 2] = wz
                        normals[o] = n[0]; normals[o + 1] = n[1]; normals[o + 2] = n[2]
                        colors[o] = ao[idx]; colors[o + 1] = climate[idx]; colors[o + 2] = cover[idx]
                        props[o] = wet[idx]; props[o + 1] = heat[idx]; props[o + 2] = rock[idx]
                        vi++
                    }
                }

                var ii = 0
                for (ly in 0 until (y1 - y0)) {
                    val row0 = ly * vxCount
                    val row1 = row0 + vxCount
                    for (lx in 0 until (x1 - x0)) {
                        val a = row0 + lx
                        val b = a + 1
                        val c = row1 + lx + 1
                        val d = row1 + lx
                        indices[ii++] = a; indices[ii++] = b; indices[ii++] = c
                        indices[ii++] = a; indices[ii++] = c; indices[ii++] = d
                    }
                }

                val hasCliff = hasRock || (maxZ - minZ) > 6.5f
                out.add(
                    TerrainChunkData(
                        minX = x0 * dx,
                        minY = y0 * dy,
                        maxX = x1 * dx,
                        maxY = y1 * dy,
                        hasWater = hasWater,
                        hasCliff = hasCliff,
                        positions = positions,
                        normals = normals,
                        colors = colors,
                        props = props,
                        indices = indices,
                    ),
                )
                x0 += step
            }
            y0 += step
        }
        return out
    }

    companion object {
        const val DEFAULT_CHUNK_TILES = 16
        const val FLAG_WATER = 1
        const val FLAG_LAVA = 2
        const val FLAG_CLIFF = 4
        const val FLAG_BRIDGE = 8
        const val FLAG_RESOURCE = 16

        fun fromTileMap(tileMap: TileMap): TerrainGrid =
            fromTileMap(tileMap, null)

        internal fun fromTileMap(tileMap: TileMap, bake: MapTextureBake?): TerrainGrid {
            val tw = tileMap.tileCountX.coerceAtLeast(2)
            val th = tileMap.tileCountY.coerceAtLeast(2)
            val step = if (tw <= 160 && th <= 160) 1 else 2
            val dx = tileMap.tileWorldSizeX.toFloat().coerceAtLeast(1f) * step
            val dy = tileMap.tileWorldSizeY.toFloat().coerceAtLeast(1f) * step
            val cols = (tw + step - 1) / step + 1
            val rows = (th + step - 1) / step + 1
            val flags = IntArray(cols * rows)
            val sampleRgb = if (bake != null) IntArray(cols * rows) else null

            for (gy in 0 until rows) {
                val ty = (gy * step).coerceAtMost(th - 1)
                for (gx in 0 until cols) {
                    val tx = (gx * step).coerceAtMost(tw - 1)
                    val tile = tileMap.getTileAt(tx, ty) ?: continue
                    var f = 0
                    if (tile.isWater) f = f or FLAG_WATER
                    if (tile.isLava) f = f or FLAG_LAVA
                    if (tile.isCliff) f = f or FLAG_CLIFF
                    if (tile.isWaterBridge) f = f or FLAG_BRIDGE
                    if (tile.isResourcePool) f = f or FLAG_RESOURCE
                    flags[gy * cols + gx] = f
                    if (sampleRgb != null && bake != null) {
                        val u = ((tx + 0.5f) / tw * bake.width).toInt().coerceIn(0, bake.width - 1)
                        val vTop = ((ty + 0.5f) / th * bake.height).toInt().coerceIn(0, bake.height - 1)
                        // Undo bottom-up Y-flip used by mapInk/overlays shaders
                        val row = bake.height - 1 - vTop
                        val o = (row * bake.width + u) * 3
                        val r = bake.fieldRgb[o].toInt() and 0xFF
                        val g = bake.fieldRgb[o + 1].toInt() and 0xFF
                        val b = bake.fieldRgb[o + 2].toInt() and 0xFF
                        sampleRgb[gy * cols + gx] = (r shl 16) or (g shl 8) or b
                    }
                }
            }
            return fromFlags(cols, rows, dx, dy, flags, sampleRgb)
        }

        fun fromFlags(
            cols: Int,
            rows: Int,
            dx: Float,
            dy: Float,
            flags: IntArray,
            sampleRgb: IntArray? = null,
        ): TerrainGrid {
            val n = cols * rows
            val wetRaw = FloatArray(n)
            val heatRaw = FloatArray(n)
            val rockRaw = FloatArray(n)
            val zRaw = FloatArray(n)
            val climate = FloatArray(n)
            val cover = FloatArray(n)
            var hasWater = false

            for (gy in 0 until rows) {
                for (gx in 0 until cols) {
                    val i = gy * cols + gx
                    val f = flags[i]
                    val isBridge = (f and FLAG_BRIDGE) != 0
                    val isWater = (f and FLAG_WATER) != 0 && !isBridge
                    val isLava = (f and FLAG_LAVA) != 0
                    val isCliff = (f and FLAG_CLIFF) != 0
                    if (isWater) {
                        hasWater = true
                        wetRaw[i] = 1f
                    }
                    if (isLava) heatRaw[i] = 1f
                    if (isCliff) rockRaw[i] = 1f

                    val macro = valueNoise(gx * 0.08f, gy * 0.08f, 17)
                    val detail = valueNoise(gx * 0.23f, gy * 0.23f, 53)
                    var cVal = 0.35f + 0.35f * macro
                    var vVal = if (isWater || isLava || isCliff) 0.1f else 0.55f + 0.35f * macro
                    if (sampleRgb != null && !isWater && !isLava) {
                        val rgb = sampleRgb[i]
                        val r = ((rgb ushr 16) and 0xFF) / 255f
                        val g = ((rgb ushr 8) and 0xFF) / 255f
                        val b = (rgb and 0xFF) / 255f
                        val luma = 0.24f * r + 0.65f * g + 0.11f * b
                        val snowHint = (luma - 0.58f) * 2.2f + (b - r) * 0.9f
                        val desertHint = (r - b) * 1.15f + (r - g) * 0.45f
                        val greenHint = (g - max(r, b)) * 2.5f
                        when {
                            snowHint > 0.32f -> cVal = 0.72f + (snowHint - 0.32f) * 0.45f
                            desertHint > 0.22f -> cVal = 0.12f + (0.35f - desertHint).coerceAtLeast(0f) * 0.5f
                        }
                        if (!isCliff) {
                            vVal = if (greenHint > 0.04f) {
                                (0.55f + greenHint * 0.7f).coerceIn(0.45f, 0.96f)
                            } else if (snowHint > 0.32f || desertHint > 0.22f) {
                                (vVal * 0.25f).coerceIn(0.05f, 0.3f)
                            } else {
                                vVal
                            }
                        }
                    }
                    climate[i] = cVal.coerceIn(0f, 1f)
                    cover[i] = vVal.coerceIn(0f, 1f)

                    zRaw[i] = when {
                        isBridge -> 0.5f
                        isWater -> 0f
                        isCliff -> 20f + 8f * detail
                        isLava -> -1.5f
                        else -> 1.5f + 3.5f * macro + 1.2f * detail
                    }
                }
            }

            val wet = boxBlur(wetRaw, cols, rows, passes = 2)
            val heat = boxBlur(heatRaw, cols, rows, passes = 1)
            val rock = boxBlur(rockRaw, cols, rows, passes = 1)
            val z = boxBlur(zRaw, cols, rows, passes = 1)

            // Keep open water surface flat at z = 0 so scene.vert wave displacement sits cleanly at sea level
            for (i in 0 until n) {
                if ((flags[i] and FLAG_WATER) != 0 && (flags[i] and FLAG_BRIDGE) == 0 && wet[i] > 0.72f) {
                    z[i] = 0f
                }
            }

            val ao = FloatArray(n) { 1f }
            for (gy in 0 until rows) {
                for (gx in 0 until cols) {
                    val i = gy * cols + gx
                    val avg = (
                        z[gy * cols + (gx - 1).coerceAtLeast(0)] +
                            z[gy * cols + (gx + 1).coerceAtMost(cols - 1)] +
                            z[(gy - 1).coerceAtLeast(0) * cols + gx] +
                            z[(gy + 1).coerceAtMost(rows - 1) * cols + gx]
                        ) * 0.25f
                    val cavity = (avg - z[i]).coerceIn(-4f, 6f)
                    ao[i] = (1f - cavity * 0.055f).coerceIn(0.62f, 1.0f)
                }
            }

            return TerrainGrid(cols, rows, dx, dy, z, wet, heat, rock, ao, climate, cover, hasWater)
        }

        private fun boxBlur(src: FloatArray, cols: Int, rows: Int, passes: Int): FloatArray {
            var cur = src.copyOf()
            var next = FloatArray(src.size)
            repeat(passes) {
                for (y in 0 until rows) {
                    for (x in 0 until cols) {
                        var sum = 0f
                        var count = 0
                        for (oy in -1..1) {
                            val sy = (y + oy).coerceIn(0, rows - 1)
                            for (ox in -1..1) {
                                val sx = (x + ox).coerceIn(0, cols - 1)
                                sum += cur[sy * cols + sx]
                                count++
                            }
                        }
                        next[y * cols + x] = sum / count
                    }
                }
                val tmp = cur
                cur = next
                next = tmp
            }
            return cur
        }

        private fun valueNoise(x: Float, y: Float, seed: Int): Float {
            val ix = floor(x).toInt()
            val iy = floor(y).toInt()
            val fx = x - ix
            val fy = y - iy
            val sx = fx * fx * (3f - 2f * fx)
            val sy = fy * fy * (3f - 2f * fy)
            val n00 = hash01(ix, iy, seed)
            val n10 = hash01(ix + 1, iy, seed)
            val n01 = hash01(ix, iy + 1, seed)
            val n11 = hash01(ix + 1, iy + 1, seed)
            val a = n00 + (n10 - n00) * sx
            val b = n01 + (n11 - n01) * sx
            return a + (b - a) * sy
        }

        private fun hash01(x: Int, y: Int, seed: Int): Float {
            var h = x * 374761393 + y * 668265263 + seed * 1442695041
            h = (h xor (h ushr 13)) * 1274126177
            h = h xor (h ushr 16)
            return (h and 0xFFFF).toFloat() / 65535f
        }
    }
}

/**
 * Manages frustum-culled, indexed chunk VBOs for the active RWX `TileMap`.
 * Rebuilds lazily whenever `tileMap` changes.
 */
class Rw3dLandscape {
    private var cachedMapRef: TileMap? = null
    private var chunks: List<TerrainChunk> = emptyList()
    var grid: TerrainGrid? = null
        private set
    var mapBake: MapTextureBake? = null
        private set
    var mapBakeRevision: Int = 0
        private set

    val hasWater: Boolean get() = grid?.hasWater == true
    val worldWidth: Float get() = grid?.worldWidth ?: 2000f
    val worldHeight: Float get() = grid?.worldHeight ?: 2000f

    fun sync(tileMap: TileMap?) {
        if (tileMap === cachedMapRef) return
        dispose()
        cachedMapRef = tileMap
        if (tileMap != null) {
            val baked = runCatching { bakeMapTextures(tileMap) }.getOrNull()
            mapBake = baked
            mapBakeRevision++
            val built = TerrainGrid.fromTileMap(tileMap, baked)
            grid = built
            chunks = built.buildChunks(TerrainGrid.DEFAULT_CHUNK_TILES).map { data ->
                TerrainChunk(
                    minX = data.minX,
                    minY = data.minY,
                    maxX = data.maxX,
                    maxY = data.maxY,
                    hasWater = data.hasWater,
                    hasCliff = data.hasCliff,
                    gpu = Rw3dGpuMesh.fromIndexed(data.positions, data.normals, data.colors, data.props, data.indices),
                )
            }
        } else {
            mapBake = null
            mapBakeRevision++
        }
    }

    fun elevationAt(worldX: Float, worldY: Float): Float =
        grid?.elevationAt(worldX, worldY) ?: 0f

    fun hasVisibleWater(minX: Float, minY: Float, maxX: Float, maxY: Float): Boolean {
        for (i in chunks.indices) {
            val chunk = chunks[i]
            if (!chunk.hasWater) continue
            if (chunk.maxX < minX || chunk.minX > maxX || chunk.maxY < minY || chunk.minY > maxY) continue
            return true
        }
        return false
    }

    fun drawVisible(
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        mode: LandscapePassMode,
    ) {
        if (chunks.isEmpty()) {
            if (mode == LandscapePassMode.GROUND) drawFallbackPlane()
            return
        }
        val shadowOnly = mode == LandscapePassMode.SHADOW_CLIFFS
        if (shadowOnly) {
            Rw3dGpuMesh.beginShadowBatch()
        } else {
            Rw3dGpuMesh.beginCompactBatch()
        }
        try {
            for (i in chunks.indices) {
                val chunk = chunks[i]
                if (chunk.maxX < minX || chunk.minX > maxX || chunk.maxY < minY || chunk.minY > maxY) continue
                if (mode == LandscapePassMode.SEABED && !chunk.hasWater) continue
                if (shadowOnly && !chunk.hasCliff) continue
                if (shadowOnly) {
                    chunk.gpu.drawPositionOnlyInBatch()
                } else {
                    chunk.gpu.drawInCompactBatch()
                }
            }
        } finally {
            if (shadowOnly) {
                Rw3dGpuMesh.endShadowBatch()
            } else {
                Rw3dGpuMesh.endCompactBatch()
            }
        }
    }

    fun draw(useShaderColors: Boolean = true) {
        if (chunks.isEmpty()) {
            drawFallbackPlane()
            return
        }
        if (!useShaderColors) {
            GL11.glColor3f(0.18f, 0.25f, 0.22f)
        }
        drawVisible(
            Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY,
            Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
            LandscapePassMode.GROUND,
        )
    }

    private fun drawFallbackPlane() {
        GL11.glColor3f(0.13f, 0.19f, 0.22f)
        GL11.glBegin(GL11.GL_QUADS)
        GL11.glVertex3f(0f, 0f, -0.5f)
        GL11.glVertex3f(2000f, 0f, -0.5f)
        GL11.glVertex3f(2000f, 2000f, -0.5f)
        GL11.glVertex3f(0f, 2000f, -0.5f)
        GL11.glEnd()
    }

    fun dispose() {
        chunks.forEach { it.gpu.dispose() }
        chunks = emptyList()
        grid = null
        mapBake = null
        cachedMapRef = null
    }

    companion object {
        /**
         * Bakes RWX `groundLayer` into `fieldRgb` and composites detail/overlay layers into
         * `overlayRgb` for `ground.frag`'s `over - raw` blend. Rows are written bottom-up so
         * `worldY = 0` sits at `v = 1.0` matching `mapInk()` (`vec2(uv.x, 1. - uv.y)`).
         */
        fun bakeMapTextures(tileMap: TileMap, maxDim: Int = 1024): MapTextureBake? {
            val tw = tileMap.tileCountX
            val th = tileMap.tileCountY
            val ground = tileMap.groundLayer ?: return null
            if (tw <= 0 || th <= 0) return null

            val pxPerTile = min(8, max(2, maxDim / max(tw, th)))
            val texW = (tw * pxPerTile).coerceIn(16, maxDim)
            val texH = (th * pxPerTile).coerceIn(16, maxDim)
            val fieldRgb = ByteArray(texW * texH * 3)
            val pixelCache = HashMap<Tileset, TilesetPixels?>()
            val rect = Rect()
            var anyReadablePixel = false

            fun getPixels(ts: Tileset?): TilesetPixels? {
                if (ts == null) return null
                if (pixelCache.containsKey(ts)) return pixelCache[ts]
                val tex = ts.tilesetBitmap
                val loaded = if (tex != null && tex.m() > 0 && tex.l() > 0) {
                    val arr = runCatching { tex.argbPixelsCopy }.getOrNull()
                    if (arr != null && arr.size >= tex.m() * tex.l()) {
                        TilesetPixels(tex.m(), tex.l(), arr)
                    } else null
                } else null
                pixelCache[ts] = loaded
                return loaded
            }

            fun blitLayer(layer: MapLayer, out: ByteArray, blendAlpha: Boolean) {
                val lw = min(tw, layer.widthTiles)
                val lh = min(th, layer.heightTiles)
                for (ty in 0 until lh) {
                    val dy0 = ty * texH / th
                    val dy1 = ((ty + 1) * texH / th).coerceAtLeast(dy0 + 1).coerceAtMost(texH)
                    for (tx in 0 until lw) {
                        val tile = layer.getTileAt(tx, ty) ?: continue
                        val ts = tile.tileset ?: continue
                        val px = getPixels(ts) ?: continue
                        ts.computeTileRect(tile.tilesetLocalIndex, rect)
                        val srcW = (rect.c - rect.a).coerceAtLeast(1)
                        val srcH = (rect.d - rect.b).coerceAtLeast(1)
                        val dx0 = tx * texW / tw
                        val dx1 = ((tx + 1) * texW / tw).coerceAtLeast(dx0 + 1).coerceAtMost(texW)
                        val spanX = (dx1 - dx0).coerceAtLeast(1)
                        val spanY = (dy1 - dy0).coerceAtLeast(1)
                        anyReadablePixel = true

                        for (dy in dy0 until dy1) {
                            val sy = (rect.b + (dy - dy0) * srcH / spanY).coerceIn(0, px.height - 1)
                            val destRow = texH - 1 - dy
                            val rowBase = destRow * texW
                            val srcRowBase = sy * px.width
                            for (dx in dx0 until dx1) {
                                val sx = (rect.a + (dx - dx0) * srcW / spanX).coerceIn(0, px.width - 1)
                                val argb = px.argb[srcRowBase + sx]
                                val a = (argb ushr 24) and 0xFF
                                val o = (rowBase + dx) * 3
                                val sr = (argb ushr 16) and 0xFF
                                val sg = (argb ushr 8) and 0xFF
                                val sb = argb and 0xFF
                                if (!blendAlpha || a >= 254) {
                                    out[o] = sr.toByte()
                                    out[o + 1] = sg.toByte()
                                    out[o + 2] = sb.toByte()
                                } else if (a > 2) {
                                    val invA = 255 - a
                                    val dr = out[o].toInt() and 0xFF
                                    val dg = out[o + 1].toInt() and 0xFF
                                    val db = out[o + 2].toInt() and 0xFF
                                    out[o] = ((sr * a + dr * invA) / 255).toByte()
                                    out[o + 1] = ((sg * a + dg * invA) / 255).toByte()
                                    out[o + 2] = ((sb * a + db * invA) / 255).toByte()
                                }
                            }
                        }
                    }
                }
            }

            blitLayer(ground, fieldRgb, blendAlpha = false)
            if (!anyReadablePixel) return null

            val overlayRgb = fieldRgb.copyOf()
            tileMap.groundDetailsLayer?.let { blitLayer(it, overlayRgb, blendAlpha = true) }
            tileMap.groundDetails2Layer?.let { blitLayer(it, overlayRgb, blendAlpha = true) }
            tileMap.groundOverlayLayer?.let { blitLayer(it, overlayRgb, blendAlpha = true) }
            return MapTextureBake(texW, texH, fieldRgb, overlayRgb)
        }
    }
}
