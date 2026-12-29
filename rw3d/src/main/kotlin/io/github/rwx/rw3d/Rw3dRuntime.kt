package io.github.rwx.rw3d

import com.corrodinggames.rts.game.GameLogic
import com.corrodinggames.rts.game.PlayerTeam
import com.corrodinggames.rts.game.units.BaseUnit
import com.corrodinggames.rts.game.units.OrderableUnit
import com.corrodinggames.rts.gameFramework.GameObject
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
    private val rwm3Units = HashMap<Int, GpuRwm3Unit?>()
    private val solidModelCache = HashMap<String, GpuSolidUnit>()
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
        modelCache.values.forEach { it.dispose() }
        modelCache.clear()
        objExistsCache.clear()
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

    private fun resolveTypeId(unit: BaseUnit): String {
        val ut = runCatching { unit.getUnitType() }.getOrNull() ?: return ""
        val base = runCatching { ut.getUnitTypeDescriptionShort() }.getOrNull()?.trim()?.lowercase(Locale.ROOT).orEmpty()
            .ifEmpty { runCatching { ut.getUnitTypeId() }.getOrNull()?.trim()?.lowercase(Locale.ROOT).orEmpty() }
        if (base.isEmpty()) return ""
        val techLevel = runCatching { unit.getTechLevel() }.getOrDefault(1)
        if (techLevel in 2..3 && rwm3Catalog.isNotEmpty()) {
            val upgradedKey = "${base.replaceFirst(UPGRADE_SUFFIX_REGEX, "")}t$techLevel"
            if (Rw3dRwm3Loader.resolveEntry(rwm3Catalog, upgradedKey) != null) {
                return upgradedKey
            }
        }
        return base
    }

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

        Rw3dGlStateGuard.withIsolatedState {
            flushPendingCleanup()
            lighting.ensureInitialized()
            landscape.sync(game.tileMap)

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
                drawUnitsRaw(renderList, count, seconds, forShadow = false, visMinX, visMinY, visMaxX, visMaxY)
                lighting.endProgram()
            } else {
                GL11.glDisable(GL11.GL_TEXTURE_2D)
                landscape.drawVisible(visMinX, visMinY, visMaxX, visMaxY, LandscapePassMode.GROUND)
                drawUnitsRaw(renderList, count, seconds, forShadow = false, visMinX, visMinY, visMaxX, visMaxY)
            }

            // 5. 3D tracer projectiles, lasers, nano build sparks, flares, selection rings, and HP bars
            GL11.glDisable(GL11.GL_TEXTURE_2D)
            GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL)
            Rw3dEffects.drawProjectilesAndEffects(visMinX, visMinY, visMaxX, visMaxY, landscape::elevationAt)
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
    ) {
        val limit = count.coerceAtMost(renderList.size)
        val useHullShader = !forShadow && lighting.isAvailable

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

                if (useHullShader) {
                    val teamColor = unit.team?.let { PlayerTeam.getTeamColorArgbByIndex(it.teamColorId) } ?: 0xFF8899AA.toInt()
                    lighting.setTeamColor(teamColor)
                    lighting.setWrecked(unit.isDead)
                    val shieldAmt = if (unit.shield > 0f && unit.maxHealth > 0f) {
                        (unit.shield / unit.maxHealth).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    lighting.setShieldCoat(shieldAmt, 0f)
                } else if (!forShadow) {
                    val teamColor = unit.team?.let { PlayerTeam.getTeamColorArgbByIndex(it.teamColorId) } ?: 0xFF8899AA.toInt()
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
                    drawRwm3Unit(unit, rwm3Unit, baseZ, seconds, forShadow)
                    continue
                }

                // Fallback non-indexed meshes manage their own client arrays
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
        } finally {
            if (batchActive) {
                if (forShadow) Rw3dGpuMesh.endShadowBatch() else Rw3dGpuMesh.endCompactBatch()
            }
        }
    }

    /**
     * Renders an authentic RW3D-1.4.7 full-color, full-material `RWM3` mesh with
     * animated turrets and rotors. Forward axis in RWM3 is `-Y` (`unit.direction = -90°`).
     */
    private fun drawRwm3Unit(
        unit: BaseUnit,
        rwm3Unit: GpuRwm3Unit,
        baseZ: Float,
        seconds: Float,
        forShadow: Boolean,
    ) {
        val isBuilding = rwm3Unit.entry.isStructure || unit.isBuildingUnit()
        val hullYaw = if (isBuilding) 0f else unit.direction + 90f

        GL11.glPushMatrix()
        GL11.glTranslatef(unit.posX, unit.posY, baseZ)
        GL11.glRotatef(hullYaw, 0f, 0f, 1f)

        for (gp in rwm3Unit.parts) {
            val part = gp.part
            when (part.kind) {
                Rwm3PartKind.HULL -> {
                    if (forShadow) gp.gpu.drawPositionOnlyInBatch() else gp.gpu.drawInCompactBatch()
                }
                Rwm3PartKind.TURRET -> {
                    val turretYaw = resolveTurretYaw(unit, part.turretIndex) + 90f
                    val relYaw = turretYaw - hullYaw
                    GL11.glPushMatrix()
                    GL11.glTranslatef(part.pivotX, part.pivotY, 0f)
                    GL11.glRotatef(relYaw, 0f, 0f, 1f)
                    GL11.glTranslatef(-part.pivotX, -part.pivotY, 0f)
                    if (forShadow) gp.gpu.drawPositionOnlyInBatch() else gp.gpu.drawInCompactBatch()
                    GL11.glPopMatrix()
                }
                Rwm3PartKind.SPINNER_Z -> {
                    val deg = Math.toDegrees((seconds * part.spinSpeed).toDouble()).toFloat() % 360f
                    GL11.glPushMatrix()
                    GL11.glTranslatef(part.pivotX, part.pivotY, 0f)
                    GL11.glRotatef(deg, 0f, 0f, 1f)
                    GL11.glTranslatef(-part.pivotX, -part.pivotY, 0f)
                    if (forShadow) gp.gpu.drawPositionOnlyInBatch() else gp.gpu.drawInCompactBatch()
                    GL11.glPopMatrix()
                }
                Rwm3PartKind.SPINNER_YZ -> {
                    val speed = if (part.spinSpeed > 1f) part.spinSpeed else 19f
                    val deg = Math.toDegrees((seconds * speed).toDouble()).toFloat() % 360f
                    GL11.glPushMatrix()
                    GL11.glTranslatef(0f, part.pivotX, part.pivotY)
                    GL11.glRotatef(deg, 1f, 0f, 0f)
                    GL11.glTranslatef(0f, -part.pivotX, -part.pivotY)
                    if (forShadow) gp.gpu.drawPositionOnlyInBatch() else gp.gpu.drawInCompactBatch()
                    GL11.glPopMatrix()
                }
            }
        }

        GL11.glPopMatrix()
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

    private fun drawUnitOverlays(renderList: Array<GameObject>, count: Int) {
        val limit = count.coerceAtMost(renderList.size)
        for (i in 0 until limit) {
            val unit = renderList[i] as? BaseUnit ?: continue
            if (unit.isDead) continue
            val radius = (unit.radius.takeIf { it > 1f } ?: 14f)
            val groundZ = landscape.elevationAt(unit.posX, unit.posY).coerceAtLeast(0f)

            if (unit.isSelected) {
                GL11.glColor3f(0.18f, 0.96f, 0.45f)
                GL11.glBegin(GL11.GL_LINE_LOOP)
                val segs = 24
                for (s in 0 until segs) {
                    val a = (s.toDouble() / segs) * 2.0 * PI
                    GL11.glVertex3f(
                        unit.posX + cos(a).toFloat() * radius * 1.25f,
                        unit.posY + sin(a).toFloat() * radius * 1.25f,
                        groundZ + 0.8f,
                    )
                }
                GL11.glEnd()
            }

            if (unit.maxHealth > 0f && (unit.isSelected || unit.currentHealth < unit.maxHealth)) {
                val frac = (unit.currentHealth / unit.maxHealth).coerceIn(0f, 1f)
                val barW = (radius * 1.9f).coerceIn(18f, 70f)
                val barH = 3.2f
                val barZ = groundZ + unit.posZ.coerceAtLeast(0f) + (radius * 1.4f).coerceIn(18f, 68f)
                val x0 = unit.posX - barW * 0.5f
                val x1 = x0 + barW
                val xFill = x0 + barW * frac
                val y = unit.posY

                GL11.glColor3f(0.08f, 0.10f, 0.12f)
                GL11.glBegin(GL11.GL_QUADS)
                GL11.glVertex3f(x0, y, barZ)
                GL11.glVertex3f(x1, y, barZ)
                GL11.glVertex3f(x1, y, barZ + barH)
                GL11.glVertex3f(x0, y, barZ + barH)
                GL11.glEnd()

                if (frac > 0.5f) {
                    GL11.glColor3f(0.22f, 0.90f, 0.36f)
                } else if (frac > 0.25f) {
                    GL11.glColor3f(0.96f, 0.78f, 0.18f)
                } else {
                    GL11.glColor3f(0.95f, 0.24f, 0.20f)
                }
                GL11.glBegin(GL11.GL_QUADS)
                GL11.glVertex3f(x0, y - 0.1f, barZ + 0.4f)
                GL11.glVertex3f(xFill, y - 0.1f, barZ + 0.4f)
                GL11.glVertex3f(xFill, y - 0.1f, barZ + barH - 0.4f)
                GL11.glVertex3f(x0, y - 0.1f, barZ + barH - 0.4f)
                GL11.glEnd()
            }
        }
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
