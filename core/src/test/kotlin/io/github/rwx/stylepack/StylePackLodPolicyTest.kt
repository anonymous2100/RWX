package io.github.rwx.stylepack

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StylePackLodPolicyTest {
    private val lods = DEFAULT_STYLE_LODS // 512, 256, 128, 64, 32, 16

    @Test
    fun picksSmallestLodCoveringScreenFootprintWithSupersampling() {
        // c_tank at zoom 1.0: 27.43 px -> 27.43*1.15 = 31.5 -> 32px (lod 4)
        assertEquals(4, StylePackLodPolicy.chooseLod(27.43f, lods))
        // c_turret_t1 at zoom 2.2: 38.64*2.2 = 85.0 px -> 97.8 -> 128px (lod 2)
        assertEquals(2, StylePackLodPolicy.chooseLod(38.64f * 2.2f, lods))
        // c_artillery at max zoom 4.6: 53.71*4.6 = 247 px -> 284 -> 512px (lod 0)
        assertEquals(0, StylePackLodPolicy.chooseLod(53.71f * 4.6f, lods))
        // c_artillery at zoom 1.0: 53.71 px -> 61.8 -> 64px (lod 3)
        assertEquals(3, StylePackLodPolicy.chooseLod(53.71f, lods))
        // landFactory at zoom 1.0: 73.57 px -> 84.6 -> 128px (lod 2)
        assertEquals(2, StylePackLodPolicy.chooseLod(73.57f, lods))
    }

    @Test
    fun clampsAtSmallAndLargeEnds() {
        // far zoom: 8px footprint -> wanted 9.2 -> still 16px (smallest, lod 5)
        assertEquals(5, StylePackLodPolicy.chooseLod(8f, lods))
        // beyond the largest LOD -> largest (lod 0)
        assertEquals(0, StylePackLodPolicy.chooseLod(600f, lods))
        // degenerate inputs -> smallest LOD
        assertEquals(5, StylePackLodPolicy.chooseLod(0f, lods))
        assertEquals(5, StylePackLodPolicy.chooseLod(-5f, lods))
        assertEquals(5, StylePackLodPolicy.chooseLod(Float.NaN, lods))
    }

    @Test
    fun monotonicAcrossZoomRange() {
        val world = 53.71f
        var previous = 5
        var zoom = 0.1f
        while (zoom <= 5.0f) {
            val lod = StylePackLodPolicy.chooseLod(world * zoom, lods)
            // zooming in must never lower the LOD index (texture size never shrinks)
            assertTrue(lod <= previous, "zoom=$zoom picked lod=$lod after $previous")
            previous = lod
            zoom += 0.05f
        }
        assertEquals(0, previous)
    }

    @Test
    fun worksWithCustomLadderOrder() {
        // lods are indexed; the policy compares sizes, not indices
        val custom = listOf(64, 256, 512, 128)
        assertEquals(3, StylePackLodPolicy.chooseLod(100f, custom)) // 115 -> 128 (index 3), not 256 (index 1)
        assertEquals(2, StylePackLodPolicy.chooseLod(500f, custom)) // 575 -> 512 is largest -> index 2
        assertEquals(0, StylePackLodPolicy.chooseLod(4f, custom)) // 4.6 -> 64 is smallest -> index 0
    }
}
