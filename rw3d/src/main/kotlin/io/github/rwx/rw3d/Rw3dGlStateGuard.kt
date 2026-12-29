package io.github.rwx.rw3d

import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL15
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL30

/**
 * Isolates OpenGL state mutations made by the 3D renderer so RWX's Slick 2D pipeline
 * and Compose overlay (`SlickUiOverlay`) always see untouched GL state.
 * Uses pre-allocated direct buffers to avoid per-frame native allocations.
 */
object Rw3dGlStateGuard {
    private val viewportBuf = BufferUtils.createIntBuffer(4)
    private val polygonModeBuf = BufferUtils.createIntBuffer(2)
    private val clearColorBuf = BufferUtils.createFloatBuffer(4)

    /** Physical framebuffer viewport `[x, y, w, h]` captured at the start of [withIsolatedState]. */
    val lastViewport: IntArray = IntArray(4)

    /** Draw framebuffer binding captured at the start of [withIsolatedState]. */
    var lastDrawFbo: Int = 0
        private set

    fun withIsolatedState(block: () -> Unit) {
        viewportBuf.clear()
        polygonModeBuf.clear()
        clearColorBuf.clear()

        val prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM)
        val prevActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
        val prevClientActiveTex = GL11.glGetInteger(GL13.GL_CLIENT_ACTIVE_TEXTURE)
        val prevArrayBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING)
        val prevElementBuffer = GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING)
        val prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
        val prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)
        val prevMatrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE)
        val prevDepthFunc = GL11.glGetInteger(GL11.GL_DEPTH_FUNC)
        val prevDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK)

        val prevDepthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST)
        val prevCullFace = GL11.glIsEnabled(GL11.GL_CULL_FACE)
        val prevBlend = GL11.glIsEnabled(GL11.GL_BLEND)
        val prevTexture2D = GL11.glIsEnabled(GL11.GL_TEXTURE_2D)
        val prevLighting = GL11.glIsEnabled(GL11.GL_LIGHTING)
        val prevScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)

        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewportBuf)
        GL11.glGetIntegerv(GL11.GL_POLYGON_MODE, polygonModeBuf)
        GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clearColorBuf)

        lastViewport[0] = viewportBuf.get(0)
        lastViewport[1] = viewportBuf.get(1)
        lastViewport[2] = viewportBuf.get(2)
        lastViewport[3] = viewportBuf.get(3)
        lastDrawFbo = prevDrawFbo

        GL11.glMatrixMode(GL11.GL_PROJECTION)
        GL11.glPushMatrix()
        GL11.glMatrixMode(GL11.GL_MODELVIEW)
        GL11.glPushMatrix()

        try {
            block()
        } finally {
            GL11.glMatrixMode(GL11.GL_MODELVIEW)
            GL11.glPopMatrix()
            GL11.glMatrixMode(GL11.GL_PROJECTION)
            GL11.glPopMatrix()
            GL11.glMatrixMode(prevMatrixMode)

            GL11.glViewport(lastViewport[0], lastViewport[1], lastViewport[2], lastViewport[3])
            GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, polygonModeBuf.get(0))
            GL11.glClearColor(clearColorBuf.get(0), clearColorBuf.get(1), clearColorBuf.get(2), clearColorBuf.get(3))

            GL11.glDepthFunc(prevDepthFunc)
            GL11.glDepthMask(prevDepthMask)
            setEnabled(GL11.GL_DEPTH_TEST, prevDepthTest)
            setEnabled(GL11.GL_CULL_FACE, prevCullFace)
            setEnabled(GL11.GL_BLEND, prevBlend)
            setEnabled(GL11.GL_TEXTURE_2D, prevTexture2D)
            setEnabled(GL11.GL_LIGHTING, prevLighting)
            setEnabled(GL11.GL_SCISSOR_TEST, prevScissor)

            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, prevElementBuffer)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArrayBuffer)
            GL13.glClientActiveTexture(prevClientActiveTex)
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo)
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo)
            GL13.glActiveTexture(prevActiveTexture)
            GL20.glUseProgram(prevProgram)
        }
    }

    private fun setEnabled(cap: Int, enabled: Boolean) {
        if (enabled) GL11.glEnable(cap) else GL11.glDisable(cap)
    }
}
