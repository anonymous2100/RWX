package io.github.rwx.rw3d

import com.corrodinggames.rts.game.map.TileMap
import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL12
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL14
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL30
import org.slf4j.LoggerFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Port of RW3D-1.4.7's `Lighting` GLSL 1.20 shader, directional shadow map, fog-of-war
 * (`sightMap`), and dynamic flash light (`flashPosition[6]`) pipeline.
 */
class Rw3dLighting {
    private val logger = LoggerFactory.getLogger(Rw3dLighting::class.java)

    private var attempted = false
    var isAvailable: Boolean = false
        private set
    val supportsInstancedFleet: Boolean
        get() = isAvailable && fleetProgram != 0 && GL.getCapabilities().GL_ARB_draw_instanced
    val supportsShadowInstancing: Boolean
        get() = isAvailable && shadowFleetProgram != 0 && GL.getCapabilities().GL_ARB_draw_instanced

    private var groundProgram = 0
    private var seabedProgram = 0
    private var hullProgram = 0
    private var solidHullProgram = 0
    private var fleetProgram = 0
    private var shadowFleetProgram = 0
    private var ghostProgram = 0
    private var columnProgram = 0
    private var postProgram = 0
    private var activeProgram = 0

    private var strataTex = 0
    private var bedTex = 0
    private var noiseTex = 0
    private var grainTex = 0
    private var fieldTex = 0
    private var mapFieldTex = 0
    private var mapOverlayTex = 0
    private var uploadedMapRevision = -1
    private var blankTex = 0
    private var shadowTex = 0
    private var shadowFbo = 0
    private var activeShadowRes = 0

    private var sceneFbo = 0
    private var sceneColorTex = 0
    private var sceneDepthTex = 0
    private var sceneW = 0
    private var sceneH = 0

    private var sightTex = 0
    private var sightW = 0
    private var sightH = 0
    private var sightBuffer: ByteBuffer? = null
    private var sightPrevBytes: ByteArray? = null
    private var fogReady = false
    private var fogWorldW = 1f
    private var fogWorldH = 1f
    private var lastFogUploadMs = -1000L
    private var lastFogMapRef: TileMap? = null

    private var shadowX0 = 0f
    private var shadowY0 = 0f
    private var shadowSpan = 1600f
    var shadowBoundsMinX: Float = Float.NEGATIVE_INFINITY
        private set
    var shadowBoundsMinY: Float = Float.NEGATIVE_INFINITY
        private set
    var shadowBoundsMaxX: Float = Float.POSITIVE_INFINITY
        private set
    var shadowBoundsMaxY: Float = Float.POSITIVE_INFINITY
        private set

    private val shearBuf: FloatBuffer =
        ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val shearMatrix = FloatArray(16)

    private var lastTeamRgb = -1
    private var lastPaintRgb = -1
    private var lastFinishKind = Float.NaN
    private var lastFinishHue = Float.NaN
    private var lastFinishSoil = Float.NaN
    private var lastWrecked = false
    private var lastCoatAmount = -1f
    private var lastCoatPulse = -1f

    private val uniformCache = HashMap<Int, HashMap<String, Int>>()

    fun ensureInitialized() {
        if (attempted) return
        attempted = true
        val caps = GL.getCapabilities()
        if (!caps.OpenGL20) {
            logger.warn("OpenGL 2.0 unavailable; RW3D shaders disabled")
            return
        }
        runCatching {
            groundProgram = compileProgram("ground")
            seabedProgram = compileProgram("seabed")
            hullProgram = compileProgram("hull")
            solidHullProgram = runCatching { compileProgram("solidHull") }
                .onFailure { logger.warn("Optional solidHull shader unavailable: {}", it.message) }
                .getOrDefault(0)
            fleetProgram = runCatching { compileProgram("fleet") }
                .onFailure { logger.warn("Optional fleet instanced shader unavailable: {}", it.message) }
                .getOrDefault(0)
            shadowFleetProgram = if (caps.GL_ARB_draw_instanced) {
                runCatching { compileProgram("shadowFleet") }
                    .onFailure { logger.warn("Optional shadowFleet shader unavailable: {}", it.message) }
                    .getOrDefault(0)
            } else {
                0
            }
            ghostProgram = runCatching { compileProgram("ghost") }
                .onFailure { logger.warn("Optional ghost blueprint shader unavailable: {}", it.message) }
                .getOrDefault(0)
            columnProgram = runCatching { compileProgram("column") }
                .onFailure { logger.warn("Optional atomic column shader unavailable: {}", it.message) }
                .getOrDefault(0)
            postProgram = runCatching { compileProgram("post") }.getOrDefault(0)

            strataTex = uploadRgbaTexture(Rw3dAssetLoader.loadMaterialBytes("strata.bin"), 1024, 1024, mipmap = caps.OpenGL30)
            bedTex = uploadRgbaTexture(Rw3dAssetLoader.loadMaterialBytes("bed.bin"), 1024, 1024, mipmap = caps.OpenGL30)
            noiseTex = uploadRgbTexture(generateSurfaceNoise(NOISE_SIZE), NOISE_SIZE, NOISE_SIZE, mipmap = caps.OpenGL30)
            grainTex = uploadRgbTexture(generateColumnGrain(GRAIN_SIZE), GRAIN_SIZE, GRAIN_SIZE, mipmap = false)
            fieldTex = uploadRgbTexture(byteArrayOf(212.toByte(), 210.toByte(), 196.toByte()), 1, 1, mipmap = false)
            blankTex = uploadRgbaTexture(byteArrayOf(0, 0, 0, 0), 1, 1, mipmap = false)

            if (caps.OpenGL30) {
                ensureShadowTarget(desiredShadowRes())
            } else {
                shadowTex = uploadDepthFallback()
            }

            isAvailable = true
            logger.info(
                "RW3D GLSL 1.20 lighting ready: ground={} seabed={} hull={} solidHull={} fleet={} shadowFleet={} ghost={} column={} post={} shadowFbo={} res={}",
                groundProgram, seabedProgram, hullProgram, solidHullProgram, fleetProgram, shadowFleetProgram, ghostProgram, columnProgram, postProgram, shadowFbo, activeShadowRes,
            )
        }.onFailure { error ->
            logger.warn("RW3D GLSL initialization failed; falling back to fixed-function shading", error)
            dispose()
            isAvailable = false
        }
    }

    private fun desiredShadowRes(): Int = if (Rw3dConfig.quality >= 2) SHADOW_RES_ULTRA else SHADOW_RES_MEDIUM

    private fun ensureShadowTarget(res: Int) {
        if (shadowFbo != 0 && activeShadowRes == res) return
        if (shadowFbo != 0) {
            GL30.glDeleteFramebuffers(shadowFbo)
            shadowFbo = 0
        }
        if (shadowTex != 0) {
            GL11.glDeleteTextures(shadowTex)
            shadowTex = 0
        }
        val prevFbo = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING)
        val tex = GL11.glGenTextures()
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex)
        GL11.glTexImage2D(
            GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24,
            res, res, 0,
            GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, null as ByteBuffer?,
        )
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL14.GL_COMPARE_R_TO_TEXTURE)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LEQUAL)

        val fbo = GL30.glGenFramebuffers()
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo)
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, tex, 0)
        GL11.glDrawBuffer(GL11.GL_NONE)
        GL11.glReadBuffer(GL11.GL_NONE)

        val status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo)
        if (status == GL30.GL_FRAMEBUFFER_COMPLETE) {
            shadowTex = tex
            shadowFbo = fbo
            activeShadowRes = res
        } else {
            logger.warn("RW3D shadow FBO incomplete (status=0x{}); disabling shadows", status.toString(16))
            GL30.glDeleteFramebuffers(fbo)
            GL11.glDeleteTextures(tex)
            shadowTex = uploadDepthFallback()
            shadowFbo = 0
            activeShadowRes = 0
        }
    }

    /** Uploads live RWX fog-of-war visibility grid into `sightMap` (`GL_LUMINANCE`), throttled to 10 Hz. */
    fun uploadFog(tileMap: TileMap?, nowMillis: Long) {
        if (!isAvailable || tileMap == null || !tileMap.fogEnabled) {
            fogReady = false
            return
        }
        if (fogReady && tileMap === lastFogMapRef && nowMillis - lastFogUploadMs in 0L until FOG_UPLOAD_INTERVAL_MS) {
            return
        }
        val fog = tileMap.fogOfWarCurrent ?: return
        val w = fog.size
        if (w <= 0) return
        val h = fog[0]?.size ?: return
        if (h <= 0) return

        val total = w * h
        val reallocate = sightTex == 0 || sightW != w || sightH != h
        var buf = sightBuffer
        if (buf == null || buf.capacity() < total) {
            buf = ByteBuffer.allocateDirect(total).order(ByteOrder.nativeOrder())
            sightBuffer = buf
        }
        var prev = sightPrevBytes
        if (prev == null || prev.size != total) {
            prev = ByteArray(total)
            sightPrevBytes = prev
        }
        buf.clear()
        var changed = reallocate
        var idx = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val raw = fog[x][y].toInt() and 0xFF
                val lum = when {
                    raw == 0 -> 255.toByte()
                    raw < 127 -> 115.toByte()
                    else -> 28.toByte()
                }
                if (prev[idx] != lum) {
                    prev[idx] = lum
                    changed = true
                }
                buf.put(lum)
                idx++
            }
        }
        buf.flip()

        if (reallocate) {
            if (sightTex != 0) GL11.glDeleteTextures(sightTex)
            sightTex = GL11.glGenTextures()
            sightW = w
            sightH = h
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, sightTex)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1)
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_LUMINANCE8, w, h, 0, GL11.GL_LUMINANCE, GL11.GL_UNSIGNED_BYTE, buf)
        } else if (changed) {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, sightTex)
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1)
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, w, h, GL11.GL_LUMINANCE, GL11.GL_UNSIGNED_BYTE, buf)
        }

        fogWorldW = tileMap.getWorldWidth().coerceAtLeast(1f)
        fogWorldH = tileMap.getWorldHeight().coerceAtLeast(1f)
        lastFogMapRef = tileMap
        lastFogUploadMs = nowMillis
        fogReady = true
    }

    fun renderShadowPass(
        centerX: Float,
        centerY: Float,
        span: Float,
        restoreVpX: Int,
        restoreVpY: Int,
        restoreVpW: Int,
        restoreVpH: Int,
        restoreFbo: Int = 0,
        drawCasters: () -> Unit,
    ) {
        if (!isAvailable || Rw3dConfig.quality < 1) return
        val caps = GL.getCapabilities()
        if (caps.OpenGL30) {
            ensureShadowTarget(desiredShadowRes())
        }
        if (shadowFbo == 0 || activeShadowRes <= 0) return

        val safeSpan = span.coerceAtLeast(400f)
        val halfSpan = safeSpan * 0.5f
        shadowSpan = safeSpan
        shadowX0 = centerX - halfSpan
        shadowY0 = centerY - halfSpan
        shadowBoundsMinX = shadowX0 - 200f
        shadowBoundsMinY = shadowY0 - 200f
        shadowBoundsMaxX = shadowX0 + safeSpan + 200f
        shadowBoundsMaxY = shadowY0 + safeSpan + 200f

        val invSpan = 2f / safeSpan
        shearMatrix[0] = invSpan; shearMatrix[1] = 0f; shearMatrix[2] = 0f; shearMatrix[3] = 0f
        shearMatrix[4] = 0f; shearMatrix[5] = invSpan; shearMatrix[6] = 0f; shearMatrix[7] = 0f
        shearMatrix[8] = 0.831f * invSpan; shearMatrix[9] = 0.708f * invSpan; shearMatrix[10] = -1f / 512f; shearMatrix[11] = 0f
        shearMatrix[12] = -2f * shadowX0 / safeSpan - 1f; shearMatrix[13] = -2f * shadowY0 / safeSpan - 1f; shearMatrix[14] = 0f; shearMatrix[15] = 1f
        shearBuf.clear()
        shearBuf.put(shearMatrix)
        shearBuf.flip()

        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, shadowFbo)
        GL11.glViewport(0, 0, activeShadowRes, activeShadowRes)
        GL11.glEnable(GL11.GL_DEPTH_TEST)
        GL11.glDepthFunc(GL11.GL_LEQUAL)
        GL11.glDepthMask(true)
        GL11.glColorMask(false, false, false, false)
        GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT)
        GL20.glUseProgram(0)

        GL11.glMatrixMode(GL11.GL_PROJECTION)
        GL11.glPushMatrix()
        GL11.glLoadMatrixf(shearBuf)
        GL11.glMatrixMode(GL11.GL_MODELVIEW)
        GL11.glPushMatrix()
        GL11.glLoadIdentity()

        try {
            drawCasters()
        } finally {
            GL11.glMatrixMode(GL11.GL_MODELVIEW)
            GL11.glPopMatrix()
            GL11.glMatrixMode(GL11.GL_PROJECTION)
            GL11.glPopMatrix()
            GL11.glColorMask(true, true, true, true)
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, restoreFbo)
            GL11.glViewport(restoreVpX, restoreVpY, restoreVpW, restoreVpH)
        }
    }

    /** Binds an offscreen RGBA+Depth target for RW3D's `post.frag` pass on Quality 2 (`Ultra`). */
    fun beginSceneTarget(fbW: Int, fbH: Int): Boolean {
        if (!isAvailable || Rw3dConfig.quality < 2 || postProgram == 0) return false
        if (!GL.getCapabilities().OpenGL30 || fbW <= 0 || fbH <= 0) return false
        if (sceneFbo == 0 || sceneW != fbW || sceneH != fbH) {
            releaseSceneTarget()
            val prevFbo = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING)
            val colorTex = GL11.glGenTextures()
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, colorTex)
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, fbW, fbH, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, null as ByteBuffer?)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)

            val depthTex = GL11.glGenTextures()
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthTex)
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24, fbW, fbH, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, null as ByteBuffer?)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)

            val fbo = GL30.glGenFramebuffers()
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo)
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, colorTex, 0)
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depthTex, 0)
            val status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo)
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                GL30.glDeleteFramebuffers(fbo)
                GL11.glDeleteTextures(colorTex)
                GL11.glDeleteTextures(depthTex)
                return false
            }
            sceneFbo = fbo
            sceneColorTex = colorTex
            sceneDepthTex = depthTex
            sceneW = fbW
            sceneH = fbH
        }
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, sceneFbo)
        GL11.glViewport(0, 0, fbW, fbH)
        return true
    }

    /** Composites the Ultra `sceneFbo` onto [restoreFbo] using RW3D's `post.frag` (SSAO + sharpening). */
    fun endSceneTargetAndPost(fbW: Int, fbH: Int, cameraDistance: Float, restoreFbo: Int) {
        if (sceneFbo == 0 || postProgram == 0) return
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, restoreFbo)
        GL11.glViewport(0, 0, fbW, fbH)
        GL11.glDisable(GL11.GL_DEPTH_TEST)
        GL11.glDepthMask(false)
        GL11.glDisable(GL11.GL_BLEND)
        GL20.glUseProgram(postProgram)
        activeProgram = postProgram

        bindTexture(postProgram, "image", 0, sceneColorTex)
        bindTexture(postProgram, "depth", 1, sceneDepthTex)
        GL20.glUniform2f(loc(postProgram, "px"), 1f / fbW.coerceAtLeast(1), 1f / fbH.coerceAtLeast(1))
        GL20.glUniform1f(loc(postProgram, "distanceScale"), cameraDistance.coerceAtLeast(100f))
        GL20.glUniform1f(loc(postProgram, "detailBoost"), 0.06f)
        GL13.glActiveTexture(GL13.GL_TEXTURE0)

        GL11.glBegin(GL11.GL_QUADS)
        GL11.glTexCoord2f(0f, 0f); GL11.glVertex2f(-1f, -1f)
        GL11.glTexCoord2f(1f, 0f); GL11.glVertex2f(1f, -1f)
        GL11.glTexCoord2f(1f, 1f); GL11.glVertex2f(1f, 1f)
        GL11.glTexCoord2f(0f, 1f); GL11.glVertex2f(-1f, 1f)
        GL11.glEnd()

        endProgram()
        GL11.glDepthMask(true)
        GL11.glEnable(GL11.GL_DEPTH_TEST)
    }

    private fun releaseSceneTarget() {
        if (sceneFbo != 0) { GL30.glDeleteFramebuffers(sceneFbo); sceneFbo = 0 }
        if (sceneColorTex != 0) { GL11.glDeleteTextures(sceneColorTex); sceneColorTex = 0 }
        if (sceneDepthTex != 0) { GL11.glDeleteTextures(sceneDepthTex); sceneDepthTex = 0 }
        sceneW = 0; sceneH = 0
    }

    fun uploadMapTextures(bake: MapTextureBake?, revision: Int) {
        if (!isAvailable || revision == uploadedMapRevision) return
        if (mapFieldTex != 0) {
            GL11.glDeleteTextures(mapFieldTex)
            mapFieldTex = 0
        }
        if (mapOverlayTex != 0) {
            GL11.glDeleteTextures(mapOverlayTex)
            mapOverlayTex = 0
        }
        uploadedMapRevision = revision
        if (bake == null) return

        val mipmap = GL.getCapabilities().OpenGL30
        mapFieldTex = uploadRgbTextureClamped(bake.fieldRgb, bake.width, bake.height, mipmap)
        mapOverlayTex = uploadRgbTextureClamped(bake.overlayRgb, bake.width, bake.height, mipmap)
        logger.info("RW3D uploaded baked map textures: {}x{} (rev={})", bake.width, bake.height, revision)
    }

    fun beginGround(
        eyeX: Float, eyeY: Float, eyeZ: Float,
        seconds: Float,
        mapWidth: Float, mapHeight: Float,
        isSeabed: Boolean,
    ) {
        if (!isAvailable) return
        val prog = if (isSeabed) seabedProgram else groundProgram
        GL20.glUseProgram(prog)
        activeProgram = prog

        bindCommonUniforms(prog, eyeX, eyeY, eyeZ, seconds)
        GL20.glUniform1f(loc(prog, "seaSurface"), if (isSeabed) -1f else 1f)
        GL20.glUniform4f(
            loc(prog, "tileRect"),
            0f, 0f,
            1f / mapWidth.coerceAtLeast(1f),
            1f / mapHeight.coerceAtLeast(1f),
        )
        if (!isSeabed) {
            GL20.glUniform1f(loc(prog, "bellford"), 0f)
            if (fogReady) {
                bindTexture(prog, "sightMap", 5, sightTex)
                GL20.glUniform3f(loc(prog, "sightScale"), 1f / fogWorldW, 1f / fogWorldH, 1f)
            } else {
                bindTexture(prog, "sightMap", 5, blankTex)
                GL20.glUniform3f(loc(prog, "sightScale"), 0f, 0f, 0f)
            }
            GL20.glUniform4f(loc(prog, "keelRect"), 0f, 0f, 0f, 0f)
            GL20.glUniform2f(loc(prog, "keelTexel"), 0f, 0f)
            bindTexture(prog, "overlays", 3, if (mapOverlayTex != 0) mapOverlayTex else fieldTex)
            bindTexture(prog, "bedMap", 6, bedTex)
            bindTexture(prog, "keelMap", 7, blankTex)
        }
        GL13.glActiveTexture(GL13.GL_TEXTURE0)
    }

    fun beginHull(eyeX: Float, eyeY: Float, eyeZ: Float, seconds: Float, unitAtlasTexId: Int = 0) {
        if (!isAvailable) return
        // Use solidHullProgram (sourceUV=0, no unitAtlas lookup/fwidth) for RWM3 meshes;
        // fall back to full hullProgram only when a mod unit atlas is bound.
        val prog = if (unitAtlasTexId == 0 && solidHullProgram != 0) solidHullProgram else hullProgram
        GL20.glUseProgram(prog)
        activeProgram = prog

        lastTeamRgb = -1
        lastPaintRgb = -1
        lastFinishKind = Float.NaN
        lastFinishHue = Float.NaN
        lastFinishSoil = Float.NaN
        lastWrecked = false
        lastCoatAmount = -1f
        lastCoatPulse = -1f

        bindCommonUniforms(prog, eyeX, eyeY, eyeZ, seconds)
        GL20.glUniform1f(loc(prog, "seaSurface"), 0f)
        GL20.glUniform1f(loc(prog, "wrecked"), 0f)
        GL20.glUniform2f(loc(prog, "shieldCoat"), 0f, 0f)
        GL20.glUniform2f(loc(prog, "immersion"), 0f, 0f)
        GL20.glUniform3f(loc(prog, "motorFinish"), 0.75f, 0.2f, 0.25f)
        GL20.glUniform3f(loc(prog, "sourcePaint"), 0f, 0f, 0f)
        GL20.glUniform1f(loc(prog, "apron"), 0f)
        GL20.glUniform1f(loc(prog, "previewSize"), 0f)
        GL20.glUniform1f(loc(prog, "finish"), 0f)
        GL20.glUniform1f(loc(prog, "wire"), if (Rw3dConfig.wireframe) 1f else 0f)
        if (prog == hullProgram) {
            bindTexture(prog, "unitAtlas", 3, if (unitAtlasTexId != 0) unitAtlasTexId else blankTex)
        }
        GL13.glActiveTexture(GL13.GL_TEXTURE0)
    }

    fun beginShadowFleet(): Boolean {
        if (!supportsShadowInstancing) return false
        GL20.glUseProgram(shadowFleetProgram)
        activeProgram = shadowFleetProgram
        return true
    }

    fun setShadowFleetPoses(matrixBuffer: FloatBuffer, count: Int) {
        if (!supportsShadowInstancing || activeProgram != shadowFleetProgram || count <= 0) return
        val safeCount = count.coerceAtMost(48)
        matrixBuffer.position(0)
        matrixBuffer.limit(safeCount * 16)
        GL20.glUniformMatrix4fv(loc(shadowFleetProgram, "pose[0]"), false, matrixBuffer)
    }

    fun beginFleet(eyeX: Float, eyeY: Float, eyeZ: Float, seconds: Float): Boolean {
        if (!supportsInstancedFleet) return false
        val prog = fleetProgram
        GL20.glUseProgram(prog)
        activeProgram = prog

        lastTeamRgb = -1
        lastPaintRgb = -1
        lastFinishKind = Float.NaN
        lastFinishHue = Float.NaN
        lastFinishSoil = Float.NaN
        lastWrecked = false
        lastCoatAmount = -1f
        lastCoatPulse = -1f

        bindCommonUniforms(prog, eyeX, eyeY, eyeZ, seconds)
        GL20.glUniform1f(loc(prog, "wrecked"), 0f)
        GL20.glUniform2f(loc(prog, "shieldCoat"), 0f, 0f)
        GL20.glUniform2f(loc(prog, "immersion"), 0f, 0f)
        GL20.glUniform3f(loc(prog, "motorFinish"), 0.75f, 0.2f, 0.25f)
        GL20.glUniform3f(loc(prog, "sourcePaint"), 0f, 0f, 0f)
        GL20.glUniform1f(loc(prog, "apron"), 0f)
        GL20.glUniform1f(loc(prog, "previewSize"), 0f)
        GL20.glUniform1f(loc(prog, "finish"), 0f)
        GL20.glUniform1f(loc(prog, "wire"), if (Rw3dConfig.wireframe) 1f else 0f)
        GL13.glActiveTexture(GL13.GL_TEXTURE0)
        return true
    }

    fun setFleetPoses(matrixBuffer: FloatBuffer, count: Int) {
        if (!supportsInstancedFleet || activeProgram != fleetProgram || count <= 0) return
        val safeCount = count.coerceAtMost(48)
        matrixBuffer.position(0)
        matrixBuffer.limit(safeCount * 16)
        GL20.glUniformMatrix4fv(loc(fleetProgram, "pose[0]"), false, matrixBuffer)
    }

    fun beginGhost(
        eyeX: Float, eyeY: Float, eyeZ: Float,
        seconds: Float,
        r: Float, g: Float, b: Float,
        opacity: Float,
    ): Boolean {
        if (!isAvailable || ghostProgram == 0) return false
        GL20.glUseProgram(ghostProgram)
        activeProgram = ghostProgram
        bindCommonUniforms(ghostProgram, eyeX, eyeY, eyeZ, seconds)
        GL20.glUniform1f(loc(ghostProgram, "seaSurface"), 0f)
        GL20.glUniform3f(loc(ghostProgram, "tint"), r, g, b)
        GL20.glUniform1f(loc(ghostProgram, "opacity"), opacity)
        GL13.glActiveTexture(GL13.GL_TEXTURE0)
        return true
    }

    fun beginColumn(
        rightX: Float, rightY: Float, rightZ: Float,
        upX: Float, upY: Float, upZ: Float,
        lookX: Float, lookY: Float, lookZ: Float,
        age: Float,
        stepSize: Float,
    ): Boolean {
        if (!isAvailable || columnProgram == 0 || grainTex == 0) return false
        GL20.glUseProgram(columnProgram)
        activeProgram = columnProgram
        bindTexture(columnProgram, "grain", 0, grainTex)
        GL20.glUniform3f(loc(columnProgram, "rightward"), rightX, rightY, rightZ)
        GL20.glUniform3f(loc(columnProgram, "upward"), upX, upY, upZ)
        GL20.glUniform3f(loc(columnProgram, "look"), lookX, lookY, lookZ)
        GL20.glUniform1f(loc(columnProgram, "age"), age)
        GL20.glUniform1f(loc(columnProgram, "stepSize"), stepSize)
        GL13.glActiveTexture(GL13.GL_TEXTURE0)
        return true
    }

    private fun isUnitProgramActive(): Boolean =
        activeProgram != 0 && (
            activeProgram == hullProgram ||
                (solidHullProgram != 0 && activeProgram == solidHullProgram) ||
                (fleetProgram != 0 && activeProgram == fleetProgram)
            )

    fun setDynamicLights(bank: DynamicLightBank) {
        if (!isAvailable || activeProgram == 0) return
        val count = bank.count.coerceIn(0, DynamicLightBank.MAX_LIGHTS)
        GL20.glUniform1i(loc(activeProgram, "flashCount"), count)
        for (i in 0 until count) {
            val l = bank[i]
            GL20.glUniform4f(loc(activeProgram, "flashPosition[$i]"), l.x, l.y, l.z, l.invRadiusSq)
            GL20.glUniform4f(
                loc(activeProgram, "flashColour[$i]"),
                l.r * l.strength,
                l.g * l.strength,
                l.b * l.strength,
                1f,
            )
        }
    }

    private fun bindCommonUniforms(prog: Int, eyeX: Float, eyeY: Float, eyeZ: Float, seconds: Float) {
        bindTexture(prog, "field", 0, if (mapFieldTex != 0) mapFieldTex else fieldTex)
        bindTexture(prog, "noiseMap", 1, noiseTex)
        bindTexture(prog, "sunDepth", 2, shadowTex)
        bindTexture(prog, "strata", 4, strataTex)

        val stepUv = if (Rw3dConfig.quality > 0 && shadowFbo != 0 && activeShadowRes > 0) 1f / activeShadowRes.toFloat() else 0f
        GL20.glUniform1f(loc(prog, "stepUV"), stepUv)
        GL20.glUniform1f(loc(prog, "seconds"), seconds)
        GL20.glUniform1f(loc(prog, "skyPass"), Rw3dConfig.quality.toFloat())
        GL20.glUniform4f(
            loc(prog, "shadowRect"),
            shadowX0, shadowY0,
            1f / shadowSpan.coerceAtLeast(1f),
            1f / shadowSpan.coerceAtLeast(1f),
        )
        GL20.glUniform4f(loc(prog, "eye"), eyeX, eyeY, eyeZ, 1f)
        GL20.glUniform1i(loc(prog, "flashCount"), 0)
    }

    fun setTeamColor(argb: Int) {
        if (!isAvailable || !isUnitProgramActive()) return
        val rgb = argb and 0xFFFFFF
        if (rgb == lastTeamRgb) return
        lastTeamRgb = rgb
        GL20.glUniform3f(
            loc(activeProgram, "teamColor"),
            ((rgb ushr 16) and 0xFF) / 255f,
            ((rgb ushr 8) and 0xFF) / 255f,
            (rgb and 0xFF) / 255f,
        )
    }

    fun setMotorFinish(kind: Float, hue: Float, soil: Float) {
        if (!isAvailable || !isUnitProgramActive()) return
        if (kind == lastFinishKind && hue == lastFinishHue && soil == lastFinishSoil) return
        lastFinishKind = kind; lastFinishHue = hue; lastFinishSoil = soil
        GL20.glUniform3f(loc(activeProgram, "motorFinish"), kind, hue, soil)
    }

    fun setSourcePaint(rgb24: Int) {
        if (!isAvailable || !isUnitProgramActive()) return
        val rgb = rgb24 and 0xFFFFFF
        if (rgb == lastPaintRgb) return
        lastPaintRgb = rgb
        if (rgb == 0) {
            GL20.glUniform3f(loc(activeProgram, "sourcePaint"), 0f, 0f, 0f)
        } else {
            GL20.glUniform3f(
                loc(activeProgram, "sourcePaint"),
                ((rgb ushr 16) and 0xFF) / 255f,
                ((rgb ushr 8) and 0xFF) / 255f,
                (rgb and 0xFF) / 255f,
            )
        }
    }

    fun setWrecked(wrecked: Boolean) {
        if (!isAvailable || !isUnitProgramActive() || wrecked == lastWrecked) return
        lastWrecked = wrecked
        GL20.glUniform1f(loc(activeProgram, "wrecked"), if (wrecked) 1f else 0f)
    }

    fun setShieldCoat(amount: Float, pulse: Float) {
        if (!isAvailable || !isUnitProgramActive()) return
        if (amount == lastCoatAmount && pulse == lastCoatPulse) return
        lastCoatAmount = amount; lastCoatPulse = pulse
        GL20.glUniform2f(loc(activeProgram, "shieldCoat"), amount, pulse)
    }

    fun endProgram() {
        if (activeProgram != 0) {
            GL20.glUseProgram(0)
            activeProgram = 0
        }
        GL13.glActiveTexture(GL13.GL_TEXTURE0)
    }

    fun dispose() {
        releaseSceneTarget()
        if (groundProgram != 0) GL20.glDeleteProgram(groundProgram)
        if (seabedProgram != 0) GL20.glDeleteProgram(seabedProgram)
        if (hullProgram != 0) GL20.glDeleteProgram(hullProgram)
        if (solidHullProgram != 0) GL20.glDeleteProgram(solidHullProgram)
        if (fleetProgram != 0) GL20.glDeleteProgram(fleetProgram)
        if (shadowFleetProgram != 0) GL20.glDeleteProgram(shadowFleetProgram)
        if (ghostProgram != 0) GL20.glDeleteProgram(ghostProgram)
        if (columnProgram != 0) GL20.glDeleteProgram(columnProgram)
        if (postProgram != 0) GL20.glDeleteProgram(postProgram)
        groundProgram = 0; seabedProgram = 0; hullProgram = 0; solidHullProgram = 0
        fleetProgram = 0; shadowFleetProgram = 0
        ghostProgram = 0; columnProgram = 0; postProgram = 0; activeProgram = 0

        listOf(strataTex, bedTex, noiseTex, grainTex, fieldTex, mapFieldTex, mapOverlayTex, blankTex, shadowTex, sightTex).forEach {
            if (it != 0) GL11.glDeleteTextures(it)
        }
        strataTex = 0; bedTex = 0; noiseTex = 0; grainTex = 0
        fieldTex = 0; mapFieldTex = 0; mapOverlayTex = 0; uploadedMapRevision = -1
        blankTex = 0; shadowTex = 0; sightTex = 0
        sightW = 0; sightH = 0; sightPrevBytes = null; fogReady = false; lastFogMapRef = null; lastFogUploadMs = -1000L
        if (shadowFbo != 0) GL30.glDeleteFramebuffers(shadowFbo)
        shadowFbo = 0
        activeShadowRes = 0
        uniformCache.clear()
        isAvailable = false
    }

    private fun bindTexture(prog: Int, uniform: String, unit: Int, texId: Int) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId)
        GL20.glUniform1i(loc(prog, uniform), unit)
    }

    private fun loc(prog: Int, name: String): Int =
        uniformCache.getOrPut(prog) { HashMap() }.getOrPut(name) {
            GL20.glGetUniformLocation(prog, name)
        }

    private fun compileProgram(name: String): Int {
        val vertSrc = composeVertexSource(name)
        val fragSrc = composeFragmentSource(name)
        val vert = compileShader(GL20.GL_VERTEX_SHADER, "$name.vert", vertSrc)
        val frag = compileShader(GL20.GL_FRAGMENT_SHADER, "$name.frag", fragSrc)
        val prog = GL20.glCreateProgram()
        GL20.glAttachShader(prog, vert)
        GL20.glAttachShader(prog, frag)
        GL20.glLinkProgram(prog)
        GL20.glDeleteShader(vert)
        GL20.glDeleteShader(frag)
        if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            val log = GL20.glGetProgramInfoLog(prog)
            GL20.glDeleteProgram(prog)
            error("Failed to link shader program '$name': $log")
        }
        return prog
    }

    private fun compileShader(type: Int, label: String, source: String): Int {
        val shader = GL20.glCreateShader(type)
        GL20.glShaderSource(shader, source)
        GL20.glCompileShader(shader)
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            val log = GL20.glGetShaderInfoLog(shader)
            GL20.glDeleteShader(shader)
            error("Failed to compile shader '$label': $log")
        }
        return shader
    }

    private fun uploadRgbaTexture(bytes: ByteArray, w: Int, h: Int, mipmap: Boolean): Int {
        val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        buf.put(bytes).flip()
        val id = GL11.glGenTextures()
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id)
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf)
        if (mipmap) {
            GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR)
        } else {
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR)
        }
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT)
        return id
    }

    private fun uploadRgbTexture(bytes: ByteArray, w: Int, h: Int, mipmap: Boolean): Int {
        val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        buf.put(bytes).flip()
        val id = GL11.glGenTextures()
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id)
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGB8, w, h, 0, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, buf)
        if (mipmap) {
            GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR)
        } else {
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR)
        }
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT)
        return id
    }

    private fun uploadRgbTextureClamped(bytes: ByteArray, w: Int, h: Int, mipmap: Boolean): Int {
        val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        buf.put(bytes).flip()
        val id = GL11.glGenTextures()
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id)
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1)
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGB8, w, h, 0, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, buf)
        if (mipmap) {
            GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR)
        } else {
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR)
        }
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)
        return id
    }

    private fun uploadDepthFallback(): Int {
        val id = GL11.glGenTextures()
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id)
        val white = BufferUtils.createFloatBuffer(1).put(1f).flip()
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24, 1, 1, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, white)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL14.GL_COMPARE_R_TO_TEXTURE)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LEQUAL)
        return id
    }

    private fun toDirectBuffer(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(values); flip() }

    companion object {
        const val SHADOW_RES_MEDIUM = 1024
        const val SHADOW_RES_ULTRA = 2048
        const val FOG_UPLOAD_INTERVAL_MS = 100L
        const val NOISE_SIZE = 512
        const val GRAIN_SIZE = 256

        private const val COLUMN_VERT_SRC = """#version 120
void main(){
    gl_TexCoord[0]=gl_MultiTexCoord0;
    gl_Position=gl_ProjectionMatrix*(gl_ModelViewMatrix*gl_Vertex);
}
"""

        private const val SHADOW_FLEET_VERT_SRC = """#version 120
#extension GL_ARB_draw_instanced : enable
uniform mat4 pose[48];
void main(){
    gl_Position=gl_ProjectionMatrix*(pose[gl_InstanceID]*gl_Vertex);
}
"""

        private const val SHADOW_FLEET_FRAG_SRC = """#version 120
void main(){}
"""

        fun composeVertexSource(programName: String): String = when (programName) {
            "post" -> Rw3dAssetLoader.loadMaterialText("post.vert")
            "fleet" -> Rw3dAssetLoader.loadMaterialText("fleet.vert")
            "shadowFleet" -> SHADOW_FLEET_VERT_SRC
            "column" -> COLUMN_VERT_SRC
            else -> Rw3dAssetLoader.loadMaterialText("scene.vert")
        }

        fun composeFragmentSource(programName: String): String = when (programName) {
            "post" -> Rw3dAssetLoader.loadMaterialText("post.frag")
            "column" -> Rw3dAssetLoader.loadMaterialText("column.frag")
            "shadowFleet" -> SHADOW_FLEET_FRAG_SRC
            "fleet", "solidHull" -> {
                val common = Rw3dAssetLoader.loadMaterialText("common.glsl")
                    .replace("varying vec3 sourceUV;", "const vec3 sourceUV=vec3(0.);")
                "$common\n${Rw3dAssetLoader.loadMaterialText("hull.frag")}"
            }
            else -> {
                val common = Rw3dAssetLoader.loadMaterialText("common.glsl")
                "$common\n${Rw3dAssetLoader.loadMaterialText("$programName.frag")}"
            }
        }

        /**
         * Generates a tileable 256x256 RGB grain texture where `G(x,y) == R((x+23)%size, (y+41)%size)`
         * matching `column.frag`'s 3D value-noise lookup (`q = a.xy + a.z * vec2(23., 41.) + f.xy`).
         */
        fun generateColumnGrain(size: Int = GRAIN_SIZE): ByteArray {
            val out = ByteArray(size * size * 3)
            val baseR = ByteArray(size * size)
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val v = (hash01(x, y, 7919) * 255f).roundToInt().coerceIn(0, 255)
                    baseR[y * size + x] = v.toByte()
                }
            }
            for (y in 0 until size) {
                val sy = Math.floorMod(y + 41, size)
                for (x in 0 until size) {
                    val sx = Math.floorMod(x + 23, size)
                    val o = (y * size + x) * 3
                    val r = baseR[y * size + x]
                    val g = baseR[sy * size + sx]
                    out[o] = r
                    out[o + 1] = g
                    out[o + 2] = (hash01(x, y, 104729) * 255f).roundToInt().coerceIn(0, 255).toByte()
                }
            }
            return out
        }

        fun generateSurfaceNoise(size: Int = NOISE_SIZE): ByteArray {
            val out = ByteArray(size * size * 3)
            val baseCells = intArrayOf(8, 16, 32, 64)
            val weights = floatArrayOf(0.45f, 0.28f, 0.17f, 0.10f)
            for (y in 0 until size) {
                val v = y.toFloat() / size.toFloat()
                for (x in 0 until size) {
                    val u = x.toFloat() / size.toFloat()
                    val baseIdx = (y * size + x) * 3
                    for (ch in 0 until 3) {
                        var sum = 0f
                        for (o in baseCells.indices) {
                            val period = baseCells[o]
                            sum += sampleTileable(u * period, v * period, period, ch * 97 + o * 31) * weights[o]
                        }
                        out[baseIdx + ch] = (sum.coerceIn(0f, 1f) * 255f).roundToInt().toByte()
                    }
                }
            }
            return out
        }

        private fun sampleTileable(x: Float, y: Float, period: Int, seed: Int): Float {
            val ix = floor(x).toInt()
            val iy = floor(y).toInt()
            val fx = smooth(x - ix)
            val fy = smooth(y - iy)
            val x0 = Math.floorMod(ix, period)
            val x1 = Math.floorMod(ix + 1, period)
            val y0 = Math.floorMod(iy, period)
            val y1 = Math.floorMod(iy + 1, period)
            val n00 = hash01(x0, y0, seed)
            val n10 = hash01(x1, y0, seed)
            val n01 = hash01(x0, y1, seed)
            val n11 = hash01(x1, y1, seed)
            val top = n00 + (n10 - n00) * fx
            val bot = n01 + (n11 - n01) * fx
            return top + (bot - top) * fy
        }

        private fun smooth(t: Float): Float = t * t * (3f - 2f * t)

        private fun hash01(x: Int, y: Int, seed: Int): Float {
            var h = x * 374761393 + y * 668265263 + seed * 2147483647
            h = (h xor (h ushr 13)) * 1274126177
            h = h xor (h ushr 16)
            return (h and 0xFFFF).toFloat() / 65535f
        }
    }
}
