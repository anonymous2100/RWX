package io.github.rwx.rw3d

import org.lwjgl.BufferUtils
import org.lwjgl.opengl.ARBDrawInstanced
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL15

/**
 * Interleaved OpenGL VBO (+ optional IBO) backing:
 * - **Compact indexed meshes** (12 floats = 48 bytes/vertex + `uint16`/`uint32` IBO) for
 *   chunked terrain and authentic `RWM3` units, where `scene.vert` derives `local = gl_Vertex.xyz`.
 * - **Relief indexed meshes** (15 floats = 60 bytes/vertex + IBO) for Mod 2D->3D extruded
 *   sprites carrying `sourceUV` (`GL_TEXTURE1`) into `unitAtlas`.
 * - **Full non-indexed meshes** (20 floats = 80 bytes/vertex) for procedural meshes using `plateUV`.
 */
class Rw3dGpuMesh private constructor(
    val vertexCount: Int,
    private var vboId: Int,
    private var iboId: Int,
    val indexCount: Int,
    private val indexType: Int,
    private val isCompact: Boolean,
    private val hasSourceUv: Boolean = false,
) {
    /** Builds a full 80-byte non-indexed VBO from a [MeshData]. */
    constructor(data: MeshData) : this(
        vertexCount = data.vertexCount,
        vboId = uploadFullVbo(data),
        iboId = 0,
        indexCount = 0,
        indexType = 0,
        isCompact = false,
    )

    /** Draws this mesh standalone (handles compact indexed, relief indexed with sourceUV, and full non-indexed). */
    fun draw() {
        if (vboId == 0 || vertexCount == 0) return
        if (hasSourceUv) {
            if (iboId == 0 || indexCount == 0) return
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId)
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, iboId)
            GL11.glEnableClientState(GL11.GL_VERTEX_ARRAY)
            GL11.glEnableClientState(GL11.GL_NORMAL_ARRAY)
            GL11.glEnableClientState(GL11.GL_COLOR_ARRAY)
            GL11.glVertexPointer(3, GL11.GL_FLOAT, RELIEF_STRIDE_BYTES, 0L)
            GL11.glNormalPointer(GL11.GL_FLOAT, RELIEF_STRIDE_BYTES, 12L)
            GL11.glColorPointer(3, GL11.GL_FLOAT, RELIEF_STRIDE_BYTES, 24L)

            GL13.glMultiTexCoord4f(GL13.GL_TEXTURE2, 0f, 0f, 0f, 0f)
            GL13.glMultiTexCoord4f(GL13.GL_TEXTURE3, 0f, 0f, 0f, 0f)
            GL13.glClientActiveTexture(GL13.GL_TEXTURE0)
            GL11.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY)
            GL11.glTexCoordPointer(3, GL11.GL_FLOAT, RELIEF_STRIDE_BYTES, 36L)
            GL13.glClientActiveTexture(GL13.GL_TEXTURE1)
            GL11.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY)
            GL11.glTexCoordPointer(3, GL11.GL_FLOAT, RELIEF_STRIDE_BYTES, 48L)

            GL11.glDrawElements(GL11.GL_TRIANGLES, indexCount, indexType, 0L)

            GL13.glClientActiveTexture(GL13.GL_TEXTURE1)
            GL11.glDisableClientState(GL11.GL_TEXTURE_COORD_ARRAY)
            GL13.glClientActiveTexture(GL13.GL_TEXTURE0)
            GL11.glDisableClientState(GL11.GL_TEXTURE_COORD_ARRAY)
            GL11.glDisableClientState(GL11.GL_COLOR_ARRAY)
            GL11.glDisableClientState(GL11.GL_NORMAL_ARRAY)
            GL11.glDisableClientState(GL11.GL_VERTEX_ARRAY)
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0)
            return
        }
        if (isCompact) {
            beginCompactBatch()
            try {
                drawInCompactBatch()
            } finally {
                endCompactBatch()
            }
            return
        }
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId)

        GL11.glEnableClientState(GL11.GL_VERTEX_ARRAY)
        GL11.glEnableClientState(GL11.GL_NORMAL_ARRAY)
        GL11.glEnableClientState(GL11.GL_COLOR_ARRAY)
        GL11.glVertexPointer(3, GL11.GL_FLOAT, FULL_STRIDE_BYTES, 0L)
        GL11.glNormalPointer(GL11.GL_FLOAT, FULL_STRIDE_BYTES, 12L)
        GL11.glColorPointer(3, GL11.GL_FLOAT, FULL_STRIDE_BYTES, 24L)

        GL13.glClientActiveTexture(GL13.GL_TEXTURE0)
        GL11.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY)
        GL11.glTexCoordPointer(3, GL11.GL_FLOAT, FULL_STRIDE_BYTES, 36L)

        GL13.glClientActiveTexture(GL13.GL_TEXTURE2)
        GL11.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY)
        GL11.glTexCoordPointer(4, GL11.GL_FLOAT, FULL_STRIDE_BYTES, 48L)

        GL13.glClientActiveTexture(GL13.GL_TEXTURE3)
        GL11.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY)
        GL11.glTexCoordPointer(4, GL11.GL_FLOAT, FULL_STRIDE_BYTES, 64L)

        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, vertexCount)

        GL13.glClientActiveTexture(GL13.GL_TEXTURE3)
        GL11.glDisableClientState(GL11.GL_TEXTURE_COORD_ARRAY)
        GL13.glClientActiveTexture(GL13.GL_TEXTURE2)
        GL11.glDisableClientState(GL11.GL_TEXTURE_COORD_ARRAY)
        GL13.glClientActiveTexture(GL13.GL_TEXTURE0)
        GL11.glDisableClientState(GL11.GL_TEXTURE_COORD_ARRAY)

        GL11.glDisableClientState(GL11.GL_COLOR_ARRAY)
        GL11.glDisableClientState(GL11.GL_NORMAL_ARRAY)
        GL11.glDisableClientState(GL11.GL_VERTEX_ARRAY)
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0)
    }

    /** Fast draw inside [beginCompactBatch] .. [endCompactBatch], skipping redundant buffer rebinds. */
    fun drawInCompactBatch() {
        if (vboId == 0 || iboId == 0 || indexCount == 0) return
        if (vboId != batchBoundVbo || iboId != batchBoundIbo) {
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId)
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, iboId)
            GL11.glVertexPointer(3, GL11.GL_FLOAT, COMPACT_STRIDE_BYTES, 0L)
            GL11.glNormalPointer(GL11.GL_FLOAT, COMPACT_STRIDE_BYTES, 12L)
            GL11.glColorPointer(3, GL11.GL_FLOAT, COMPACT_STRIDE_BYTES, 24L)
            GL11.glTexCoordPointer(3, GL11.GL_FLOAT, COMPACT_STRIDE_BYTES, 36L)
            batchBoundVbo = vboId
            batchBoundIbo = iboId
        }
        GL11.glDrawElements(GL11.GL_TRIANGLES, indexCount, indexType, 0L)
    }

    /** Instanced draw inside [beginCompactBatch] .. [endCompactBatch] for `fleet.vert`. */
    fun drawInstancedInCompactBatch(instanceCount: Int) {
        if (vboId == 0 || iboId == 0 || indexCount == 0 || instanceCount <= 0) return
        if (vboId != batchBoundVbo || iboId != batchBoundIbo) {
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId)
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, iboId)
            GL11.glVertexPointer(3, GL11.GL_FLOAT, COMPACT_STRIDE_BYTES, 0L)
            GL11.glNormalPointer(GL11.GL_FLOAT, COMPACT_STRIDE_BYTES, 12L)
            GL11.glColorPointer(3, GL11.GL_FLOAT, COMPACT_STRIDE_BYTES, 24L)
            GL11.glTexCoordPointer(3, GL11.GL_FLOAT, COMPACT_STRIDE_BYTES, 36L)
            batchBoundVbo = vboId
            batchBoundIbo = iboId
        }
        ARBDrawInstanced.glDrawElementsInstancedARB(GL11.GL_TRIANGLES, indexCount, indexType, 0L, instanceCount)
    }

    /** Instanced position-only draw inside [beginShadowBatch] .. [endShadowBatch] for `shadowFleetProgram`. */
    fun drawInstancedPositionOnlyInBatch(instanceCount: Int) {
        if (vboId == 0 || iboId == 0 || indexCount == 0 || instanceCount <= 0) return
        if (vboId != batchBoundVbo || iboId != batchBoundIbo) {
            val stride = when {
                hasSourceUv -> RELIEF_STRIDE_BYTES
                isCompact -> COMPACT_STRIDE_BYTES
                else -> FULL_STRIDE_BYTES
            }
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId)
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, iboId)
            GL11.glVertexPointer(3, GL11.GL_FLOAT, stride, 0L)
            batchBoundVbo = vboId
            batchBoundIbo = iboId
        }
        ARBDrawInstanced.glDrawElementsInstancedARB(GL11.GL_TRIANGLES, indexCount, indexType, 0L, instanceCount)
    }

    /** Position-only draw inside [beginShadowBatch] .. [endShadowBatch] for the shadow depth pass. */
    fun drawPositionOnlyInBatch() {
        if (vboId == 0 || vertexCount == 0) return
        val targetIbo = if (iboId != 0 && indexCount > 0) iboId else 0
        if (vboId != batchBoundVbo || targetIbo != batchBoundIbo) {
            val stride = when {
                hasSourceUv -> RELIEF_STRIDE_BYTES
                isCompact -> COMPACT_STRIDE_BYTES
                else -> FULL_STRIDE_BYTES
            }
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId)
            GL11.glVertexPointer(3, GL11.GL_FLOAT, stride, 0L)
            if (targetIbo != 0) {
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, targetIbo)
            }
            batchBoundVbo = vboId
            batchBoundIbo = targetIbo
        }
        if (targetIbo != 0) {
            GL11.glDrawElements(GL11.GL_TRIANGLES, indexCount, indexType, 0L)
        } else {
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, vertexCount)
        }
    }

    fun dispose() {
        if (vboId != 0) {
            GL15.glDeleteBuffers(vboId)
            vboId = 0
        }
        if (iboId != 0) {
            GL15.glDeleteBuffers(iboId)
            iboId = 0
        }
    }

    companion object {
        const val FULL_FLOATS_PER_VERTEX = 20
        const val FULL_STRIDE_BYTES = FULL_FLOATS_PER_VERTEX * 4
        const val RELIEF_FLOATS_PER_VERTEX = 15
        const val RELIEF_STRIDE_BYTES = RELIEF_FLOATS_PER_VERTEX * 4
        const val COMPACT_FLOATS_PER_VERTEX = 12
        const val COMPACT_STRIDE_BYTES = COMPACT_FLOATS_PER_VERTEX * 4

        private var batchBoundVbo = -1
        private var batchBoundIbo = -1

        /** Uploads a 60-byte interleaved VBO carrying `sourceUV` (`GL_TEXTURE1`) + indexed IBO. */
        fun fromIndexedWithSourceUv(
            positions: FloatArray,
            normals: FloatArray,
            colors: FloatArray,
            props: FloatArray,
            sourceUv: FloatArray,
            indices: IntArray,
        ): Rw3dGpuMesh {
            val vc = positions.size / 3
            val ic = indices.size
            if (vc == 0 || ic == 0) {
                return Rw3dGpuMesh(0, 0, 0, 0, 0, isCompact = false, hasSourceUv = true)
            }
            val vBuf = BufferUtils.createFloatBuffer(vc * RELIEF_FLOATS_PER_VERTEX)
            for (v in 0 until vc) {
                val i3 = v * 3
                vBuf.put(positions[i3]).put(positions[i3 + 1]).put(positions[i3 + 2])
                vBuf.put(normals[i3]).put(normals[i3 + 1]).put(normals[i3 + 2])
                vBuf.put(colors[i3]).put(colors[i3 + 1]).put(colors[i3 + 2])
                vBuf.put(props[i3]).put(props[i3 + 1]).put(props[i3 + 2])
                vBuf.put(sourceUv[i3]).put(sourceUv[i3 + 1]).put(sourceUv[i3 + 2])
            }
            vBuf.flip()

            val vbo = GL15.glGenBuffers()
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo)
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, vBuf, GL15.GL_STATIC_DRAW)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0)

            val ibo = GL15.glGenBuffers()
            val indexType: Int
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ibo)
            if (vc <= 65535) {
                indexType = GL11.GL_UNSIGNED_SHORT
                val sBuf = BufferUtils.createShortBuffer(ic)
                for (i in 0 until ic) sBuf.put(indices[i].toShort())
                sBuf.flip()
                GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, sBuf, GL15.GL_STATIC_DRAW)
            } else {
                indexType = GL11.GL_UNSIGNED_INT
                val iBuf = BufferUtils.createIntBuffer(ic)
                iBuf.put(indices).flip()
                GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, iBuf, GL15.GL_STATIC_DRAW)
            }
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0)

            return Rw3dGpuMesh(vc, vbo, ibo, ic, indexType, isCompact = false, hasSourceUv = true)
        }

        /** Uploads a compact 48-byte interleaved VBO + indexed `uint16`/`uint32` IBO. */
        fun fromIndexed(
            positions: FloatArray,
            normals: FloatArray,
            colors: FloatArray,
            props: FloatArray,
            indices: IntArray,
        ): Rw3dGpuMesh {
            val vc = positions.size / 3
            val ic = indices.size
            if (vc == 0 || ic == 0) {
                return Rw3dGpuMesh(0, 0, 0, 0, 0, isCompact = true)
            }
            val vBuf = BufferUtils.createFloatBuffer(vc * COMPACT_FLOATS_PER_VERTEX)
            for (v in 0 until vc) {
                val i3 = v * 3
                vBuf.put(positions[i3]).put(positions[i3 + 1]).put(positions[i3 + 2])
                vBuf.put(normals[i3]).put(normals[i3 + 1]).put(normals[i3 + 2])
                vBuf.put(colors[i3]).put(colors[i3 + 1]).put(colors[i3 + 2])
                vBuf.put(props[i3]).put(props[i3 + 1]).put(props[i3 + 2])
            }
            vBuf.flip()

            val vbo = GL15.glGenBuffers()
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo)
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, vBuf, GL15.GL_STATIC_DRAW)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0)

            val ibo = GL15.glGenBuffers()
            val indexType: Int
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ibo)
            if (vc <= 65535) {
                indexType = GL11.GL_UNSIGNED_SHORT
                val sBuf = BufferUtils.createShortBuffer(ic)
                for (i in 0 until ic) sBuf.put(indices[i].toShort())
                sBuf.flip()
                GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, sBuf, GL15.GL_STATIC_DRAW)
            } else {
                indexType = GL11.GL_UNSIGNED_INT
                val iBuf = BufferUtils.createIntBuffer(ic)
                iBuf.put(indices).flip()
                GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, iBuf, GL15.GL_STATIC_DRAW)
            }
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0)

            return Rw3dGpuMesh(vc, vbo, ibo, ic, indexType, isCompact = true)
        }

        private fun uploadFullVbo(data: MeshData): Int {
            val vc = data.vertexCount
            if (vc == 0) return 0
            val buf = BufferUtils.createFloatBuffer(vc * FULL_FLOATS_PER_VERTEX)
            val p = data.positions
            val n = data.normals
            val c = data.colors
            val pr = data.props
            val pl = data.plateUv
            val lp = data.localPos
            for (v in 0 until vc) {
                val i3 = v * 3
                val i4 = v * 4
                buf.put(p[i3]).put(p[i3 + 1]).put(p[i3 + 2])
                buf.put(n[i3]).put(n[i3 + 1]).put(n[i3 + 2])
                buf.put(c[i3]).put(c[i3 + 1]).put(c[i3 + 2])
                buf.put(pr[i3]).put(pr[i3 + 1]).put(pr[i3 + 2])
                buf.put(pl[i4]).put(pl[i4 + 1]).put(pl[i4 + 2]).put(pl[i4 + 3])
                buf.put(lp[i3]).put(lp[i3 + 1]).put(lp[i3 + 2]).put(-1.0f)
            }
            buf.flip()
            val vboId = GL15.glGenBuffers()
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId)
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buf, GL15.GL_STATIC_DRAW)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0)
            return vboId
        }

        fun beginCompactBatch() {
            batchBoundVbo = -1
            batchBoundIbo = -1
            GL11.glEnableClientState(GL11.GL_VERTEX_ARRAY)
            GL11.glEnableClientState(GL11.GL_NORMAL_ARRAY)
            GL11.glEnableClientState(GL11.GL_COLOR_ARRAY)
            GL13.glMultiTexCoord3f(GL13.GL_TEXTURE1, 0f, 0f, 0f)
            GL13.glMultiTexCoord4f(GL13.GL_TEXTURE2, 0f, 0f, 0f, 0f)
            GL13.glMultiTexCoord4f(GL13.GL_TEXTURE3, 0f, 0f, 0f, 0f)
            GL13.glClientActiveTexture(GL13.GL_TEXTURE0)
            GL11.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY)
        }

        fun endCompactBatch() {
            batchBoundVbo = -1
            batchBoundIbo = -1
            GL13.glClientActiveTexture(GL13.GL_TEXTURE0)
            GL11.glDisableClientState(GL11.GL_TEXTURE_COORD_ARRAY)
            GL11.glDisableClientState(GL11.GL_COLOR_ARRAY)
            GL11.glDisableClientState(GL11.GL_NORMAL_ARRAY)
            GL11.glDisableClientState(GL11.GL_VERTEX_ARRAY)
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0)
        }

        fun beginShadowBatch() {
            batchBoundVbo = -1
            batchBoundIbo = -1
            GL11.glEnableClientState(GL11.GL_VERTEX_ARRAY)
        }

        fun endShadowBatch() {
            batchBoundVbo = -1
            batchBoundIbo = -1
            GL11.glDisableClientState(GL11.GL_VERTEX_ARRAY)
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0)
        }
    }
}
