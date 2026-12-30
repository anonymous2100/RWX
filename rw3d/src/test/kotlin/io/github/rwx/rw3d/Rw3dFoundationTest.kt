package io.github.rwx.rw3d

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Rw3dFoundationTest {
    @Test
    fun parsesAllModelsFromModelsTxt() {
        val catalog = Rw3dAssetLoader.loadModelsCatalog()
        assertEquals(171, catalog.size, "Expected all 171 unit entries from models.txt")

        val tank = assertNotNull(catalog["tank"])
        assertEquals("res/drawable/tank2.png", tank.image)
        assertTrue(tank.parts.any { it.kind == "turret" })

        val expTank = assertNotNull(catalog["experimentaltank"])
        assertEquals(8, expTank.parts.count { it.kind == "turret" })

        val expSpider = assertNotNull(catalog["experimentalspider"])
        assertEquals(6, expSpider.parts.count { it.kind == "leg" })
        assertEquals(5, expSpider.parts.count { it.kind == "turret" })

        assertNotNull(catalog["commandcenter"])
    }

    @Test
    fun readsSol3VolumesDatHeaderAndAllBodies() {
        val header = Rw3dAssetLoader.readVolumesHeader()
        assertEquals(Rw3dAssetLoader.SOL3_MAGIC, header.magic)
        assertEquals("aabeamgunship", header.firstEntryName)
        assertTrue(header.firstEntryKind.isNotEmpty())

        val all = Rw3dVolumes.loadAll()
        assertTrue(all.size > 100, "Expected >100 SOL3 bodies, got ${all.size}")
        for (unitKey in listOf("tank", "builder", "commandcenter", "battleship")) {
            val body = assertNotNull(all[unitKey], "Missing SOL3 body $unitKey")
            assertTrue(body.reach > 0f)
            val builtParts = body.buildPartMeshes()
            assertTrue(builtParts.isNotEmpty(), "$unitKey must produce material part meshes")
            for ((_, partMesh) in builtParts) {
                assertTrue(partMesh.triangleCount > 0)
                assertTrue(partMesh.positions.all { it.isFinite() })
                assertTrue(partMesh.normals.all { it.isFinite() })
                assertTrue(partMesh.props.all { it.isFinite() })
            }
        }
        assertNotNull(all["aabeamgunship"])
    }

    @Test
    fun parsesWavefrontObjWithQuadsAndNegativeIndicesAndRegistersOverride() {
        val obj = """
            # simple pyramid/box sample
            v -1 0 -1
            v 1 0 -1
            v 1 0 1
            v -1 0 1
            v 0 2 0
            f 1 2 3 4
            f -5 -4 -1
            f 2 3 5
            f 3 4 5
            f 4 1 5
        """.trimIndent()
        val mesh = Rw3dObjLoader.parse(obj, scale = 10f)
        assertEquals(6, mesh.triangleCount, "1 quad (2 tris) + 4 side tris = 6 tris")
        assertTrue(mesh.positions.all { it.isFinite() })
        assertTrue(mesh.normals.all { it.isFinite() })
        assertEquals(mesh.vertexCount * 3, mesh.props.size)
        assertEquals(mesh.vertexCount * 4, mesh.plateUv.size)

        try {
            Rw3dUnitModels.registerObjHull("test_custom_obj_unit", obj, scale = 10f)
            val override = Rw3dUnitModels.buildUnitMeshes("test_custom_obj_unit", null, 12f, false, false)
            assertEquals(6, override.hull.triangleCount)
        } finally {
            Rw3dUnitModels.clearCustomModels()
        }
    }

    @Test
    fun dynamicLightBankCapsAtSixBrightestLights() {
        val bank = DynamicLightBank()
        for (i in 1..10) {
            bank.add(i * 10f, 0f, 5f, 100f, 1f, 0.5f, 0.2f, strength = i.toFloat())
        }
        assertEquals(DynamicLightBank.MAX_LIGHTS, bank.count)
        for (i in 0 until bank.count) {
            assertTrue(bank[i].strength >= 5f, "Weakest lights should have been evicted, found ${bank[i].strength}")
        }
    }

    @Test
    fun loadsCoreShadersAndNoiseTextures() {
        val shaders = listOf("common.glsl", "scene.vert", "fleet.vert", "hull.frag", "ground.frag", "post.frag")
        for (shader in shaders) {
            val text = Rw3dAssetLoader.loadMaterialText(shader)
            assertTrue(text.isNotBlank(), "Shader $shader should not be blank")
        }
        assertEquals(4_194_304, Rw3dAssetLoader.loadMaterialBytes("bed.bin").size)
        assertEquals(4_194_304, Rw3dAssetLoader.loadMaterialBytes("strata.bin").size)
    }

    @Test
    fun composesGlslProgramsAndGeneratesDeterministicNoise() {
        for (name in listOf("ground", "seabed", "hull", "fleet", "post")) {
            val vert = Rw3dLighting.composeVertexSource(name)
            val frag = Rw3dLighting.composeFragmentSource(name)
            assertTrue(vert.contains("void main()"), "$name vertex shader must contain main()")
            assertTrue(frag.contains("void main()"), "$name fragment shader must contain main()")
            if (name == "fleet") {
                assertTrue(frag.contains("const vec3 sourceUV=vec3(0.);"))
            }
        }
        val noiseA = Rw3dLighting.generateSurfaceNoise(64)
        val noiseB = Rw3dLighting.generateSurfaceNoise(64)
        assertEquals(64 * 64 * 3, noiseA.size)
        assertTrue(noiseA.contentEquals(noiseB), "Surface noise must be deterministic")
    }

    @Test
    fun buildsTerrainGridWithCorrectElevationAndNormals() {
        val cols = 12
        val rows = 12
        val flags = IntArray(cols * rows)
        for (y in 0 until rows) {
            for (x in 0 until cols) {
                flags[y * cols + x] = when {
                    x < 3 -> TerrainGrid.FLAG_WATER
                    x >= 9 -> TerrainGrid.FLAG_CLIFF
                    else -> 0
                }
            }
        }
        val grid = TerrainGrid.fromFlags(cols, rows, dx = 20f, dy = 20f, flags = flags)
        assertTrue(grid.hasWater)

        val zWater = grid.elevationAt(10f, 120f)
        val zLand = grid.elevationAt(120f, 120f)
        val zCliff = grid.elevationAt(210f, 120f)
        assertTrue(zWater < zLand, "Water ($zWater) should sit below land ($zLand)")
        assertTrue(zLand < zCliff, "Land ($zLand) should sit below cliff ($zCliff)")

        val mesh = grid.toMeshData()
        assertEquals((cols - 1) * (rows - 1) * 6, mesh.vertexCount)
        assertTrue(mesh.positions.all { it.isFinite() })
        assertTrue(mesh.props.all { it.isFinite() })
        val n = grid.normalAt(5, 5)
        val nLen = sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2])
        assertTrue(abs(nLen - 1f) < 1e-4f, "Normal length should be ~1.0, got $nLen")
    }

    @Test
    fun buildsAllProceduralUnitModelArchetypes() {
        val catalog = Rw3dAssetLoader.loadModelsCatalog()
        val sampleUnits = listOf(
            Triple("tank", false, false),
            Triple("experimentaltank", false, false),
            Triple("artillery", false, false),
            Triple("hovertank", false, false),
            Triple("gunship", false, true),
            Triple("helicopter", false, true),
            Triple("missileairship", false, true),
            Triple("battleship", false, false),
            Triple("attacksubmarine", false, false),
            Triple("mechgun", false, false),
            Triple("experimentalspider", false, false),
            Triple("commandcenter", true, false),
            Triple("landfactory", true, false),
            Triple("extractor", true, false),
            Triple("turret", true, false),
            Triple("unknown_mod_unit_xyz", false, false),
        )
        for ((id, isBuilding, isFlying) in sampleUnits) {
            val model = Rw3dUnitModels.buildUnitMeshes(id, catalog[id], 16f, isBuilding, isFlying)
            assertTrue(model.hull.triangleCount > 0, "$id hull must have triangles")
            assertEquals(model.hull.vertexCount * 3, model.hull.props.size, "$id props length mismatch")
            assertEquals(model.hull.vertexCount * 4, model.hull.plateUv.size, "$id plateUv length mismatch")
            assertEquals(model.hull.vertexCount * 3, model.hull.localPos.size, "$id localPos length mismatch")
            assertTrue(model.hull.positions.all { it.isFinite() }, "$id positions must be finite")
            assertTrue(model.hull.normals.all { it.isFinite() }, "$id normals must be finite")
            model.turret?.let { t ->
                assertTrue(t.triangleCount > 0, "$id turret must have triangles")
                assertTrue(t.positions.all { it.isFinite() }, "$id turret positions must be finite")
            }
            model.rotor?.let { r ->
                assertTrue(r.triangleCount > 0, "$id rotor must have triangles")
            }
        }
    }

    @Test
    fun cameraMatricesAndGroundRaycastWorkAccurately() {
        val cam = Rw3dCamera()
        cam.syncFromViewport(centerWorldX = 640f, centerWorldY = 480f, zoom2d = 1.0f, viewportHeight = 800f)
        val proj = cam.buildPerspectiveMatrix(16f / 9f)
        val view = cam.buildViewMatrix()
        assertTrue(proj.all { it.isFinite() }, "Projection matrix must contain only finite values")
        assertTrue(view.all { it.isFinite() }, "View matrix must contain only finite values")

        val picked = assertNotNull(cam.screenToWorldOnGround(640f, 400f, 1280f, 800f, 0f))
        assertTrue(abs(picked.first - 640f) < 1.0f, "Expected picked X ~640, got ${picked.first}")
        assertTrue(abs(picked.second - 480f) < 1.0f, "Expected picked Y ~480, got ${picked.second}")

        // Verify left-handed 2D world orientation matches RWX minimap 1:1 (no horizontal mirror)
        val aspect = 16f / 9f
        val eastNdc = cam.projectToNdc(640f + 50f, 480f, 0f, aspect)
        val northNdc = cam.projectToNdc(640f, 480f - 50f, 0f, aspect)
        val upNdc = cam.projectToNdc(640f, 480f, 50f, aspect)
        assertTrue(eastNdc[0] > 0f, "East (+X) must project to RIGHT (ndc.x > 0), got ${eastNdc[0]}")
        assertTrue(northNdc[1] > 0f, "North (-Y) must project to TOP (ndc.y > 0), got ${northNdc[1]}")
        assertTrue(upNdc[1] > 0f, "Sky (+Z) must project UP (ndc.y > 0), got ${upNdc[1]}")

        val initialDist = cam.distance
        cam.zoomWheel(120)
        cam.syncFromViewport(640f, 480f, 1.0f, 800f)
        assertTrue(cam.distance < initialDist, "Positive wheel zoom should bring camera closer")

        val beforeYaw = cam.yawDegrees
        cam.orbit(20f, -10f)
        assertTrue(cam.yawDegrees != beforeYaw, "Orbit should update camera yaw")
    }

    @Test
    fun loadsAllVanillaRwm3MeshesAndVerifiesTankTracksAndCrystals() {
        val registry = Rw3dRwm3Loader.loadRegistry()
        assertEquals(151, registry.size, "Expected all 151 vanilla registry entries")

        for (key in listOf("tank", "builder", "commandcenter", "crystalresource", "tree", "extractor", "turret", "nukelaucher")) {
            assertNotNull(Rw3dRwm3Loader.resolveEntry(registry, key), "Registry must resolve alias '$key'")
        }

        // Verify c_tank hull + track placement + turret part + restrained team-paint ratio
        val tankEntry = assertNotNull(Rw3dRwm3Loader.resolveEntry(registry, "tank"))
        assertEquals("c_tank", tankEntry.name)
        val tankData = Rw3dRwm3Loader.loadUnitMesh(tankEntry)
        val hullPart = assertNotNull(tankData.parts.firstOrNull { it.kind == Rwm3PartKind.HULL })
        assertTrue(tankData.parts.any { it.kind == Rwm3PartKind.TURRET }, "c_tank must have rotating turret part")

        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        var teamZero = 0
        val hm = hullPart.indexed
        val vc = hm.vertexCount
        assertTrue(vc < hm.indices.size, "Indexed hull must deduplicate vertices ($vc vs ${hm.indices.size})")
        for (i in 0 until vc) {
            val o = i * 3
            val y = hm.positions[o + 1]
            val z = hm.positions[o + 2]
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            if (z < minZ) minZ = z
            if (z > maxZ) maxZ = z
            if (hm.props[o] < 0.05f) teamZero++
            val nx = hm.normals[o]
            val ny = hm.normals[o + 1]
            val nz = hm.normals[o + 2]
            val nLen = sqrt(nx * nx + ny * ny + nz * nz)
            assertTrue(abs(nLen - 1f) < 0.05f, "Normal should be unit length, got $nLen")
        }
        assertTrue(minY <= -9.5f && maxY >= 9.5f, "Tank hull+tracks Y span should cover [-11.5, 11.5], got [$minY, $maxY]")
        assertTrue(minZ >= -0.5f && maxZ <= 14.0f, "Tank hull+tracks Z span unexpected: [$minZ, $maxZ]")
        assertTrue(teamZero.toFloat() / vc > 0.5f, "Most tank vertices should be neutral steel/tracks, not solid team color")

        // Verify crystalresource has >500 tris and zero team-color weight
        val crystalEntry = assertNotNull(Rw3dRwm3Loader.resolveEntry(registry, "crystalresource"))
        val crystalData = Rw3dRwm3Loader.loadUnitMesh(crystalEntry)
        val crystalTris = crystalData.parts.sumOf { it.triangleCount }
        assertTrue(crystalTris > 500, "crystalresource should have >500 triangles, got $crystalTris")
        for (p in crystalData.parts) {
            val im = p.indexed
            for (i in 0 until im.vertexCount) {
                assertTrue(im.props[i * 3] < 0.01f, "crystalresource must not carry team color weight")
            }
        }

        // Verify all 151 vanilla RWM3 files decode cleanly with valid finite indexed geometry
        val seenMeshIds = HashSet<Int>()
        for (entry in registry.values) {
            if (!seenMeshIds.add(entry.meshId)) continue
            val data = Rw3dRwm3Loader.loadUnitMesh(entry)
            assertTrue(data.parts.isNotEmpty(), "${entry.name} (meshId=${entry.meshId}) produced no geometry")
            for (p in data.parts) {
                val im = p.indexed
                assertTrue(im.positions.all { it.isFinite() }, "${entry.name} has non-finite positions")
                assertTrue(im.normals.all { it.isFinite() }, "${entry.name} has non-finite normals")
                assertTrue(im.props.all { it.isFinite() }, "${entry.name} has non-finite props")
                assertTrue(im.indices.all { it in 0 until im.vertexCount }, "${entry.name} has out-of-bounds indices")
            }
        }
    }

    @Test
    fun buildsIndexedTerrainChunksWithFlagsAndVisibleCameraBounds() {
        val cols = 34
        val rows = 34
        val flags = IntArray(cols * rows)
        for (y in 0 until rows) {
            for (x in 0 until cols) {
                flags[y * cols + x] = when {
                    x < 8 -> TerrainGrid.FLAG_WATER
                    x >= 26 -> TerrainGrid.FLAG_CLIFF
                    else -> 0
                }
            }
        }
        val grid = TerrainGrid.fromFlags(cols, rows, dx = 20f, dy = 20f, flags = flags)
        val chunks = grid.buildChunks(chunkTiles = 16)
        assertEquals(9, chunks.size, "33x33 cells with chunkTiles=16 should yield 3x3=9 chunks")
        val totalTris = chunks.sumOf { it.indices.size / 3 }
        assertEquals((cols - 1) * (rows - 1) * 2, totalTris, "Total chunk triangles must match full grid")
        assertTrue(chunks.any { it.hasWater }, "Expected water chunks")
        assertTrue(chunks.any { !it.hasWater }, "Expected dry land chunks")
        assertTrue(chunks.any { it.hasCliff }, "Expected cliff chunks")
        assertTrue(chunks.any { !it.hasCliff }, "Expected flat chunks")
        for (c in chunks) {
            val vc = c.positions.size / 3
            assertTrue(c.indices.all { it in 0 until vc }, "Chunk index out of bounds")
        }

        val cam = Rw3dCamera()
        cam.syncFromViewport(centerWorldX = 320f, centerWorldY = 320f, zoom2d = 1.0f, viewportHeight = 720f)
        val bounds = cam.visibleGroundBounds(1280f, 720f, margin = 100f)
        assertTrue(bounds.all { it.isFinite() }, "Visible bounds must be finite")
        assertTrue(320f in bounds[0]..bounds[2] && 320f in bounds[1]..bounds[3], "Camera target must lie inside visible bounds")
    }

    @Test
    fun stagedPortraitPngsExistWithValidHeader() {
        val required = listOf(
            "tank", "builder", "commandcenter", "turret", "extractor",
            "landfactory", "airfactory", "seafactory", "mechfactory", "crystalresource",
        )
        for (name in required) {
            val stream = Rw3dPortraits::class.java.getResourceAsStream("/rw3d/portraits/$name.png")
            assertNotNull(stream, "Missing portrait PNG: $name.png")
            val header = stream.use {
                val buf = ByteArray(8)
                val read = it.read(buf)
                assertEquals(8, read, "Short PNG header for $name.png")
                buf
            }
            assertEquals(0x89.toByte(), header[0], "$name.png bad PNG magic[0]")
            assertEquals(0x50.toByte(), header[1], "$name.png bad PNG magic[1]")
            assertEquals(0x4E.toByte(), header[2], "$name.png bad PNG magic[2]")
            assertEquals(0x47.toByte(), header[3], "$name.png bad PNG magic[3]")
        }
    }

    @Test
    fun neutralResourcesDoNotClassifyAsTank() {
        assertEquals(UnitArchetype.CRYSTAL, Rw3dUnitModels.classify("crystalresource", null, true, false))
        assertEquals(UnitArchetype.CRYSTAL, Rw3dUnitModels.classify("crystal_mid", null, true, false))
        assertEquals(UnitArchetype.TREE, Rw3dUnitModels.classify("tree", null, true, false))
    }

    @Test
    fun compositeMeshBuildsValidTriangles() {
        val builder = Rw3dCompositeMesh()
        builder.pushMatrix()
        builder.translate(10f, 20f, 0f)
        builder.rotateZ(45f)
        builder.teamPaint()
        builder.slopedHull(20f, 14f, 10f)
        builder.barrel(4f, 0f, 8f, 14f, 1.5f)
        builder.dome(0f, 0f, 10f, 5f, 4f, segments = 8)
        builder.popMatrix()

        val mesh = builder.build()
        assertTrue(mesh.triangleCount > 12)
        assertEquals(mesh.vertexCount * 3, mesh.positions.size)
        assertEquals(mesh.positions.size, mesh.normals.size)
        assertEquals(mesh.positions.size, mesh.colors.size)
        assertEquals(mesh.positions.size, mesh.props.size)
        assertEquals(mesh.vertexCount * 4, mesh.plateUv.size)
        assertTrue(mesh.positions.all { it.isFinite() })
        assertTrue(mesh.normals.all { it.isFinite() })
    }

    @Test
    fun composesGhostAndColumnShadersAndMatchesColumnGrainOffset() {
        val ghostVert = Rw3dLighting.composeVertexSource("ghost")
        val ghostFrag = Rw3dLighting.composeFragmentSource("ghost")
        assertTrue(ghostVert.contains("void main()"))
        assertTrue(ghostFrag.contains("uniform vec3 tint;"), "ghost.frag must declare tint")
        assertTrue(ghostFrag.contains("uniform float opacity;"), "ghost.frag must declare opacity")
        assertTrue(ghostFrag.contains("const vec3 sun="), "ghost.frag must include common.glsl")

        val colVert = Rw3dLighting.composeVertexSource("column")
        val colFrag = Rw3dLighting.composeFragmentSource("column")
        assertTrue(colVert.contains("#version 120"))
        assertEquals(1, Regex("#version\\s+120").findAll(colFrag).count(), "column.frag must not duplicate #version 120")
        assertTrue(colFrag.contains("uniform sampler2D grain;"))

        val grain = Rw3dLighting.generateColumnGrain(256)
        assertEquals(256 * 256 * 3, grain.size)
        for (y in intArrayOf(0, 17, 128, 255)) {
            for (x in intArrayOf(0, 42, 199, 255)) {
                val sx = (x + 23) % 256
                val sy = (y + 41) % 256
                val g = grain[(y * 256 + x) * 3 + 1]
                val rShifted = grain[(sy * 256 + sx) * 3]
                assertEquals(rShifted, g, "grain.g($x,$y) must equal grain.r($sx,$sy)")
            }
        }
    }

    @Test
    fun cameraViewportGroundQuadProducesValidConvexQuad() {
        val cam = Rw3dCamera()
        val quad = FloatArray(8)
        for (yaw in floatArrayOf(0f, 45f, -120f)) {
            cam.yawDegrees = yaw
            cam.pitchDegrees = 52f
            cam.syncFromViewport(centerWorldX = 1000f, centerWorldY = 800f, zoom2d = 0.8f, viewportHeight = 720f)
            assertTrue(cam.viewportGroundQuad(1280f, 720f, quad), "Quad failed for yaw=$yaw")
            assertTrue(quad.all { it.isFinite() }, "Non-finite corner for yaw=$yaw")

            // Verify consistent winding sign across all 4 edges (convex quad)
            var signRef = 0f
            for (i in 0 until 4) {
                val i1 = (i + 1) % 4
                val i2 = (i + 2) % 4
                val ax = quad[i1 * 2] - quad[i * 2]
                val ay = quad[i1 * 2 + 1] - quad[i * 2 + 1]
                val bx = quad[i2 * 2] - quad[i1 * 2]
                val by = quad[i2 * 2 + 1] - quad[i1 * 2 + 1]
                val cross = ax * by - ay * bx
                assertTrue(abs(cross) > 1f, "Degenerate edge cross=$cross at yaw=$yaw")
                if (i == 0) {
                    signRef = cross
                } else {
                    assertTrue(cross * signRef > 0f, "Quad not convex at corner $i for yaw=$yaw")
                }
            }
        }
    }

    @Test
    fun atomicCloudLifecycleAndDynamicLightInjection() {
        Rw3dEffects.clearAtomicClouds()
        try {
            Rw3dEffects.spawnAtomicCloud(500f, 600f, 0f)
            assertEquals(1, Rw3dEffects.activeAtomicCloudCount())

            val bank = DynamicLightBank()
            Rw3dEffects.collectDynamicLights(bank, 500f, 600f, 1000f) { _, _ -> 0f }
            assertTrue(bank.count >= 1, "Active atomic detonation must inject a dynamic light")
            assertTrue(bank[0].strength > 1.0f, "Fresh atomic flash light should be bright")

            repeat(50) { Rw3dEffects.updateAtomicClouds(0.1f) }
            assertEquals(0, Rw3dEffects.activeAtomicCloudCount(), "Atomic cloud must expire after max age")
        } finally {
            Rw3dEffects.clearAtomicClouds()
        }
    }

    @Test
    fun unitAtlasPacksRegionsAndExtractsTeamGreenWeight() {
        val atlas = Rw3dUnitAtlas()
        val w = 8
        val h = 8
        val pixels = IntArray(w * h)
        for (i in pixels.indices) {
            pixels[i] = when {
                i < 16 -> 0x00000000 // transparent
                i < 32 -> 0xFF00C800.toInt() // pure team green
                else -> 0xFF806040.toInt() // neutral brown/steel
            }
        }
        val r1 = assertNotNull(atlas.allocateAndPack("mod_a", pixels, w, h))
        val r2 = assertNotNull(atlas.allocateAndPack("mod_b", pixels, w, h))
        val r1Dup = assertNotNull(atlas.allocateAndPack("mod_a", pixels, w, h))
        assertEquals(r1, r1Dup, "Duplicate key should reuse cached region")
        assertTrue(r2.x >= r1.x + r1.w || r2.y >= r1.y + r1.h, "Packed regions must not overlap")

        val packed = assertNotNull(atlas.getLastPackedRgbaForTest("mod_a"))
        assertEquals(0, packed[3].toInt() and 0xFF, "Transparent pixel must stay alpha=0")
        val greenAlpha = packed[20 * 4 + 3].toInt() and 0xFF
        assertTrue(greenAlpha > 200, "Pure green pixel must encode high team mask, got $greenAlpha")
        val neutralAlpha = packed[40 * 4 + 3].toInt() and 0xFF
        assertEquals(0, neutralAlpha, "Non-green pixel must encode zero team mask")
    }

    @Test
    fun modReliefExtrudesSpriteWithTopAndSideSourceUv() {
        val w = 16
        val h = 16
        val argb = IntArray(w * h)
        for (y in 2..13) {
            for (x in 3..12) {
                argb[y * w + x] = if (y in 5..10 && x in 5..10) 0xFF00E000.toInt() else 0xFF707880.toInt()
            }
        }
        val mesh = assertNotNull(
            Rw3dModRelief.extrudeSprite(argb, w, h, 0, 0, w, h, AtlasRegion(10, 20, w, h), worldScale = 1f, baseZ = 0f, thickness = 8f),
        )
        assertTrue(mesh.triangleCount > 200)
        assertTrue(mesh.positions.all { it.isFinite() })
        assertTrue(mesh.normals.all { it.isFinite() })
        assertTrue(mesh.indices.all { it in 0 until mesh.vertexCount })

        var hasTop = false
        var hasSide = false
        for (i in 0 until mesh.vertexCount) {
            val zTag = mesh.sourceUv[i * 3 + 2]
            if (zTag > 0.5f) hasTop = true
            if (zTag < -0.5f) hasSide = true
        }
        assertTrue(hasTop, "Relief mesh must contain top faces (sourceUV.z > 0.5)")
        assertTrue(hasSide, "Relief mesh must contain side walls (sourceUV.z < -0.5)")
    }

    @Test
    fun rwm3SplitsBarrelsBipedLegsAndSpiderLegs() {
        val registry = Rw3dRwm3Loader.loadRegistry()

        val tank = Rw3dRwm3Loader.loadUnitMesh(assertNotNull(Rw3dRwm3Loader.resolveEntry(registry, "tank")))
        assertTrue(tank.parts.any { it.kind == Rwm3PartKind.BARREL }, "c_tank should split out BARREL part")

        val spider = Rw3dRwm3Loader.loadUnitMesh(assertNotNull(Rw3dRwm3Loader.resolveEntry(registry, "experimentalspider")))
        assertEquals(6, spider.parts.count { it.kind == Rwm3PartKind.SPIDER_LEG }, "experimentalspider must have 6 SPIDER_LEG parts")

        val mech = Rw3dRwm3Loader.loadUnitMesh(assertNotNull(Rw3dRwm3Loader.resolveEntry(registry, "mechbunker")))
        assertEquals(2, mech.parts.count { it.kind == Rwm3PartKind.BIPED_LEG }, "mechbunker must have 2 BIPED_LEG parts")
    }

    @Test
    fun strideAndBarrelPoseProduceExpectedMotion() {
        val left = Rw3dStride.computeBipedLeg(walkPhase = 1.2f, legPhase = 0f, strideAmp = 8f, moveBlend = 1f)
        val right = Rw3dStride.computeBipedLeg(walkPhase = 1.2f, legPhase = Math.PI.toFloat(), strideAmp = 8f, moveBlend = 1f)
        assertTrue(abs(left.dy + right.dy) < 0.01f, "Biped legs must swing in opposite phases")
        assertTrue(left.dz >= 0f && right.dz >= 0f, "Leg lift must never dip underground")

        val spiderOffset = Rw3dStride.computeSpiderLeg(
            unitX = 100f, unitY = 200f, hullYawDeg = 0f,
            restLocalX = 10f, restLocalY = 20f,
            footWorldX = 115f, footWorldY = 226f,
            footHeight = 4f, moving = true,
        )
        assertTrue(abs(spiderOffset.dx - 5f) < 0.01f && abs(spiderOffset.dy - 6f) < 0.01f)
        assertTrue(spiderOffset.dz > 0f)

        val kick = Rw3dBarrelPose.computeRecoilOffset(cooldownRemaining = 1.0f, maxCooldown = 1.0f, maxRecoil = 3.2f)
        val rest = Rw3dBarrelPose.computeRecoilOffset(cooldownRemaining = 0.2f, maxCooldown = 1.0f, maxRecoil = 3.2f)
        assertEquals(3.2f, kick, 0.01f)
        assertEquals(0f, rest, 0.001f)

        val aaPitch = Rw3dBarrelPose.computePitchDegrees(dx = 100f, dy = 0f, dz = 100f)
        assertTrue(aaPitch in 40f..42f, "Expected clamped AA elevation ~42°, got $aaPitch")
        val lowPitch = Rw3dBarrelPose.computePitchDegrees(dx = 50f, dy = 0f, dz = -40f)
        assertEquals(-10f, lowPitch, 0.01f)
    }

    @Test
    fun fleetBatcherWritesAccurateColumnMajorPoseMatrices() {
        val buf = FloatArray(Rw3dFleetBatcher.MAX_INSTANCES * 16)
        Rw3dFleetBatcher.writeModelMatrix(buf, 0, tx = 10f, ty = 20f, tz = 30f, yawDeg = 90f)
        // Column-major: (1, 0, 0) rotated +90 deg around Z -> (0, 1, 0) + (10, 20, 30)
        val px = buf[0] * 1f + buf[4] * 0f + buf[8] * 0f + buf[12]
        val py = buf[1] * 1f + buf[5] * 0f + buf[9] * 0f + buf[13]
        val pz = buf[2] * 1f + buf[6] * 0f + buf[10] * 0f + buf[14]
        assertTrue(abs(px - 10f) < 1e-4f && abs(py - 21f) < 1e-4f && abs(pz - 30f) < 1e-4f)
        assertEquals(1f, buf[15], 1e-4f)
        assertEquals(48, Rw3dFleetBatcher.MAX_INSTANCES)
    }

    @Test
    fun loadsAllVanillaLod3MeshesAndVerifiesReductionAndShaders() {
        val registry = Rw3dRwm3Loader.loadRegistry()
        val seenMeshIds = HashSet<Int>()
        for (entry in registry.values) {
            if (!seenMeshIds.add(entry.meshId)) continue
            val data = Rw3dRwm3Loader.loadUnitMesh(entry, lod = 3)
            assertTrue(data.parts.isNotEmpty(), "LOD3 ${entry.name} (meshId=${entry.meshId}) produced no geometry")
            for (p in data.parts) {
                val im = p.indexed
                assertTrue(im.positions.all { it.isFinite() }, "LOD3 ${entry.name} has non-finite positions")
                assertTrue(im.normals.all { it.isFinite() }, "LOD3 ${entry.name} has non-finite normals")
                assertTrue(im.props.all { it.isFinite() }, "LOD3 ${entry.name} has non-finite props")
                assertTrue(im.indices.all { it in 0 until im.vertexCount }, "LOD3 ${entry.name} has out-of-bounds indices")
            }
        }

        for (key in listOf("tank", "builder", "commandcenter", "tree")) {
            val entry = assertNotNull(Rw3dRwm3Loader.resolveEntry(registry, key))
            val lod2Tris = Rw3dRwm3Loader.loadUnitMesh(entry, lod = 2).parts.sumOf { it.triangleCount }
            val lod3Tris = Rw3dRwm3Loader.loadUnitMesh(entry, lod = 3).parts.sumOf { it.triangleCount }
            assertTrue(lod3Tris < lod2Tris, "$key LOD3 tris ($lod3Tris) must be < LOD2 tris ($lod2Tris)")
        }

        // Default must stay lossless (LOD2 everywhere unless -Drw3d.lod3=true)
        val prevAllowLod3 = Rw3dConfig.allowLod3
        try {
            Rw3dConfig.allowLod3 = false
            assertTrue(!Rw3dRuntime.shouldUseLod3(2000f, 0))
            assertTrue(!Rw3dRuntime.shouldUseLod3(2000f, 1))
            assertTrue(!Rw3dRuntime.shouldUseLod3(2000f, 2))

            Rw3dConfig.allowLod3 = true
            assertTrue(!Rw3dRuntime.shouldUseLod3(300f, 0))
            assertTrue(Rw3dRuntime.shouldUseLod3(450f, 0))
            assertTrue(!Rw3dRuntime.shouldUseLod3(700f, 1))
            assertTrue(Rw3dRuntime.shouldUseLod3(900f, 1))
            assertTrue(!Rw3dRuntime.shouldUseLod3(1000f, 2))
            assertTrue(Rw3dRuntime.shouldUseLod3(1300f, 2))
        } finally {
            Rw3dConfig.allowLod3 = prevAllowLod3
        }

        // Verify background async LOD2 preloader decodes priority meshes and frees on take
        Rw3dRwm3Loader.clearPreloadCache()
        try {
            val subset = listOf("tank", "builder", "commandcenter")
                .mapNotNull { Rw3dRwm3Loader.resolveEntry(registry, it) }
                .associateBy { it.name }
            Rw3dRwm3Loader.startBackgroundPreload(subset)
            val deadline = System.currentTimeMillis() + 10_000L
            for (entry in subset.values) {
                var loaded: Rwm3UnitData? = null
                while (loaded == null && System.currentTimeMillis() < deadline) {
                    loaded = Rw3dRwm3Loader.takePreloadedMesh(entry.meshId)
                    if (loaded == null) Thread.sleep(20)
                }
                assertNotNull(loaded, "Preloader must decode ${entry.name}")
                assertTrue(loaded.parts.isNotEmpty())
                assertTrue(Rw3dRwm3Loader.takePreloadedMesh(entry.meshId) == null, "takePreloadedMesh must free cache slot")
            }
        } finally {
            Rw3dRwm3Loader.clearPreloadCache()
        }

        // Verify solidHull and shadowFleet shaders compose cleanly
        val solidFrag = Rw3dLighting.composeFragmentSource("solidHull")
        assertTrue(solidFrag.contains("const vec3 sourceUV=vec3(0.);"), "solidHull must strip sourceUV")
        val shVert = Rw3dLighting.composeVertexSource("shadowFleet")
        val shFrag = Rw3dLighting.composeFragmentSource("shadowFleet")
        assertTrue(shVert.contains("GL_ARB_draw_instanced") && shVert.contains("pose[gl_InstanceID]"))
        assertTrue(shFrag.contains("void main()"))
    }
}
