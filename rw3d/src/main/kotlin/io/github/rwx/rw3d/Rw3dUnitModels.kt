package io.github.rwx.rw3d

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class UnitArchetype {
    TANK,
    EXPERIMENTAL_TANK,
    ARTILLERY,
    HOVER_CRAFT,
    AIRCRAFT,
    HELICOPTER,
    AIRSHIP,
    NAVAL_SHIP,
    SUBMARINE,
    MECH,
    SPIDER,
    COMMAND_CENTER,
    FACTORY,
    RESOURCE_BUILDING,
    DEFENSE_TURRET,
    CRYSTAL,
    TREE,
}

data class UnitModelMeshes(
    val archetype: UnitArchetype,
    val hull: MeshData,
    val turret: MeshData?,
    val rotor: MeshData?,
    val isStructure: Boolean,
    val motorKind: Float,
    val turretZ: Float,
)

class GpuUnitModel(val meshes: UnitModelMeshes) {
    val hullGpu = Rw3dGpuMesh(meshes.hull)
    val turretGpu = meshes.turret?.let(::Rw3dGpuMesh)
    val rotorGpu = meshes.rotor?.let(::Rw3dGpuMesh)

    fun dispose() {
        hullGpu.dispose()
        turretGpu?.dispose()
        rotorGpu?.dispose()
    }
}

/**
 * Cached multi-archetype procedural 3D model library designed around `hull.frag` materials
 * (team paint masks, pressed panel UVs, glass windscreens, structural concrete/steel finishes).
 */
object Rw3dUnitModels {
    private val customModels = java.util.concurrent.ConcurrentHashMap<String, UnitModelMeshes>()

    fun registerCustomModel(typeId: String, meshes: UnitModelMeshes) {
        customModels[typeId.lowercase()] = meshes
    }

    fun registerObjHull(
        typeId: String,
        objSource: String,
        scale: Float = 1f,
        isStructure: Boolean = false,
        motorKind: Float = if (isStructure) 2.0f else 0.85f,
    ): UnitModelMeshes {
        val hullMesh = Rw3dObjLoader.parse(objSource, scale = scale)
        val meshes = UnitModelMeshes(
            archetype = if (isStructure) UnitArchetype.FACTORY else UnitArchetype.TANK,
            hull = hullMesh,
            turret = null,
            rotor = null,
            isStructure = isStructure,
            motorKind = motorKind,
            turretZ = 0f,
        )
        registerCustomModel(typeId, meshes)
        return meshes
    }

    fun clearCustomModels() {
        customModels.clear()
    }

    fun classify(
        typeId: String,
        spec: UnitModelSpec?,
        isBuilding: Boolean,
        isFlying: Boolean,
    ): UnitArchetype {
        val id = typeId.lowercase()
        val img = spec?.image?.lowercase().orEmpty()
        return when {
            id.contains("crystal") || id.contains("resource") -> UnitArchetype.CRYSTAL
            id == "tree" || id.contains("palm") || id.contains("pine") -> UnitArchetype.TREE
            id.contains("commandcenter") -> UnitArchetype.COMMAND_CENTER
            id.contains("factory") -> UnitArchetype.FACTORY
            id.contains("extractor") || id.contains("fabricator") ||
                id.contains("supplydepot") || id.contains("repairbay") ||
                id.contains("laboratory") || id.contains("nuke") ||
                id.contains("outpost") -> UnitArchetype.RESOURCE_BUILDING
            id.contains("turret") || id.contains("laserdefence") || id.contains("wall") -> UnitArchetype.DEFENSE_TURRET
            id.contains("spider") || id.contains("robotcrab") -> UnitArchetype.SPIDER
            id.contains("mech") || id.contains("engineer") && id.contains("mech") -> UnitArchetype.MECH
            id.contains("helicopter") -> UnitArchetype.HELICOPTER
            id.contains("airship") || id.contains("dropship") || id.contains("carrier") && id.contains("air") -> UnitArchetype.AIRSHIP
            id.contains("sub") || id.contains("nautilus") -> UnitArchetype.SUBMARINE
            id.contains("ship") || id.contains("boat") || img.contains("ship") -> UnitArchetype.NAVAL_SHIP
            id.contains("hover") -> UnitArchetype.HOVER_CRAFT
            id.contains("experimentaltank") || id.contains("mammoth") -> UnitArchetype.EXPERIMENTAL_TANK
            id.contains("artillery") -> UnitArchetype.ARTILLERY
            isFlying || id.contains("jet") || id.contains("interceptor") ||
                id.contains("bomber") || id.contains("gunship") ||
                id.contains("scout") || id.contains("drone") || id.contains("firebee") -> UnitArchetype.AIRCRAFT
            isBuilding -> UnitArchetype.FACTORY
            else -> UnitArchetype.TANK
        }
    }

    fun buildUnitMeshes(
        typeId: String,
        spec: UnitModelSpec?,
        baseRadius: Float,
        isBuilding: Boolean,
        isFlying: Boolean,
    ): UnitModelMeshes {
        customModels[typeId.lowercase()]?.let { return it }
        val archetype = classify(typeId, spec, isBuilding, isFlying)
        val r = baseRadius.coerceIn(6f, 95f)
        val hull = Rw3dCompositeMesh()
        var turretMesh: MeshData? = null
        var rotorMesh: MeshData? = null
        var turretZ = r * 0.55f
        var isStructure = false
        var motorKind = 0.85f

        when (archetype) {
            UnitArchetype.TANK -> {
                val h = r * 0.44f
                hull.trackPod(0f, r * 0.62f, r * 1.95f, r * 0.40f, h * 0.90f)
                hull.trackPod(0f, -r * 0.62f, r * 1.95f, r * 0.40f, h * 0.90f)
                hull.teamPaint(0.55f)
                hull.slopedHull(r * 1.92f, r * 1.04f, h, r * 0.34f, r * 0.16f, h * 0.14f)
                hull.steel(0.24f, 0.27f, 0.29f, 0.40f)
                hull.box(-r * 0.52f, 0f, h * 1.14f, r * 0.48f, r * 0.68f, h * 0.18f)
                hull.glow(0.95f, 0.90f, 0.65f, 0.6f)
                hull.box(r * 0.84f, r * 0.30f, h * 0.68f, r * 0.10f, r * 0.12f, r * 0.10f)
                hull.box(r * 0.84f, -r * 0.30f, h * 0.68f, r * 0.10f, r * 0.12f, r * 0.10f)
                turretZ = h * 1.14f
                turretMesh = buildTurret(r * 0.58f, r * 0.46f, h * 0.52f, r * 1.18f, r * 0.11f, twin = false)
            }
            UnitArchetype.EXPERIMENTAL_TANK -> {
                val h = r * 0.46f
                hull.trackPod(r * 0.45f, r * 0.72f, r * 0.95f, r * 0.42f, h * 0.88f)
                hull.trackPod(r * 0.45f, -r * 0.72f, r * 0.95f, r * 0.42f, h * 0.88f)
                hull.trackPod(-r * 0.50f, r * 0.72f, r * 0.95f, r * 0.42f, h * 0.88f)
                hull.trackPod(-r * 0.50f, -r * 0.72f, r * 0.95f, r * 0.42f, h * 0.88f)
                hull.teamPaint(0.58f)
                hull.slopedHull(r * 2.1f, r * 1.32f, h, r * 0.38f, r * 0.20f, h * 0.16f)
                hull.steel(0.32f, 0.35f, 0.38f, 0.62f)
                hull.box(0f, 0f, h * 1.25f, r * 1.05f, r * 0.92f, h * 0.36f)
                hull.glow(0.3f, 0.85f, 1.0f, 0.7f)
                hull.box(-r * 0.62f, 0f, h * 1.22f, r * 0.32f, r * 0.55f, h * 0.26f)
                turretZ = h * 1.42f
                turretMesh = buildTurret(r * 0.64f, r * 0.56f, h * 0.56f, r * 1.28f, r * 0.12f, twin = true)
            }
            UnitArchetype.ARTILLERY -> {
                val h = r * 0.42f
                hull.trackPod(0f, r * 0.60f, r * 1.88f, r * 0.36f, h * 0.85f)
                hull.trackPod(0f, -r * 0.60f, r * 1.88f, r * 0.36f, h * 0.85f)
                hull.teamPaint(0.52f)
                hull.slopedHull(r * 1.84f, r * 1.00f, h, r * 0.26f, r * 0.14f, h * 0.12f)
                turretZ = h * 1.12f
                val tb = Rw3dCompositeMesh()
                tb.teamPaint(0.52f)
                tb.box(-r * 0.08f, 0f, h * 0.30f, r * 0.86f, r * 0.68f, h * 0.58f)
                tb.steel(0.28f, 0.31f, 0.34f, 0.68f)
                tb.pushMatrix()
                tb.translate(r * 0.10f, 0f, h * 0.44f)
                tb.rotateY(-24f)
                tb.barrel(0f, 0f, 0f, r * 1.65f, r * 0.12f)
                tb.popMatrix()
                turretMesh = tb.build()
            }
            UnitArchetype.HOVER_CRAFT -> {
                val h = r * 0.34f
                hull.darkTrack()
                hull.slopedHull(r * 2.0f, r * 1.48f, h * 0.68f, r * 0.28f, r * 0.28f, 0f)
                hull.teamPaint(0.62f)
                hull.slopedHull(r * 1.72f, r * 1.16f, h * 0.90f, r * 0.42f, r * 0.22f, h * 0.55f)
                hull.steel(0.28f, 0.32f, 0.36f, 0.65f)
                hull.cylinder(-r * 0.72f, r * 0.38f, h * 0.7f, h * 1.6f, r * 0.24f, 10)
                hull.cylinder(-r * 0.72f, -r * 0.38f, h * 0.7f, h * 1.6f, r * 0.24f, 10)
                hull.glow(0.28f, 0.78f, 1.0f, 0.65f)
                hull.box(r * 0.86f, 0f, h * 0.36f, r * 0.14f, r * 0.64f, h * 0.18f)
                turretZ = h * 1.45f
                turretMesh = buildTurret(r * 0.46f, r * 0.38f, h * 0.68f, r * 0.95f, r * 0.09f, twin = false)
            }
            UnitArchetype.AIRCRAFT -> {
                val h = r * 0.34f
                hull.teamPaint(0.68f)
                hull.slopedHull(r * 2.15f, r * 0.66f, h, r * 0.68f, r * 0.28f, 0f)
                hull.wing(r * 0.05f, r * 0.28f, h * 0.56f, r * 1.15f, r * 0.82f, r * 0.32f, -r * 0.45f, h * 0.24f, 1f)
                hull.wing(r * 0.05f, r * 0.28f, h * 0.56f, r * 1.15f, r * 0.82f, r * 0.32f, -r * 0.45f, h * 0.24f, -1f)
                // Tail stabilizers
                hull.wing(-r * 0.76f, r * 0.18f, h * 0.62f, r * 0.48f, r * 0.42f, r * 0.18f, -r * 0.18f, h * 0.18f, 1f)
                hull.wing(-r * 0.76f, r * 0.18f, h * 0.62f, r * 0.48f, r * 0.42f, r * 0.18f, -r * 0.18f, h * 0.18f, -1f)
                hull.glass()
                hull.slopedHull(r * 0.66f, r * 0.42f, h * 0.72f, r * 0.26f, r * 0.14f, h * 0.85f)
                hull.glow(0.95f, 0.58f, 0.18f, 1.0f)
                hull.box(-r * 1.05f, r * 0.18f, h * 0.45f, r * 0.14f, r * 0.18f, r * 0.18f)
                hull.box(-r * 1.05f, -r * 0.18f, h * 0.45f, r * 0.14f, r * 0.18f, r * 0.18f)
                motorKind = 0.65f
            }
            UnitArchetype.HELICOPTER -> {
                val h = r * 0.48f
                hull.teamPaint(0.65f)
                hull.slopedHull(r * 1.6f, r * 0.68f, h, r * 0.46f, r * 0.22f, 0f)
                hull.box(-r * 1.05f, 0f, h * 0.62f, r * 1.0f, r * 0.20f, h * 0.34f)
                hull.glass()
                hull.slopedHull(r * 0.56f, r * 0.52f, h * 0.58f, r * 0.24f, r * 0.10f, h * 0.52f)
                hull.steel(0.24f, 0.27f, 0.30f, 0.65f)
                hull.cylinder(0f, 0f, h, h * 1.38f, r * 0.12f, 8)
                turretZ = h * 1.40f
                val rm = Rw3dCompositeMesh()
                rm.darkTrack()
                rm.box(0f, 0f, 0f, r * 2.8f, r * 0.14f, r * 0.06f)
                rm.box(0f, 0f, 0f, r * 0.14f, r * 2.8f, r * 0.06f)
                rotorMesh = rm.build()
            }
            UnitArchetype.AIRSHIP -> {
                val h = r * 0.52f
                hull.teamPaint(0.60f)
                hull.slopedHull(r * 2.2f, r * 1.15f, h, r * 0.45f, r * 0.35f, 0f)
                hull.steel(0.32f, 0.35f, 0.38f, 0.62f)
                hull.box(0f, r * 0.72f, h * 0.48f, r * 1.25f, r * 0.32f, h * 0.62f)
                hull.box(0f, -r * 0.72f, h * 0.48f, r * 1.25f, r * 0.32f, h * 0.62f)
                hull.glass()
                hull.box(r * 0.68f, 0f, h * 1.05f, r * 0.46f, r * 0.66f, h * 0.36f)
                hull.glow(0.3f, 0.85f, 1.0f, 0.9f)
                hull.box(-r * 1.12f, r * 0.34f, h * 0.45f, r * 0.14f, r * 0.24f, r * 0.24f)
                hull.box(-r * 1.12f, -r * 0.34f, h * 0.45f, r * 0.14f, r * 0.24f, r * 0.24f)
            }
            UnitArchetype.NAVAL_SHIP -> {
                val h = r * 0.42f
                hull.steel(0.34f, 0.38f, 0.42f, 0.58f)
                hull.slopedHull(r * 3.1f, r * 0.96f, h, r * 0.68f, r * 0.28f, -h * 0.12f)
                hull.teamPaint(0.55f)
                hull.box(-r * 0.18f, 0f, h * 1.38f, r * 1.05f, r * 0.62f, h * 0.98f)
                hull.glass()
                hull.box(r * 0.22f, 0f, h * 1.62f, r * 0.26f, r * 0.54f, h * 0.32f)
                hull.steel(0.45f, 0.48f, 0.52f, 0.72f)
                hull.cylinder(-r * 0.28f, 0f, h * 1.88f, h * 2.72f, r * 0.08f, 8)
                turretZ = h * 0.90f
                turretMesh = buildTurret(r * 0.48f, r * 0.38f, h * 0.55f, r * 1.05f, r * 0.09f, twin = true)
            }
            UnitArchetype.SUBMARINE -> {
                val h = r * 0.44f
                hull.steel(0.18f, 0.23f, 0.27f, 0.62f)
                hull.slopedHull(r * 2.7f, r * 0.74f, h, r * 0.58f, r * 0.52f, -h * 0.18f)
                hull.teamPaint(0.50f)
                hull.slopedHull(r * 0.64f, r * 0.30f, h * 0.88f, r * 0.16f, r * 0.08f, h * 0.78f)
                hull.steel(0.28f, 0.32f, 0.36f, 0.72f)
                hull.cylinder(-r * 0.08f, 0f, h * 1.62f, h * 2.1f, r * 0.05f, 6)
            }
            UnitArchetype.MECH -> {
                val h = r * 0.95f
                hull.darkTrack()
                hull.box(0f, r * 0.54f, h * 0.12f, r * 0.70f, r * 0.36f, h * 0.24f)
                hull.box(0f, -r * 0.54f, h * 0.12f, r * 0.70f, r * 0.36f, h * 0.24f)
                hull.steel(0.32f, 0.35f, 0.38f, 0.64f)
                hull.box(0f, r * 0.50f, h * 0.52f, r * 0.28f, r * 0.26f, h * 0.66f)
                hull.box(0f, -r * 0.50f, h * 0.52f, r * 0.28f, r * 0.26f, h * 0.66f)
                turretZ = h * 0.88f
                val torso = Rw3dCompositeMesh()
                torso.teamPaint(0.60f)
                torso.box(0f, 0f, h * 0.26f, r * 0.96f, r * 0.98f, h * 0.52f)
                torso.glass()
                torso.box(r * 0.44f, 0f, h * 0.30f, r * 0.18f, r * 0.54f, h * 0.24f)
                torso.steel(0.26f, 0.29f, 0.32f, 0.70f)
                torso.barrel(r * 0.20f, r * 0.64f, h * 0.24f, r * 0.95f, r * 0.11f)
                torso.barrel(r * 0.20f, -r * 0.64f, h * 0.24f, r * 0.95f, r * 0.11f)
                turretMesh = torso.build()
            }
            UnitArchetype.SPIDER -> {
                val h = r * 0.62f
                hull.steel(0.28f, 0.31f, 0.34f, 0.60f)
                val legCount = spec?.parts?.count { it.kind == "leg" }?.coerceIn(4, 8) ?: 6
                for (i in 0 until legCount) {
                    val angle = (i.toDouble() / legCount) * 2.0 * PI + PI / legCount
                    val dx = cos(angle).toFloat()
                    val dy = sin(angle).toFloat()
                    hull.pushMatrix()
                    hull.rotateZ(Math.toDegrees(angle).toFloat())
                    hull.box(r * 0.78f, 0f, h * 0.64f, r * 0.86f, r * 0.16f, r * 0.16f)
                    hull.darkTrack()
                    hull.box(r * 1.18f, 0f, h * 0.34f, r * 0.22f, r * 0.18f, h * 0.68f)
                    hull.popMatrix()
                }
                hull.teamPaint(0.60f)
                hull.cylinder(0f, 0f, h * 0.52f, h * 1.15f, r * 0.76f, 8)
                hull.dome(0f, 0f, h * 1.15f, r * 0.72f, h * 0.44f, 8)
                turretZ = h * 1.38f
                turretMesh = buildTurret(r * 0.46f, r * 0.40f, h * 0.42f, r * 1.15f, r * 0.10f, twin = true)
            }
            UnitArchetype.COMMAND_CENTER -> {
                isStructure = true
                motorKind = 2.0f
                val h = r * 0.92f
                hull.concrete()
                hull.box(0f, 0f, h * 0.16f, r * 1.98f, r * 1.98f, h * 0.32f)
                hull.teamPaint(0.56f)
                hull.box(0f, 0f, h * 0.62f, r * 1.38f, r * 1.38f, h * 0.62f)
                for (sx in floatArrayOf(-1f, 1f)) {
                    for (sy in floatArrayOf(-1f, 1f)) {
                        hull.steel(0.36f, 0.40f, 0.44f, 0.62f)
                        hull.box(sx * r * 0.74f, sy * r * 0.74f, h * 0.48f, r * 0.42f, r * 0.42f, h * 0.68f)
                    }
                }
                hull.dome(0f, 0f, h * 0.93f, r * 0.48f, h * 0.34f, 10)
                hull.glow(0.26f, 0.86f, 1.0f, 0.85f)
                hull.cylinder(0f, 0f, h * 1.18f, h * 1.62f, r * 0.08f, 8)
            }
            UnitArchetype.FACTORY -> {
                isStructure = true
                motorKind = 2.0f
                val h = r * 0.82f
                hull.concrete()
                hull.box(0f, 0f, h * 0.14f, r * 2.02f, r * 1.96f, h * 0.28f)
                hull.steel(0.36f, 0.40f, 0.44f, 0.56f)
                hull.box(-r * 0.08f, r * 0.70f, h * 0.62f, r * 1.68f, r * 0.42f, h * 0.72f)
                hull.box(-r * 0.08f, -r * 0.70f, h * 0.62f, r * 1.68f, r * 0.42f, h * 0.72f)
                hull.teamPaint(0.55f)
                hull.box(-r * 0.32f, 0f, h * 1.06f, r * 1.18f, r * 1.78f, h * 0.28f)
                hull.darkTrack()
                hull.box(r * 0.42f, 0f, h * 0.42f, r * 0.68f, r * 0.94f, h * 0.54f)
            }
            UnitArchetype.RESOURCE_BUILDING -> {
                isStructure = true
                motorKind = 2.0f
                val h = r * 0.95f
                hull.concrete()
                hull.cylinder(0f, 0f, 0f, h * 0.28f, r * 0.98f, 8)
                hull.teamPaint(0.56f)
                hull.cylinder(0f, 0f, h * 0.28f, h * 0.90f, r * 0.64f, 8)
                hull.glow(0.32f, 0.95f, 0.58f, 0.82f)
                hull.dome(0f, 0f, h * 0.90f, r * 0.44f, h * 0.34f, 8)
            }
            UnitArchetype.DEFENSE_TURRET -> {
                isStructure = true
                motorKind = 2.0f
                val h = r * 0.64f
                hull.concrete()
                hull.cylinder(0f, 0f, 0f, h * 0.46f, r * 0.92f, 8)
                hull.steel(0.34f, 0.38f, 0.42f, 0.62f)
                hull.cylinder(0f, 0f, h * 0.46f, h * 0.92f, r * 0.64f, 10)
                turretZ = h * 0.94f
                turretMesh = buildTurret(r * 0.56f, r * 0.48f, h * 0.58f, r * 1.24f, r * 0.11f, twin = typeId.lowercase().contains("t2") || typeId.lowercase().contains("t3"))
            }
            UnitArchetype.CRYSTAL -> {
                isStructure = true
                motorKind = 2.0f
                hull.concrete()
                hull.cylinder(0f, 0f, 0f, r * 0.25f, r * 0.85f, 6)
                hull.glow(0.28f, 0.92f, 0.58f, 0.78f)
                hull.cylinder(0f, 0f, r * 0.20f, r * 1.85f, r * 0.36f, 6)
                hull.cylinder(r * 0.35f, r * 0.18f, r * 0.15f, r * 1.20f, r * 0.24f, 5)
                hull.cylinder(-r * 0.30f, -r * 0.24f, r * 0.15f, r * 1.05f, r * 0.22f, 5)
            }
            UnitArchetype.TREE -> {
                isStructure = true
                motorKind = 2.0f
                hull.steel(0.36f, 0.26f, 0.16f, 0.15f)
                hull.cylinder(0f, 0f, 0f, r * 1.35f, r * 0.18f, 6)
                hull.steel(0.20f, 0.46f, 0.18f, 0.10f)
                hull.dome(0f, 0f, r * 1.15f, r * 0.82f, r * 0.65f, 8)
            }
        }

        return UnitModelMeshes(
            archetype = archetype,
            hull = hull.build(),
            turret = turretMesh,
            rotor = rotorMesh,
            isStructure = isStructure,
            motorKind = motorKind,
            turretZ = turretZ,
        )
    }

    private fun buildTurret(
        length: Float,
        width: Float,
        height: Float,
        barrelLen: Float,
        barrelRadius: Float,
        twin: Boolean,
    ): MeshData {
        val m = Rw3dCompositeMesh()
        m.teamPaint(0.60f)
        m.slopedHull(length, width, height, length * 0.24f, length * 0.16f, 0f)
        m.steel(0.28f, 0.31f, 0.34f, 0.66f)
        m.dome(-length * 0.14f, width * 0.18f, height, width * 0.22f, height * 0.30f, 8)
        if (twin) {
            m.barrel(length * 0.28f, width * 0.22f, height * 0.54f, barrelLen, barrelRadius)
            m.barrel(length * 0.28f, -width * 0.22f, height * 0.54f, barrelLen, barrelRadius)
        } else {
            m.barrel(length * 0.28f, 0f, height * 0.54f, barrelLen, barrelRadius)
        }
        return m.build()
    }
}
