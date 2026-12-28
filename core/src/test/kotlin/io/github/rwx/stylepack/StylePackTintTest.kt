package io.github.rwx.stylepack

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StylePackTintTest {
    @Test
    fun zeroMaskReturnsBaseUntouched() {
        val base = 0xFF36F08A.toInt()
        assertEquals(base, StylePackTint.tintArgb(base, 0, 0xFFD02013.toInt()))
        assertEquals(base, StylePackTint.tintArgb(base, 0, 0xFF0463F3.toInt()))
    }

    @Test
    fun fullMaskReplacesColorWithLuminancePreservingTeamColor() {
        val base = 0xFF36F08A.toInt() // emerald emissive
        // pure red team (#d02013): clipped bright red, alpha preserved
        assertEquals(0xFFFF2B1A.toInt(), StylePackTint.tintArgb(base, 255, 0xFFD02013.toInt()))
        // blue team (#0463f3)
        assertEquals(0xFF0585FF.toInt(), StylePackTint.tintArgb(base, 255, 0xFF0463F3.toInt()))
    }

    @Test
    fun halfMaskBlendsBaseAndTeamColor() {
        val base = 0xFF36F08A.toInt()
        assertEquals(0xFF9B8D52.toInt(), StylePackTint.tintArgb(base, 128, 0xFFD02013.toInt()))
    }

    @Test
    fun tintPixelsKeepsAlphaAndIgnoresExtraPixels() {
        val base = intArrayOf(0xFF36F08A.toInt(), 0x8036F08A.toInt())
        val mask = intArrayOf(0xFFFFFFFF.toInt(), 0x00000000)
        val out = StylePackTint.tintPixels(base, mask, 0xFFD02013.toInt())
        assertEquals(0xFF, (out[0] ushr 24) and 0xFF)
        assertEquals(0x80, (out[1] ushr 24) and 0xFF)
        assertEquals(base[1], out[1])
    }

    @Test
    fun runtimeUnitJsonV2ParsesWithUnknownKeysIgnored() {
        val json = Json { ignoreUnknownKeys = true; isLenient = true }
        val sample = """
            {
              "schemaVersion": 2, "unitId": "c_turret_t1", "runtimeName": "c_turret_t1",
              "rig": "building_defense", "entryType": "ini", "defaultLod": 1, "worldSize": 38.6417,
              "turretWorldSize": 38.6417, "lods": [512, 256, 128, 64, 32, 16], "canvas": 512,
              "anchor": { "pivot": [0.5, 0.5], "turretPivot": [0.5, 0.5], "muzzles": [[0.5, 0.07]], "exhausts": [] },
              "layers": [
                { "id": "body", "role": "body", "z": 10, "rotatesWith": "body", "fileBase": "body", "teamMaskBase": "body.team" },
                { "id": "turret", "role": "turret", "z": 20, "rotatesWith": "turret", "fileBase": "turret", "teamMaskBase": "turret.team" },
                { "id": "barrel", "role": "barrel", "z": 30, "rotatesWith": "turret", "fileBase": "barrel" }
              ],
              "shadowBase": "shadow", "icon": "icon.png", "building": false,
              "someFutureField": { "ignored": true }
            }
        """.trimIndent()
        val rig = json.decodeFromString(StyleUnitRig.serializer(), sample)
        assertEquals("c_turret_t1", rig.unitId)
        assertEquals("ini", rig.entryType)
        assertEquals(1, rig.defaultLod)
        assertEquals(38.6417f, rig.worldSize)
        assertEquals(38.6417f, rig.resolvedTurretWorldSize())
        assertEquals(256, rig.lodSize(1))
        assertEquals(16, rig.lodSize(5))
        assertEquals(0, rig.lodSize(9))
        assertEquals(3, rig.layers.size)
        assertEquals("turret.team", rig.layers[1].teamMaskBase)
        assertEquals("shadow", rig.shadowBase)
        assertEquals(listOf(0.5f, 0.07f), rig.anchor.muzzles[0])
        val manifest = json.decodeFromString(
            StylePackManifest.serializer(),
            """{"schemaVersion":2,"id":"realistic","version":"0.2.0-p1.1","defaultLod":1,"canvas":512,"lods":[512,256,128,64,32,16],"units":["c_tank","hoverTank"]}"""
        )
        assertEquals(listOf("c_tank", "hoverTank"), manifest.units)
        assertEquals(1, manifest.defaultLod)
        assertEquals(listOf(512, 256, 128, 64, 32, 16), manifest.lods)
        assertTrue(manifest.units.isNotEmpty())
        assertNotNull(manifest.version)
    }
}
