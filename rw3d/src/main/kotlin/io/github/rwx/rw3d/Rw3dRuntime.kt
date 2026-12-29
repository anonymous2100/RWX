package io.github.rwx.rw3d

import com.corrodinggames.rts.game.GameLogic
import com.corrodinggames.rts.game.PlayerTeam
import com.corrodinggames.rts.game.units.BaseUnit
import com.corrodinggames.rts.game.units.OrderableUnit
import com.corrodinggames.rts.game.units.UnitType
import com.corrodinggames.rts.game.units.custom.CustomUnit
import com.corrodinggames.rts.gameFramework.GameObject
import com.corrodinggames.rts.gameFramework.effects.BuildPreview
import org.lwjgl.opengl.GL11
import org.slf4j.LoggerFactory
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * LWJGL 3 RW3D renderer running inside RWX's Slick OpenGL context:
 * - Authentic GLSL 1.20 shaders (`ground.frag`, `seabed.frag`, `hull.frag`) with true world-space matrices
 * - Directional `2048x2048` sun shadows + live fog-of-war (`sightMap`)
 * - 3D terrain & animated coastal water from `TileMap`
 * - High-detail real multi-part 3D unit meshes from `volumes.dat` (all 171 vanilla units),
 *   external `.obj` overrides (`mods/rw3d_models/<id>.obj`), and procedural fallback for mod units
 * - 3D tracer projectiles, additive explosion flashes, dynamic flash lights (`flashPosition[6]`),
 *   selection rings, and health bars
 */
class Rw3dRuntime : Rw3dRendererHook {
    private val logger = LoggerFactory.getLogger(Rw3dRuntime::class.java)
    private val camera = Rw3dCamera()
    private val lighting = Rw3dLighting()
    private val landscape = Rw3dLandscape()
    private val lightBank = DynamicLightBank()
    private val unitAtlas = Rw3dUnitAtlas()
    private val strideTracker = StrideTracker()
    private val barrelTracker = BarrelPoseTracker()
    private val fleetBatcher = Rw3dFleetBatcher()
    private val rwm3Units = HashMap<Int, GpuRwm3Unit?>()
    private val solidModelCache = HashMap<String, GpuSolidUnit>()
    private val modReliefCache = HashMap<String, GpuModReliefUnit?>()
    private val modelCache = HashMap<String, GpuUnitModel>()
    private val objExistsCache = HashMap<String, Boolean>()

    @Volatile
    private var assetsLoaded = false
    @Volatile
    private var pendingCleanup = false

    @Volatile
    private var lastScreenW = 0f
    @Volatile
    private var lastScreenH = 0f
    @Volatile
    private var lastSidebarW = 0f
    @Volatile
    private var lastViewX = 0f
    @Volatile
    private var lastViewY = 0f
    @Volatile
    private var lastZoom = 1f
    @Volatile
    private var lastMinimapLeft = 0f
    @Volatile
    private var lastMinimapTop = 0f
    @Volatile
    private var lastMinimapRight = 0f
    @Volatile
    private var lastMinimapBottom = 0f

    private var catalog: Map<String, UnitModelSpec> = emptyMap()
    private var rwm3Catalog: Map<String, Rwm3Entry> = emptyMap()
    private var volumeBodies: Map<String, SolidBody> = emptyMap()

    private data class PlacementPreviewItem(
        val unitType: UnitType,
        val worldX: Float,
        val worldY: Float,
        val radius: Float,
        val canPlace: Boolean,
        val engageRange: Float,
        val fpLeft: Float,
        val fpTop: Float,
        val fpRight: Float,
        val fpBottom: Float,
        val hasFootprint: Boolean,
        val submittedAtNanos: Long,
    )

    private val previewLock = Any()
    private val pendingPreviews = ArrayList<PlacementPreviewItem>(16)
    private var lastFrameNanos = 0L

    private var middleDragging = false
    private var lastDragX = 0f
    private var lastDragY = 0f

    override val isEnabled: Boolean
        get() = Rw3dConfig.enabled

    override var quality: Int
        get() = Rw3dConfig.quality
        set(value) {
            Rw3dConfig.quality = value.coerceIn(0, 2)
        }

    override var wireframe: Boolean
        get() = Rw3dConfig.wireframe
        set(value) {
            Rw3dConfig.wireframe = value
        }

    override fun setEnabled(enabled: Boolean) {
        Rw3dConfig.enabled = enabled
    }

    private fun ensureAssetsLoaded() {
        if (assetsLoaded) return
        synchronized(this) {
            if (assetsLoaded) return
            runCatching {
                catalog = Rw3dAssetLoader.loadModelsCatalog()
                rwm3Catalog = Rw3dRwm3Loader.loadRegistry()
                volumeBodies = Rw3dVolumes.loadAll()
                logger.info(
                    "RW3D assets loaded: {} models.txt specs, {} RWM3 full-color units, {} SOL3 fallback bodies",
                    catalog.size,
                    rwm3Catalog.size,
                    volumeBodies.size,
                )
            }.onFailure { error ->
                logger.warn("Failed to load RW3D assets", error)
            }
            assetsLoaded = true
        }
    }

    private fun flushPendingCleanup() {
        if (!pendingCleanup) return
        pendingCleanup = false
        rwm3Units.values.forEach { it?.dispose() }
        rwm3Units.clear()
        solidModelCache.values.forEach { it.dispose() }
        solidModelCache.clear()
        modReliefCache.values.forEach { it?.dispose() }
        modReliefCache.clear()
        modelCache.values.forEach { it.dispose() }
        modelCache.clear()
        objExistsCache.clear()
        unitAtlas.dispose()
        strideTracker.clear()
        barrelTracker.clear()
        fleetBatcher.clear()
        Rw3dEffects.clearAtomicClouds()
        clearPlacementPreviews()
        landscape.dispose()
        lighting.dispose()
    }

    private fun maybeLoadExternalObj(typeId: String): Boolean {
        if (typeId.isEmpty()) return false
        objExistsCache[typeId]?.let { return it }
        val file = File("mods/rw3d_models/$typeId.obj")
        val loaded = if (file.isFile) {
            runCatching {
                val text = file.readText(Charsets.UTF_8)
                Rw3dUnitModels.registerObjHull(typeId, text)
                logger.info("Loaded external 3D OBJ model override: {}", file.path)
                true
            }.onFailure { error ->
                logger.warn("Failed to load external OBJ override {}", file.path, error)
            }.getOrDefault(false)
        } else {
            false
        }
        objExistsCache[typeId] = loaded
        return loaded
    }

    private fun resolveTypeId(unitType: UnitType?, techLevel: Int = 1): String {
        val ut = unitType ?: return ""
        val base = runCatching { ut.getUnitTypeDescriptionShort() }.getOrNull()?.trim()?.lowercase(Locale.ROOT).orEmpty()
            .ifEmpty { runCatching { ut.getUnitTypeId() }.getOrNull()?.trim()?.lowercase(Locale.ROOT).orEmpty() }
        if (base.isEmpty()) return ""
        if (techLevel in 2..3 && rwm3Catalog.isNotEmpty()) {
            val upgradedKey = "${base.replaceFirst(UPGRADE_SUFFIX_REGEX, "")}t$techLevel"
            if (Rw3dRwm3Loader.resolveEntry(rwm3Catalog, upgradedKey) != null) {
                return upgradedKey
            }
        }
        return base
    }

    private fun resolveTypeId(unit: BaseUnit): String =
        resolveTypeId(runCatching { unit.getUnitType() }.getOrNull(), runCatching { unit.getTechLevel() }.getOrDefault(1))

    private fun getOrUploadRwm3Unit(typeId: String): GpuRwm3Unit? {
        if (typeId.isEmpty() || rwm3Catalog.isEmpty()) return null
        val entry = Rw3dRwm3Loader.resolveEntry(rwm3Catalog, typeId) ?: return null
        if (rwm3Units.containsKey(entry.meshId)) return rwm3Units[entry.meshId]
        val loaded = runCatching {
            val data = Rw3dRwm3Loader.loadUnitMesh(entry)
            GpuRwm3Unit(data)
        }.onFailure { error ->
            logger.warn("Failed to load RWM3 mesh {} (id={})", entry.name, entry.meshId, error)
        }.getOrNull()
        rwm3Units[entry.meshId] = loaded
        return loaded
    }

    private fun getOrBuildFallbackModel(unit: BaseUnit, typeId: String): Pair<GpuUnitModel, UnitModelSpec?> {
        val spec = catalog[typeId]
        val scale = spec?.scale ?: 1.0f
        val radius = (unit.radius.takeIf { it > 1f } ?: 14f) * scale
        val isBuilding = unit.isBuildingUnit()
        val isFlying = unit.isAirborne()
        val cacheKey = "${typeId}|${(radius * 2f).toInt()}|${if (isBuilding) 1 else 0}|${if (isFlying) 1 else 0}"
        val cached = modelCache[cacheKey]
        if (cached != null) return cached to spec

        val meshes = Rw3dUnitModels.buildUnitMeshes(typeId, spec, radius, isBuilding, isFlying)
        val gpu = GpuUnitModel(meshes)
        modelCache[cacheKey] = gpu
        return gpu to spec
    }

    private fun getOrUploadSolidUnit(typeId: String): GpuSolidUnit? {
        solidModelCache[typeId]?.let { return it }
        val body = volumeBodies[typeId] ?: return null
        val gpu = GpuSolidUnit(body)
        solidModelCache[typeId] = gpu
        return gpu
    }

    private fun getOrBuildModReliefUnit(unit: CustomUnit, typeId: String): GpuModReliefUnit? {
        val key = "${unit.unitConfig?.name ?: typeId}|${unit.unitConfig?.configHash ?: 0}"
        if (modReliefCache.containsKey(key)) return modReliefCache[key]
        val built = runCatching {
            Rw3dModRelief.buildForCustomUnit(unit, unitAtlas)
        }.onFailure { error ->
            logger.warn("Failed to build 2D->3D relief model for mod unit {}", key, error)
        }.getOrNull()
        modReliefCache[key] = built
        return built
    }

    override fun mapPointerCoords(screenX: Float, screenY: Float, out: FloatArray): Boolean {
        if (!Rw3dConfig.enabled || out.size < 2) return false
        val sw = lastScreenW
        val sh = lastScreenH
        if (sw <= 1f || sh <= 1f) return false

        if (lastSidebarW > 0f && screenX >= sw - lastSidebarW) return false
        if (lastMinimapRight > lastMinimapLeft &&
            screenX in lastMinimapLeft..lastMinimapRight &&
            screenY in lastMinimapTop..lastMinimapBottom
        ) {
            return false
        }

        val initial = camera.screenToWorldOnGround(screenX, screenY, sw, sh, 0f) ?: return false
        val elev = landscape.elevationAt(initial.first, initial.second).coerceAtLeast(0f)
        val refined = if (elev > 0.25f) {
            camera.screenToWorldOnGround(screenX, screenY, sw, sh, elev) ?: initial
        } else {
            initial
        }
        val z = lastZoom.coerceAtLeast(0.05f)
        out[0] = (refined.first - lastViewX) * z
        out[1] = (refined.second - lastViewY) * z
        return out[0].isFinite() && out[1].isFinite()
    }

    override fun getViewportQuad(outWorldXY8: FloatArray): Boolean {
        if (!Rw3dConfig.enabled || outWorldXY8.size < 8) return false
        val sw = lastScreenW
        val sh = lastScreenH
        if (sw <= 1f || sh <= 1f) return false
        return camera.viewportGroundQuad(sw, sh, outWorldXY8)
    }

    override fun submitPlacementPreview(
        unitType: UnitType,
        worldX: Float,
        worldY: Float,
        radius: Float,
        canPlace: Boolean,
        engageRange: Float,
        footprintLeft: Float,
        footprintTop: Float,
        footprintRight: Float,
        footprintBottom: Float,
        hasFootprint: Boolean,
    ): Boolean {
        if (!Rw3dConfig.enabled) return false
        synchronized(previewLock) {
            if (pendingPreviews.size < 32) {
                pendingPreviews.add(
                    PlacementPreviewItem(
                        unitType = unitType,
                        worldX = worldX,
                        worldY = worldY,
                        radius = radius,
                        canPlace = canPlace,
                        engageRange = engageRange,
                        fpLeft = footprintLeft,
                        fpTop = footprintTop,
                        fpRight = footprintRight,
                        fpBottom = footprintBottom,
                        hasFootprint = hasFootprint,
                        submittedAtNanos = System.nanoTime(),
                    ),
                )
            }
        }
        return true
    }

    override fun clearPlacementPreviews() {
        synchronized(previewLock) { pendingPreviews.clear() }
    }

    override fun onAtomicDetonation(worldX: Float, worldY: Float, worldZ: Float) {
        if (!Rw3dConfig.enabled) return
        Rw3dEffects.spawnAtomicCloud(worldX, worldY, worldZ)
    }

    override fun onDrawWorld(
        game: GameLogic,
        renderList: Array<GameObject>,
        count: Int,
        unitIcons: Boolean,
        delta: Float,
    ): Boolean {
        if (!Rw3dConfig.enabled) return false
        ensureAssetsLoaded()

        val width = game.screenWidth.coerceAtLeast(1f)
        val height = game.screenHeight.coerceAtLeast(1f)
        val zoom = game.zoom.coerceAtLeast(0.15f)
        val centerX = game.viewpointX + game.halfScreenWidth / zoom
        val centerY = game.viewpointY + game.halfScreenHeight / zoom
        val seconds = game.gameTimeMillis / 1000f

        lastScreenW = width
        lastScreenH = height
        lastSidebarW = game.sidebarWidth
        lastViewX = game.viewpointX
        lastViewY = game.viewpointY
        lastZoom = zoom
        val mm = game.minimap?.minimapBoundsRect
        if (mm != null && mm.c > mm.a && mm.d > mm.b) {
            lastMinimapLeft = mm.a.toFloat()
            lastMinimapTop = mm.b.toFloat()
            lastMinimapRight = mm.c.toFloat()
            lastMinimapBottom = mm.d.toFloat()
        } else {
            lastMinimapLeft = 0f; lastMinimapTop = 0f; lastMinimapRight = 0f; lastMinimapBottom = 0f
        }

        camera.syncFromViewport(centerX, centerY, zoom, height)

        val nowNanos = System.nanoTime()
        val dtSec = if (lastFrameNanos == 0L) {
            (delta / 60f).coerceIn(0f, 0.1f)
        } else {
            ((nowNanos - lastFrameNanos) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.1f)
        }
        lastFrameNanos = nowNanos
        Rw3dEffects.updateAtomicClouds(dtSec)

        Rw3dGlStateGuard.withIsolatedState {
            flushPendingCleanup()
            lighting.ensureInitialized()
            landscape.sync(game.tileMap)
            if (lighting.isAvailable) {
                lighting.uploadMapTextures(landscape.mapBake, landscape.mapBakeRevision)
            }

            val vp = Rw3dGlStateGuard.lastViewport
            val fbW = vp[2].coerceAtLeast(1)
            val fbH = vp[3].coerceAtLeast(1)
            val vis = camera.visibleGroundBounds(width, height, margin = 220f)
            val visMinX = vis[0]; val visMinY = vis[1]; val visMaxX = vis[2]; val visMaxY = vis[3]

            Rw3dEffects.collectDynamicLights(
                lightBank, centerX, centerY, (camera.distance * 1.6f).coerceAtLeast(900f),
                landscape::elevationAt,
            )

            // 1. Directional sun shadow depth pass (1024 on tier 2, 2048 on tier 3, skipped on tier 1)
            if (lighting.isAvailable && Rw3dConfig.quality >= 1) {
                val shadowSpan = (camera.distance * 1.35f).coerceIn(800f, 3200f)
                lighting.renderShadowPass(centerX, centerY, shadowSpan, vp[0], vp[1], vp[2], vp[3]) {
                    GL11.glDisable(GL11.GL_CULL_FACE)
                    landscape.drawVisible(
                        lighting.shadowBoundsMinX, lighting.shadowBoundsMinY,
                        lighting.shadowBoundsMaxX, lighting.shadowBoundsMaxY,
                        LandscapePassMode.SHADOW_CLIFFS,
                    )
                    drawUnitsRaw(
                        renderList, count, seconds, forShadow = true,
                        minX = lighting.shadowBoundsMinX, minY = lighting.shadowBoundsMinY,
                        maxX = lighting.shadowBoundsMaxX, maxY = lighting.shadowBoundsMaxY,
                    )
                }
            }

            // 2. Upload live Fog of War visibility map (throttled to 10 Hz)
            if (lighting.isAvailable) {
                lighting.uploadFog(game.tileMap, game.gameTimeMillis.toLong())
            }

            // 3. Optional offscreen target for RW3D `post.frag` (SSAO + sharpening) on Quality 2 (Ultra)
            val usePost = lighting.isAvailable && Rw3dConfig.quality >= 2 && lighting.beginSceneTarget(fbW, fbH)

            // 4. Main color + depth pass:
            // CRITICAL for RW3D's scene.vert:
            // - GL_PROJECTION holds Projection * View
            // - GL_MODELVIEW holds ONLY the Model matrix (Identity for terrain/effects),
            //   so `world = (gl_ModelViewMatrix * gl_Vertex).xyz` stays in true world space!
            GL11.glDisable(GL11.GL_SCISSOR_TEST)
            GL11.glDisable(GL11.GL_LIGHTING)
            GL11.glDisable(GL11.GL_CULL_FACE)
            GL11.glEnable(GL11.GL_DEPTH_TEST)
            GL11.glDepthFunc(GL11.GL_LEQUAL)
            GL11.glDepthMask(true)
            GL11.glPolygonMode(
                GL11.GL_FRONT_AND_BACK,
                if (Rw3dConfig.wireframe) GL11.GL_LINE else GL11.GL_FILL,
            )

            GL11.glClearColor(0.08f, 0.12f, 0.16f, 1.0f)
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT or GL11.GL_DEPTH_BUFFER_BIT)

            GL11.glMatrixMode(GL11.GL_PROJECTION)
            GL11.glLoadMatrixf(camera.viewProjectionBuffer(width / height))
            GL11.glMatrixMode(GL11.GL_MODELVIEW)
            GL11.glLoadIdentity()

            if (lighting.isAvailable) {
                if (landscape.hasWater) {
                    lighting.beginGround(
                        camera.eyeX, camera.eyeY, camera.eyeZ,
                        seconds, landscape.worldWidth, landscape.worldHeight,
                        isSeabed = true,
                    )
                    landscape.drawVisible(visMinX, visMinY, visMaxX, visMaxY, LandscapePassMode.SEABED)
                }

                lighting.beginGround(
                    camera.eyeX, camera.eyeY, camera.eyeZ,
                    seconds, landscape.worldWidth, landscape.worldHeight,
                    isSeabed = false,
                )
                lighting.setDynamicLights(lightBank)
                landscape.drawVisible(visMinX, visMinY, visMaxX, visMaxY, LandscapePassMode.GROUND)

                lighting.beginHull(camera.eyeX, camera.eyeY, camera.eyeZ, seconds)
                lighting.setDynamicLights(lightBank)
                strideTracker.beginFrame()
                barrelTracker.beginFrame()
                drawUnitsRaw(renderList, count, seconds, forShadow = false, visMinX, visMinY, visMaxX, visMaxY, dtSec)
                lighting.endProgram()
            } else {
                GL11.glDisable(GL11.GL_TEXTURE_2D)
                landscape.drawVisible(visMinX, visMinY, visMaxX, visMaxY, LandscapePassMode.GROUND)
                drawUnitsRaw(renderList, count, seconds, forShadow = false, visMinX, visMinY, visMaxX, visMaxY)
            }

            // 5. 3D build blueprints, Fresnel shield domes, volumetric beams, tracers, atomic clouds, billboards
            GL11.glDisable(GL11.GL_TEXTURE_2D)
            GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL)
            drawBuildBlueprints(game, seconds, nowNanos)
            Rw3dEffects.drawShieldDomes(
                renderList, count, camera, seconds,
                visMinX, visMinY, visMaxX, visMaxY,
                landscape::elevationAt,
            )
            Rw3dEffects.drawProjectilesAndEffects(
                visMinX, visMinY, visMaxX, visMaxY,
                camera.eyeX, camera.eyeY, camera.eyeZ,
                landscape::elevationAt,
            )
            Rw3dEffects.drawAtomicClouds(camera, lighting, landscape::elevationAt)
            drawUnitOverlays(renderList, count)

            if (usePost) {
                lighting.endSceneTargetAndPost(fbW, fbH, camera.distance, Rw3dGlStateGuard.lastDrawFbo)
            }
        }
        return true
    }

    private fun drawUnitsRaw(
        renderList: Array<GameObject>,
        count: Int,
        seconds: Float,
        forShadow: Boolean,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        dtSec: Float = 0.016f,
    ) {
        val limit = count.coerceAtMost(renderList.size)
        val useHullShader = !forShadow && lighting.isAvailable
        val batchHulls = useHullShader && lighting.supportsInstancedFleet && !Rw3dConfig.unbatched && !Rw3dConfig.wireframe
        fleetBatcher.clear()

        if (forShadow) {
            Rw3dGpuMesh.beginShadowBatch()
        } else {
            Rw3dGpuMesh.beginCompactBatch()
        }
        var batchActive = true
        try {
            for (i in 0 until limit) {
                val unit = renderList[i] as? BaseUnit ?: continue
                val cullR = (unit.radius.takeIf { it > 1f } ?: 24f) + 64f
                if (unit.posX < minX - cullR || unit.posX > maxX + cullR ||
                    unit.posY < minY - cullR || unit.posY > maxY + cullR
                ) {
                    continue
                }

                val typeId = resolveTypeId(unit)
                val hasObjOverride = maybeLoadExternalObj(typeId)
                val rwm3Unit = if (!hasObjOverride) getOrUploadRwm3Unit(typeId) else null

                val groundZ = landscape.elevationAt(unit.posX, unit.posY)
                val baseZ = groundZ.coerceAtLeast(0f) + unit.posZ.coerceAtLeast(0f)
                val teamColor = unit.team?.let { PlayerTeam.getTeamColorArgbByIndex(it.teamColorId) } ?: 0xFF8899AA.toInt()
                val shieldAmt = if (unit.shield > 0f && unit.unitEnergyMax > 0f) {
                    (unit.shield / unit.unitEnergyMax).coerceIn(0f, 1f)
                } else {
                    0f
                }

                if (useHullShader) {
                    lighting.setTeamColor(teamColor)
                    lighting.setWrecked(unit.isDead)
                    lighting.setShieldCoat(shieldAmt, 0f)
                } else if (!forShadow) {
                    GL11.glColor3f(
                        ((teamColor ushr 16) and 0xFF) / 255f,
                        ((teamColor ushr 8) and 0xFF) / 255f,
                        (teamColor and 0xFF) / 255f,
                    )
                }

                if (rwm3Unit != null) {
                    if (!batchActive) {
                        if (forShadow) Rw3dGpuMesh.beginShadowBatch() else Rw3dGpuMesh.beginCompactBatch()
                        batchActive = true
                    }
                    if (useHullShader) {
                        lighting.setMotorFinish(rwm3Unit.motorKind, rwm3Unit.motorFinishY, 0.25f)
                        lighting.setSourcePaint(rwm3Unit.finishColorRgb)
                    }
                    drawRwm3Unit(
                        unit, rwm3Unit, baseZ, seconds, dtSec, forShadow,
                        teamColor = teamColor, shieldAmt = shieldAmt, batchHulls = batchHulls,
                    )
                    continue
                }

                // Fallback non-indexed / relief meshes manage their own client arrays
                if (batchActive) {
                    if (forShadow) Rw3dGpuMesh.endShadowBatch() else Rw3dGpuMesh.endCompactBatch()
                    batchActive = false
                }

                val solidUnit = if (!hasObjOverride) getOrUploadSolidUnit(typeId) else null
                if (solidUnit != null) {
                    if (useHullShader) {
                        lighting.setMotorFinish(solidUnit.motorKind, 0.2f, 0.25f)
                        lighting.setSourcePaint(0)
                    }
                    drawSolidUnit(unit, solidUnit, baseZ)
                    continue
                }

                // Third-party Mod unit automatic 2D -> 3D relief extrusion (`unitAtlas`)
                if (!hasObjOverride && unit is CustomUnit) {
                    val relief = getOrBuildModReliefUnit(unit, typeId)
                    if (relief != null) {
                        val atlasTex = if (useHullShader) unitAtlas.ensureUploaded() else 0
                        if (useHullShader) {
                            lighting.beginHull(camera.eyeX, camera.eyeY, camera.eyeZ, seconds, unitAtlasTexId = atlasTex)
                            lighting.setDynamicLights(lightBank)
                            lighting.setTeamColor(teamColor)
                            lighting.setWrecked(unit.isDead)
                            lighting.setShieldCoat(shieldAmt, 0f)
                            lighting.setMotorFinish(relief.motorKind, 0.2f, 0.25f)
                            lighting.setSourcePaint(0)
                        }
                        drawModReliefUnit(unit, relief, baseZ, forShadow)
                        if (useHullShader) {
                            lighting.beginHull(camera.eyeX, camera.eyeY, camera.eyeZ, seconds, unitAtlasTexId = 0)
                            lighting.setDynamicLights(lightBank)
                        }
                        continue
                    }
                }

                val (gpuModel, spec) = getOrBuildFallbackModel(unit, typeId)
                if (useHullShader) {
                    lighting.setMotorFinish(gpuModel.meshes.motorKind, 0.2f, 0.25f)
                    lighting.setSourcePaint(0)
                }

                GL11.glPushMatrix()
                GL11.glTranslatef(unit.posX, unit.posY, baseZ)

                GL11.glPushMatrix()
                GL11.glRotatef(unit.direction, 0f, 0f, 1f)
                gpuModel.hullGpu.draw()
                GL11.glPopMatrix()

                val turretGpu = gpuModel.turretGpu
                if (turretGpu != null) {
                    val turretParts = spec?.parts?.filter { it.kind == "turret" }.orEmpty()
                    if (turretParts.isNotEmpty() && unit is OrderableUnit && gpuModel.meshes.archetype == UnitArchetype.NAVAL_SHIP) {
                        for (tp in turretParts) {
                            val yaw = resolveTurretYaw(unit, tp.turretIndex)
                            GL11.glPushMatrix()
                            GL11.glRotatef(unit.direction, 0f, 0f, 1f)
                            GL11.glTranslatef(tp.y * 0.42f, tp.x * 0.42f, gpuModel.meshes.turretZ)
                            GL11.glRotatef(yaw - unit.direction, 0f, 0f, 1f)
                            turretGpu.draw()
                            GL11.glPopMatrix()
                        }
                    } else {
                        val yaw = resolveTurretYaw(unit, 0)
                        GL11.glPushMatrix()
                        GL11.glTranslatef(0f, 0f, gpuModel.meshes.turretZ)
                        GL11.glRotatef(yaw, 0f, 0f, 1f)
                        turretGpu.draw()
                        GL11.glPopMatrix()
                    }
                }

                val rotorGpu = gpuModel.rotorGpu
                if (rotorGpu != null) {
                    GL11.glPushMatrix()
                    GL11.glTranslatef(0f, 0f, gpuModel.meshes.turretZ)
                    GL11.glRotatef((seconds * 720f) % 360f, 0f, 0f, 1f)
                    rotorGpu.draw()
                    GL11.glPopMatrix()
                }

                GL11.glPopMatrix()
            }

            if (batchHulls && fleetBatcher.groupCount > 0) {
                if (!batchActive) {
                    Rw3dGpuMesh.beginCompactBatch()
                    batchActive = true
                }
                fleetBatcher.flush(lighting, lightBank, camera.eyeX, camera.eyeY, camera.eyeZ, seconds)
            }
        } finally {
            fleetBatcher.clear()
            if (batchActive) {
                if (forShadow) Rw3dGpuMesh.endShadowBatch() else Rw3dGpuMesh.endCompactBatch()
            }
        }
    }

    private fun drawModReliefUnit(
        unit: CustomUnit,
        relief: GpuModReliefUnit,
        baseZ: Float,
        forShadow: Boolean,
    ) {
        val hullYaw = if (relief.isStructure || unit.isBuildingUnit()) 0f else unit.direction + 90f
        if (forShadow) Rw3dGpuMesh.beginShadowBatch()
        try {
            GL11.glPushMatrix()
            GL11.glTranslatef(unit.posX, unit.posY, baseZ)
            GL11.glRotatef(hullYaw, 0f, 0f, 1f)
            if (forShadow) relief.hull.drawPositionOnlyInBatch() else relief.hull.draw()
            GL11.glPopMatrix()

            for (tp in relief.turrets) {
                val tYaw = resolveTurretYaw(unit, tp.turretIndex) + 90f
                val pose = if (!forShadow) barrelTracker.resolve(unit, tp.turretIndex, maxRecoil = 2.6f) else BarrelPose(0f, 0f)
                val rad = Math.toRadians(hullYaw.toDouble())
                val c = cos(rad).toFloat()
                val s = sin(rad).toFloat()
                val wx = unit.posX + tp.offsetX * c - tp.offsetY * s
                val wy = unit.posY + tp.offsetX * s + tp.offsetY * c

                GL11.glPushMatrix()
                GL11.glTranslatef(wx, wy, baseZ + tp.offsetZ)
                GL11.glRotatef(tYaw, 0f, 0f, 1f)
                if (pose.recoilOffset > 0.01f) {
                    GL11.glTranslatef(0f, pose.recoilOffset, 0f)
                }
                if (forShadow) tp.gpu.drawPositionOnlyInBatch() else tp.gpu.draw()
                GL11.glPopMatrix()
            }
        } finally {
            if (forShadow) Rw3dGpuMesh.endShadowBatch()
        }

        if (!forShadow && relief.hasLegs) {
            Rw3dStride.drawModCustomLegs(unit, baseZ, landscape::elevationAt)
        }
    }

    /**
     * Renders an authentic RW3D-1.4.7 full-color, full-material `RWM3` mesh with
     * animated turrets, barrel recoil/elevation, biped/spider leg gait, rotors,
     * and optional 48-instance batching for static hulls.
     */
    private fun drawRwm3Unit(
        unit: BaseUnit,
        rwm3Unit: GpuRwm3Unit,
        baseZ: Float,
        seconds: Float,
        dtSec: Float,
        forShadow: Boolean,
        teamColor: Int,
        shieldAmt: Float,
        batchHulls: Boolean,
    ) {
        val isBuilding = rwm3Unit.entry.isStructure || unit.isBuildingUnit()
        val hullYaw = if (isBuilding) 0f else unit.direction + 90f
        val (walkPhase, moveBlend) = if (!forShadow && !isBuilding) {
            strideTracker.sample(unit.objectId, unit.velocityX, unit.velocityY, dtSec)
        } else {
            0f to 0f
        }
        val legs = (unit as? CustomUnit)?.legInstances

        var matrixPushed = false
        fun ensurePushed() {
            if (!matrixPushed) {
                GL11.glPushMatrix()
                GL11.glTranslatef(unit.posX, unit.posY, baseZ)
                GL11.glRotatef(hullYaw, 0f, 0f, 1f)
                matrixPushed = true
            }
        }

        val parts = rwm3Unit.parts
        for (pIdx in parts.indices) {
            val gp = parts[pIdx]
            val part = gp.part
            when (part.kind) {
                Rwm3PartKind.HULL -> {
                    if (!forShadow && batchHulls) {
                        val key = FleetBatchKey(
                            meshId = rwm3Unit.entry.meshId,
                            partIndex = pIdx,
                            teamRgb = teamColor and 0xFFFFFF,
                            finishRgb = rwm3Unit.finishColorRgb and 0xFFFFFF,
                            motorKindBits = rwm3Unit.motorKind.toBits(),
                            motorFinishYBits = rwm3Unit.motorFinishY.toBits(),
                            wrecked = unit.isDead,
                            shieldBucket = (shieldAmt * 10f).toInt(),
                        )
                        fleetBatcher.enqueue(
                            key, gp.gpu, rwm3Unit.motorKind, rwm3Unit.motorFinishY, shieldAmt,
                            unit.posX, unit.posY, baseZ, hullYaw,
                        )
                    } else {
                        ensurePushed()
                        if (forShadow) gp.gpu.drawPositionOnlyInBatch() else gp.gpu.drawInCompactBatch()
                    }
                }
                Rwm3PartKind.TURRET -> {
                    ensurePushed()
                    val turretYaw = resolveTurretYaw(unit, part.turretIndex) + 90f
                    val relYaw = turretYaw - hullYaw
                    GL11.glPushMatrix()
                    GL11.glTranslatef(part.pivotX, part.pivotY, 0f)
                    GL11.glRotatef(relYaw, 0f, 0f, 1f)
                    GL11.glTranslatef(-part.pivotX, -part.pivotY, 0f)
                    if (forShadow) gp.gpu.drawPositionOnlyInBatch() else gp.gpu.drawInCompactBatch()
                    GL11.glPopMatrix()
                }
                Rwm3PartKind.BARREL -> {
                    ensurePushed()
                    val turretYaw = resolveTurretYaw(unit, part.turretIndex) + 90f
                    val relYaw = turretYaw - hullYaw
                    val pose = if (!forShadow) barrelTracker.resolve(unit, part.turretIndex) else BarrelPose(0f, 0f)
                    GL11.glPushMatrix()
                    GL11.glTranslatef(part.pivotX, part.pivotY, 0f)
                    GL11.glRotatef(relYaw, 0f, 0f, 1f)
                    if (pose.recoilOffset > 0.01f) {
                        // Forward in RWM3 is -Y, so recoil slides back along +Y
                        GL11.glTranslatef(0f, pose.recoilOffset, 0f)
                    }
                    if (kotlin.math.abs(pose.pitchDeg) > 0.25f) {
                        // Right-hand rule around +X: negative angle lifts -Y muzzle toward +Z
                        GL11.glTranslatef(0f, 0f, part.pivotZ)
                        GL11.glRotatef(-pose.pitchDeg, 1f, 0f, 0f)
                        GL11.glTranslatef(0f, 0f, -part.pivotZ)
                    }
                    GL11.glTranslatef(-part.pivotX, -part.pivotY, 0f)
                    if (forShadow) gp.gpu.drawPositionOnlyInBatch() else gp.gpu.drawInCompactBatch()
                    GL11.glPopMatrix()
                }
                Rwm3PartKind.SPINNER_Z -> {
                    ensurePushed()
                    val deg = Math.toDegrees((seconds * part.spinSpeed).toDouble()).toFloat() % 360f
                    GL11.glPushMatrix()
                    GL11.glTranslatef(part.pivotX, part.pivotY, 0f)
                    GL11.glRotatef(deg, 0f, 0f, 1f)
                    GL11.glTranslatef(-part.pivotX, -part.pivotY, 0f)
                    if (forShadow) gp.gpu.drawPositionOnlyInBatch() else gp.gpu.drawInCompactBatch()
                    GL11.glPopMatrix()
                }
                Rwm3PartKind.SPINNER_YZ -> {
                    ensurePushed()
                    val speed = if (part.spinSpeed > 1f) part.spinSpeed else 19f
                    val deg = Math.toDegrees((seconds * speed).toDouble()).toFloat() % 360f
                    GL11.glPushMatrix()
                    GL11.glTranslatef(0f, part.pivotX, part.pivotY)
                    GL11.glRotatef(deg, 1f, 0f, 0f)
                    GL11.glTranslatef(0f, -part.pivotX, -part.pivotY)
                    if (forShadow) gp.gpu.drawPositionOnlyInBatch() else gp.gpu.drawInCompactBatch()
                    GL11.glPopMatrix()
                }
                Rwm3PartKind.BIPED_LEG -> {
                    ensurePushed()
                    val lt = if (!forShadow && moveBlend > 0.001f) {
                        Rw3dStride.computeBipedLeg(walkPhase, part.stridePhase, part.strideAmp, moveBlend)
                    } else {
                        LegTransform(0f, 0f, 0f, 0f)
                    }
                    GL11.glPushMatrix()
                    GL11.glTranslatef(0f, lt.dy, lt.dz)
                    if (kotlin.math.abs(lt.pitchDeg) > 0.1f) {
                        GL11.glTranslatef(0f, 0f, part.pivotZ)
                        GL11.glRotatef(lt.pitchDeg, 1f, 0f, 0f)
                        GL11.glTranslatef(0f, 0f, -part.pivotZ)
                    }
                    if (forShadow) gp.gpu.drawPositionOnlyInBatch() else gp.gpu.drawInCompactBatch()
                    GL11.glPopMatrix()
                }
                Rwm3PartKind.SPIDER_LEG -> {
                    ensurePushed()
                    val legInst = if (legs != null && part.legIndex in legs.indices) legs[part.legIndex] else null
                    val lt = if (!forShadow && legInst != null) {
                        Rw3dStride.computeSpiderLeg(
                            unit.posX, unit.posY, hullYaw,
                            part.pivotX, part.pivotY,
                            legInst.x, legInst.y, legInst.height, legInst.moving,
                        )
                    } else if (!forShadow && moveBlend > 0.001f) {
                        Rw3dStride.computeBipedLeg(walkPhase, part.legIndex * 1.05f, 4.0f, moveBlend)
                    } else {
                        LegTransform(0f, 0f, 0f, 0f)
                    }
                    GL11.glPushMatrix()
                    GL11.glTranslatef(lt.dx * 0.45f, lt.dy * 0.45f, lt.dz)
                    if (forShadow) gp.gpu.drawPositionOnlyInBatch() else gp.gpu.drawInCompactBatch()
                    GL11.glPopMatrix()
                }
            }
        }

        if (matrixPushed) {
            GL11.glPopMatrix()
        }
    }

    /**
     * Renders a genuine high-detail multi-part `volumes.dat` 3D mesh.
     * In RW3D's `SOL3` convention, forward is `-Y` (corresponding to `unit.direction = -90°`).
     */
    private fun drawSolidUnit(unit: BaseUnit, solidUnit: GpuSolidUnit, baseZ: Float) {
        val isBuilding = solidUnit.body.isStructure || unit.isBuildingUnit()
        val hullYaw = if (isBuilding) 0f else unit.direction + 90f

        GL11.glPushMatrix()
        GL11.glTranslatef(unit.posX, unit.posY, baseZ)
        GL11.glRotatef(hullYaw, 0f, 0f, 1f)

        for (gp in solidUnit.parts) {
            val part = gp.part
            if (part.id < 0) {
                gp.gpu.draw()
            } else {
                val turretYaw = resolveTurretYaw(unit, part.id) + 90f
                val relYaw = turretYaw - hullYaw
                GL11.glPushMatrix()
                GL11.glTranslatef(part.px, part.py, 0f)
                GL11.glRotatef(relYaw, 0f, 0f, 1f)
                GL11.glTranslatef(-part.px, -part.py, 0f)
                gp.gpu.draw()
                GL11.glPopMatrix()
            }
        }

        GL11.glPopMatrix()
    }

    private fun resolveTurretYaw(unit: BaseUnit, turretIndex: Int): Float {
        val levels = unit.movementLevels
        if (levels != null && turretIndex >= 0 && turretIndex < levels.size) {
            return levels[turretIndex].targetX
        }
        return if (unit is OrderableUnit) unit.turretRotation else unit.direction
    }

    private fun drawBuildBlueprints(game: GameLogic, seconds: Float, nowNanos: Long) {
        val placements: List<PlacementPreviewItem> = synchronized(previewLock) {
            if (pendingPreviews.isEmpty()) {
                emptyList()
            } else {
                val copy = ArrayList(pendingPreviews)
                // Remove stale previews if UI stopped submitting (> 120ms); keep fresh ones for this frame only
                pendingPreviews.clear()
                copy.filter { nowNanos - it.submittedAtNanos <= 120_000_000L }
            }
        }
        val activeList = BuildPreview.activePreviews
        val activeCount = activeList.size
        if (placements.isEmpty() && activeCount == 0) return

        val prevBlend = GL11.glIsEnabled(GL11.GL_BLEND)
        val prevDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK)
        GL11.glEnable(GL11.GL_BLEND)
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA)
        GL11.glDepthMask(false)

        try {
            // Queued BuildPreview blueprints (cyan holographic)
            if (activeCount > 0) {
                val elements = activeList.elements
                for (i in 0 until activeCount) {
                    val bp = elements[i] as? BuildPreview ?: continue
                    if (bp.isDead || bp.placingTeam !== game.playerTeam) continue
                    if (bp.forceDraw && !bp.wasEverPlaceable) continue
                    val ut = bp.unitType ?: continue
                    val typeId = resolveTypeId(ut, bp.previewUnitLevel)
                    val gz = landscape.elevationAt(bp.worldX, bp.worldY).coerceAtLeast(0f)
                    drawGhostModel(typeId, bp.worldX, bp.worldY, gz, 18f, seconds, 0.18f, 0.85f, 1.0f, 0.46f)
                    drawGroundFootprintBox(bp.worldX, bp.worldY, 18f, gz + 0.6f, 0.18f, 0.85f, 1.0f, 0.72f)
                }
            }

            // Active hover placement previews (green = valid, red = blocked)
            for (p in placements) {
                val r = if (p.canPlace) 0.20f else 1.0f
                val g = if (p.canPlace) 0.96f else 0.24f
                val b = if (p.canPlace) 0.48f else 0.20f
                val gz = landscape.elevationAt(p.worldX, p.worldY).coerceAtLeast(0f)
                val typeId = resolveTypeId(p.unitType, 1)
                drawGhostModel(typeId, p.worldX, p.worldY, gz, p.radius.coerceAtLeast(12f), seconds, r, g, b, 0.50f)

                if (p.hasFootprint) {
                    drawWorldRectOutline(p.fpLeft, p.fpTop, p.fpRight, p.fpBottom, gz + 0.7f, r, g, b, 0.88f)
                } else {
                    drawGroundFootprintBox(p.worldX, p.worldY, p.radius.coerceAtLeast(12f), gz + 0.7f, r, g, b, 0.88f)
                }
                if (p.engageRange > 30f) {
                    drawGroundCircle(p.worldX, p.worldY, p.engageRange, gz + 0.6f, r, g, b, 0.42f, segments = 48)
                }
            }
        } finally {
            lighting.endProgram()
            GL11.glDepthMask(prevDepthMask)
            if (!prevBlend) GL11.glDisable(GL11.GL_BLEND)
        }
    }

    private fun drawGhostModel(
        typeId: String,
        worldX: Float,
        worldY: Float,
        baseZ: Float,
        fallbackRadius: Float,
        seconds: Float,
        r: Float, g: Float, b: Float,
        opacity: Float,
    ) {
        val rwm3Unit = getOrUploadRwm3Unit(typeId)
        val useGhost = lighting.beginGhost(camera.eyeX, camera.eyeY, camera.eyeZ, seconds, r, g, b, opacity)
        if (!useGhost) {
            GL11.glColor4f(r, g, b, opacity)
        }

        GL11.glPushMatrix()
        GL11.glTranslatef(worldX, worldY, baseZ)
        if (rwm3Unit != null) {
            if (!rwm3Unit.entry.isStructure) GL11.glRotatef(0f, 0f, 0f, 1f)
            Rw3dGpuMesh.beginCompactBatch()
            try {
                for (gp in rwm3Unit.parts) {
                    gp.gpu.drawInCompactBatch()
                }
            } finally {
                Rw3dGpuMesh.endCompactBatch()
            }
        } else {
            val solid = getOrUploadSolidUnit(typeId)
            if (solid != null) {
                for (gp in solid.parts) {
                    gp.gpu.draw()
                }
            } else {
                // Lightweight fallback wireframe box outline
                drawGroundFootprintBox(0f, 0f, fallbackRadius, 10f, r, g, b, opacity)
            }
        }
        GL11.glPopMatrix()
        if (useGhost) lighting.endProgram()
    }

    private fun drawWorldRectOutline(
        left: Float, top: Float, right: Float, bottom: Float, z: Float,
        r: Float, g: Float, b: Float, a: Float,
    ) {
        GL11.glColor4f(r, g, b, a)
        GL11.glBegin(GL11.GL_LINE_LOOP)
        GL11.glVertex3f(left, top, z)
        GL11.glVertex3f(right, top, z)
        GL11.glVertex3f(right, bottom, z)
        GL11.glVertex3f(left, bottom, z)
        GL11.glEnd()
    }

    private fun drawGroundFootprintBox(
        cx: Float, cy: Float, halfSpan: Float, z: Float,
        r: Float, g: Float, b: Float, a: Float,
    ) {
        drawWorldRectOutline(cx - halfSpan, cy - halfSpan, cx + halfSpan, cy + halfSpan, z, r, g, b, a)
    }

    private fun drawGroundCircle(
        cx: Float, cy: Float, radius: Float, z: Float,
        r: Float, g: Float, b: Float, a: Float,
        segments: Int,
    ) {
        GL11.glColor4f(r, g, b, a)
        GL11.glBegin(GL11.GL_LINE_LOOP)
        for (s in 0 until segments) {
            val ang = (s.toDouble() / segments) * 2.0 * PI
            GL11.glVertex3f(cx + cos(ang).toFloat() * radius, cy + sin(ang).toFloat() * radius, z)
        }
        GL11.glEnd()
    }

    private fun drawUnitOverlays(renderList: Array<GameObject>, count: Int) {
        val limit = count.coerceAtMost(renderList.size)
        val rx = camera.rightX; val ry = camera.rightY; val rz = camera.rightZ
        val ux = camera.upX; val uy = camera.upY; val uz = camera.upZ

        for (i in 0 until limit) {
            val unit = renderList[i] as? BaseUnit ?: continue
            if (unit.isDead) continue
            val radius = (unit.radius.takeIf { it > 1f } ?: 14f)
            val groundZ = landscape.elevationAt(unit.posX, unit.posY).coerceAtLeast(0f)

            if (unit.isSelected) {
                drawGroundCircle(unit.posX, unit.posY, radius * 1.25f, groundZ + 0.8f, 0.18f, 0.96f, 0.45f, 1f, segments = 24)
            }

            val showHealth = unit.maxHealth > 0f && (unit.isSelected || unit.currentHealth < unit.maxHealth)
            val showShield = unit.unitEnergyMax > 0f && unit.shield > 0f && (unit.isSelected || unit.shield < unit.unitEnergyMax)
            if (showHealth || showShield) {
                val barW = (radius * 1.9f).coerceIn(18f, 70f)
                val barH = 3.2f
                val cx = unit.posX
                val cy = unit.posY
                val baseZ = groundZ + unit.posZ.coerceAtLeast(0f) + (radius * 1.4f).coerceIn(18f, 68f)

                if (showHealth) {
                    val frac = (unit.currentHealth / unit.maxHealth).coerceIn(0f, 1f)
                    val hr: Float; val hg: Float; val hb: Float
                    when {
                        frac > 0.5f -> { hr = 0.22f; hg = 0.90f; hb = 0.36f }
                        frac > 0.25f -> { hr = 0.96f; hg = 0.78f; hb = 0.18f }
                        else -> { hr = 0.95f; hg = 0.24f; hb = 0.20f }
                    }
                    drawBillboardBar(cx, cy, baseZ, barW, barH, frac, rx, ry, rz, ux, uy, uz, hr, hg, hb)
                }

                if (showShield) {
                    val sFrac = (unit.shield / unit.unitEnergyMax).coerceIn(0f, 1f)
                    val shieldOffset = barH + 1.4f
                    val scx = cx + ux * shieldOffset
                    val scy = cy + uy * shieldOffset
                    val scz = baseZ + uz * shieldOffset
                    drawBillboardBar(scx, scy, scz, barW, barH * 0.72f, sFrac, rx, ry, rz, ux, uy, uz, 0.25f, 0.78f, 1.0f)
                }
            }
        }
    }

    private fun drawBillboardBar(
        cx: Float, cy: Float, cz: Float,
        barW: Float, barH: Float, fillFrac: Float,
        rx: Float, ry: Float, rz: Float,
        ux: Float, uy: Float, uz: Float,
        r: Float, g: Float, b: Float,
    ) {
        val hw = barW * 0.5f
        val fillX = -hw + barW * fillFrac
        val pad = 0.35f
        // Slight offset toward camera for filled strip so it avoids z-fighting the background quad
        val bx = camera.backX * 0.15f
        val by = camera.backY * 0.15f
        val bz = camera.backZ * 0.15f

        GL11.glBegin(GL11.GL_QUADS)
        GL11.glColor3f(0.06f, 0.08f, 0.10f)
        GL11.glVertex3f(cx - rx * hw, cy - ry * hw, cz - rz * hw)
        GL11.glVertex3f(cx + rx * hw, cy + ry * hw, cz + rz * hw)
        GL11.glVertex3f(cx + rx * hw + ux * barH, cy + ry * hw + uy * barH, cz + rz * hw + uz * barH)
        GL11.glVertex3f(cx - rx * hw + ux * barH, cy - ry * hw + uy * barH, cz - rz * hw + uz * barH)

        val y0 = pad
        val y1 = (barH - pad).coerceAtLeast(pad)
        GL11.glColor3f(r, g, b)
        GL11.glVertex3f(cx + bx - rx * hw + ux * y0, cy + by - ry * hw + uy * y0, cz + bz - rz * hw + uz * y0)
        GL11.glVertex3f(cx + bx + rx * fillX + ux * y0, cy + by + ry * fillX + uy * y0, cz + bz + rz * fillX + uz * y0)
        GL11.glVertex3f(cx + bx + rx * fillX + ux * y1, cy + by + ry * fillX + uy * y1, cz + bz + rz * fillX + uz * y1)
        GL11.glVertex3f(cx + bx - rx * hw + ux * y1, cy + by - ry * hw + uy * y1, cz + bz - rz * hw + uz * y1)
        GL11.glEnd()
    }

    override fun onMouseButton(button: Int, x: Float, y: Float, pressed: Boolean): Boolean {
        if (!Rw3dConfig.enabled) return false
        if (button == SLICK_MOUSE_MIDDLE) {
            middleDragging = pressed
            lastDragX = x
            lastDragY = y
            return true
        }
        return false
    }

    override fun onMouseDragged(oldX: Float, oldY: Float, newX: Float, newY: Float): Boolean {
        if (!Rw3dConfig.enabled || !middleDragging) return false
        camera.orbit(newX - lastDragX, newY - lastDragY)
        lastDragX = newX
        lastDragY = newY
        return true
    }

    override fun onMouseWheel(change: Int): Boolean {
        if (!Rw3dConfig.enabled) return false
        camera.zoomWheel(change)
        return true
    }

    override fun onKeyPressed(key: Int): Boolean = when (key) {
        SLICK_KEY_F8 -> {
            val nowEnabled = Rw3dConfig.toggleEnabled()
            logger.info("RW3D 3D mode toggled: {}", if (nowEnabled) "ON" else "OFF")
            true
        }
        SLICK_KEY_F6 -> {
            if (!Rw3dConfig.enabled) false else {
                val q = Rw3dConfig.cycleQuality()
                logger.info("RW3D quality preset: {}", q)
                true
            }
        }
        SLICK_KEY_F7 -> {
            if (!Rw3dConfig.enabled) false else {
                val wire = Rw3dConfig.toggleWireframe()
                logger.info("RW3D wireframe toggled: {}", if (wire) "ON" else "OFF")
                true
            }
        }
        SLICK_KEY_F9 -> {
            if (!Rw3dConfig.enabled) false else {
                camera.reset()
                logger.info("RW3D camera reset")
                true
            }
        }
        else -> false
    }

    override fun onShutdown() {
        middleDragging = false
        pendingCleanup = true
    }

    companion object {
        private val UPGRADE_SUFFIX_REGEX = Regex("t[12]$")
        private const val SLICK_MOUSE_MIDDLE = 2
        private const val SLICK_KEY_F6 = 0x40
        private const val SLICK_KEY_F7 = 0x41
        private const val SLICK_KEY_F8 = 0x42
        private const val SLICK_KEY_F9 = 0x43
    }
}
