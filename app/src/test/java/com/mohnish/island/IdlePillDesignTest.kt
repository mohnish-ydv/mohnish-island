package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Idle pill redesign board geometries (2026-12-27):
 * one cluster, real dead zone only. Every case prints
 * a BOARD line (captured for the proof board) and
 * asserts: no element under the camera, interior gap
 * <= 8dp (old phantom-gap design: ~35dp), readable
 * type, content inside the uniform 136x41 shell.
 */
class IdlePillDesignTest {

    private fun rect(l: Float, r: Float) =
        PillCutoutLogic.RectDp(l, 0f, r, 28f)

    private fun board(name: String, z: IdlePillGeometry.Zones) {
        println(
            "BOARD $name mode=${z.mode} " +
                "pet=${fmt(z.petLeftDp)}+${fmt(z.petSizeDp)} " +
                "time=${fmt(z.timeLeftDp)}+${fmt(z.timeWidthDp)}@${z.timeFontSp}sp " +
                "icon=${fmt(z.batteryIconLeftDp)}+${fmt(z.batteryIconWidthDp)} " +
                "batt=${fmt(z.batteryLeftDp)}+${fmt(z.batteryWidthDp)}@${z.batteryFontSp}sp " +
                "dead=${fmt(z.deadLeftDp)}..${fmt(z.deadRightDp)} " +
                "maxGap=${fmt(z.maxInteriorGapDp)} " +
                "content=${fmt(z.contentLeftDp)}..${fmt(z.contentRightDp)}"
        )
        assertTrue("$name gap ${z.maxInteriorGapDp}",
            z.maxInteriorGapDp <= 8.01f)
        assertTrue("$name left pad", z.contentLeftDp >= 3.9f)
        assertTrue("$name right pad", z.contentRightDp <= 132.1f)
        if (z.deadRightDp > z.deadLeftDp) {
            val els = listOf(
                z.petLeftDp to z.petLeftDp + z.petSizeDp,
                z.timeLeftDp to z.timeLeftDp + z.timeWidthDp,
                z.batteryIconLeftDp to
                    z.batteryIconLeftDp + z.batteryIconWidthDp,
                z.batteryLeftDp to
                    z.batteryLeftDp + z.batteryWidthDp
            ).filter { it.second > it.first }
            for ((l, r) in els) assertTrue(
                "$name element $l..$r under camera " +
                    "${z.deadLeftDp}..${z.deadRightDp}",
                r <= z.deadLeftDp + 0.01f ||
                    l >= z.deadRightDp - 0.01f)
        }
    }

    private fun fmt(v: Float) = "%.1f".format(v)

    @Test fun k12x_leftPunchHole_oneCluster_noPhantomGap() {
        // K12x: punch-hole top-left, centred pill does
        // not contain it -> forbidden list is empty.
        val z = IdlePillGeometry.zones(
            forbidden = emptyList(), showPet = true,
            timeText = "15:54", batteryText = "66%")
        board("k12x-cluster", z)
        assertEquals(IdlePillGeometry.Mode.CLUSTER, z.mode)
        assertEquals(0f, z.deadRightDp - z.deadLeftDp, 0.01f)
        assertTrue("pet hero", z.petSizeDp >= 28f)
        assertTrue("time readable", z.timeFontSp >= 14f)
        assertTrue("batt readable", z.batteryFontSp >= 13f)
        // Centred cluster: symmetric outer pads.
        assertEquals(z.contentLeftDp,
            136f - z.contentRightDp, 1.0f)
        // Old design interior empty ~35dp; new <= 8.
        assertTrue(z.maxInteriorGapDp <= 8f)
    }

    @Test fun centreNotch_wingsSnugToCamera() {
        // 24dp hole + 4dp clearance each side = 32 dead.
        val z = IdlePillGeometry.zones(
            forbidden = listOf(rect(52f, 84f)),
            showPet = true,
            timeText = "15:54", batteryText = "66%")
        board("centre-notch-wings", z)
        assertEquals(IdlePillGeometry.Mode.WINGS, z.mode)
        // Pet hero centred in leading wing; stacked
        // time/battery snug right of camera, full size
        // (ring+% in one wing = pet20 + 10.5sp, rejected).
        assertTrue(z.stacked)
        assertEquals(34f, z.petSizeDp, 0.01f)
        assertEquals(9f, z.petLeftDp, 0.01f)
        assertTrue(z.timeLeftDp >= 86f)
        // v4.2.81: real % advance + 8dp right pad mean
        // stacked type steps to 13sp in a 52dp wing —
        // never clipped beats nominal 15sp.
        assertTrue(z.timeFontSp >= 13f)
        assertTrue(z.batteryFontSp >= 12f)
        assertTrue(z.contentRightDp <= 128.1f)
    }

    @Test fun wideNotch_stillFitsReadable() {
        val z = IdlePillGeometry.zones(
            forbidden = listOf(rect(44f, 92f)),
            showPet = true,
            timeText = "23:59", batteryText = "100%")
        board("wide-notch", z)
        assertTrue(z.timeFontSp >= 10f)
        assertTrue(z.batteryFontSp >= 9f)
        assertTrue(z.petSizeDp >= 20f)
    }

    @Test fun edgeCutoutInsidePill_clusterInClearSegment() {
        val z = IdlePillGeometry.zones(
            forbidden = listOf(rect(0f, 30f)),
            showPet = true,
            timeText = "15:54", batteryText = "66%")
        board("edge-cutout", z)
        assertEquals(IdlePillGeometry.Mode.CLUSTER, z.mode)
        assertTrue(z.contentLeftDp >= 34f)
    }

    @Test fun widestValues_clusterFits() {
        val z = IdlePillGeometry.zones(
            showPet = true,
            timeText = "23:59", batteryText = "100%")
        board("widest-cluster", z)
        assertEquals(IdlePillGeometry.Mode.CLUSTER, z.mode)
        assertTrue(z.timeFontSp >= 13f)
    }

    @Test fun petOnlyAndNoTime_cluster() {
        val petBatt = IdlePillGeometry.zones(
            showPet = true, timeText = null,
            batteryText = "92%")
        board("pet-battery", petBatt)
        assertTrue(petBatt.petSizeDp >= 32f)
        val petOnly = IdlePillGeometry.zones(
            showPet = true, timeText = null,
            batteryText = null)
        board("pet-only", petOnly)
        assertEquals(68f,
            petOnly.petLeftDp + petOnly.petSizeDp / 2f, 1f)
    }

    @Test fun petOff_timeIconPercentClusterAndWings() {
        val cluster = IdlePillGeometry.zones(
            showPet = false, timeText = "9:41",
            batteryText = "92%")
        board("no-pet-cluster", cluster)
        assertTrue(cluster.batteryIconWidthDp > 0f)
        assertTrue(cluster.timeFontSp >= 14.5f)
        val wings = IdlePillGeometry.zones(
            forbidden = listOf(rect(52f, 84f)),
            showPet = false, timeText = "15:54",
            batteryText = "66%")
        board("no-pet-wings", wings)
        assertEquals(IdlePillGeometry.Mode.WINGS, wings.mode)
    }

    @Test fun largeFontScaleAndNarrowPill_stayInside() {
        val big = IdlePillGeometry.zones(
            showPet = true, timeText = "15:54",
            batteryText = "66%", fontScale = 1.3f)
        board("fontscale-1.3", big)
        val narrow = IdlePillGeometry.zones(
            pillWidthDp = 116f, showPet = true,
            timeText = "15:54", batteryText = "66%")
        println("BOARD narrow-116 content=" +
            "${fmt(narrow.contentLeftDp)}.." +
            fmt(narrow.contentRightDp) +
            " gap=${fmt(narrow.maxInteriorGapDp)}")
        assertTrue(narrow.contentRightDp <= 112.1f)
        assertTrue(narrow.maxInteriorGapDp <= 8.01f)
        val short = IdlePillGeometry.zones(
            pillHeightDp = 36f, showPet = true,
            timeText = "15:54", batteryText = "66%")
        board("height-36", short)
        assertTrue(short.petSizeDp <= 29f)
    }
}
