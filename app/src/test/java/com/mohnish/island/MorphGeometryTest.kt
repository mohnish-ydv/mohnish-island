package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Test

// v4.2.43 smoothness: MorphGeometry is the exact geometry/alpha
// math IslandRoot used to evaluate in Composition every morph
// frame, extracted so layout/layer/draw lambdas can evaluate it
// in their own phase. These tests pin the values to the
// pre-refactor formulas: any drift here is a visual change.

class MorphGeometryTest {

    private fun frame(
        s: Float,
        expanding: Boolean = true,
        capsuleWidthDp: Float = 136f,
        capsuleHeightDp: Float = 41f,
        replyActive: Boolean = false,
        replyTopDp: Float = 0f,
        pureBlack: Boolean = false
    ) = MorphGeometry.frame(
        s = s,
        expanding = expanding,
        capsuleWidthDp = capsuleWidthDp,
        capsuleHeightDp = capsuleHeightDp,
        expandedWidthDp = 368f,
        expandedHeightDp = 300f,
        pillTopDp = 10f,
        pillHeightDp = 41f,
        expandedTopDp = 40f,
        centreX = 200f,
        screenWidthDp = 400f,
        burnOffsetDp = 2f,
        centreShiftDp = 6f,
        replyActive = replyActive,
        replyTopDp = replyTopDp,
        pureBlack = pureBlack,
        pillContentFactor = 1f,
        capsuleExitAlpha = 1f
    )

    private fun assertFrame(
        f: MorphGeometry.Frame,
        width: Float, height: Float, top: Float, radius: Float,
        left: Float, content: Float, shell: Float, tint: Float,
        pill: Float, dragScale: Float, shadow: Float
    ) {
        val eps = 0.001f
        assertEquals(width, f.widthDp, eps)
        assertEquals(height, f.heightDp, eps)
        assertEquals(top, f.topDp, eps)
        assertEquals(radius, f.radiusDp, eps)
        assertEquals(left, f.leftDp, eps)
        assertEquals(content, f.contentAlpha, eps)
        assertEquals(shell, f.shellAlpha, eps)
        assertEquals(tint, f.shellTintAlpha, eps)
        assertEquals(pill, f.pillAlpha, eps)
        assertEquals(dragScale, f.dragScale, eps)
        assertEquals(shadow, f.shadowElevationDp, eps)
    }

    @Test fun collapsedFrameIsExactPill() {
        assertFrame(
            frame(0f),
            width = 136f, height = 41f, top = 10f, radius = 20.5f,
            left = 140f, content = 0f, shell = 1f, tint = 0f,
            pill = 1f, dragScale = 1f, shadow = 0f
        )
    }

    @Test fun expandedFrameIsExactCard() {
        val f = frame(1f)
        assertFrame(
            f,
            width = 368f, height = 300f, top = 40f, radius = 38f,
            left = 16f, content = 1f, shell = 0f, tint = 0f,
            pill = 0f, dragScale = 0f, shadow = 0f
        )
        assertEquals(40f, f.effectiveTopDp, 0.001f)
    }

    @Test fun midMorphExpandingAndCollapsingAlphas() {
        assertFrame(
            frame(0.5f, expanding = true),
            width = 252f, height = 170.5f, top = 25f,
            radius = 29.25f, left = 78f,
            content = 0.3f, shell = 0.7f, tint = 0.4375f,
            pill = 0f, dragScale = 0.5f, shadow = 0f
        )
        val collapsing = frame(0.5f, expanding = false)
        // Unified alpha window: same alpha both directions,
        // reversing mid-morph cannot pop.
        assertEquals(0.3f, collapsing.contentAlpha, 0.001f)
        assertEquals(0.7f, collapsing.shellAlpha, 0.001f)
        assertEquals(0.4375f, collapsing.shellTintAlpha, 0.001f)
        // Geometry is direction-independent.
        assertEquals(252f, collapsing.widthDp, 0.001f)
        assertEquals(78f, collapsing.leftDp, 0.001f)
    }

    @Test fun overshootAndUndershootMatchOldClamps() {
        // geometryT allows +/-0.03 through; burn/drag/shadow
        // used t.coerceIn(0, 1) in the old composition code.
        assertFrame(
            frame(1.02f),
            width = 372.64f, height = 305.18f, top = 40.6f,
            radius = 38.35f, left = 13.68f,
            content = 1f, shell = 0f, tint = 0f,
            pill = 0f, dragScale = 0f, shadow = 0f
        )
        assertFrame(
            frame(-0.02f),
            width = 131.36f, height = 35.82f, top = 9.4f,
            radius = 20.15f, left = 142.32f,
            content = 0f, shell = 1f, tint = 0f,
            pill = 1f, dragScale = 1f, shadow = 0f
        )
    }

    @Test fun replyAndPureBlackBranches() {
        val reply = frame(1f, replyActive = true, replyTopDp = 120f)
        assertEquals(120f, reply.effectiveTopDp, 0.001f)
        assertEquals(16f, reply.leftDp, 0.001f)
        val pureBlack = frame(0.5f, pureBlack = true)
        assertEquals(0f, pureBlack.shellTintAlpha, 0.001f)
        assertEquals(0f, pureBlack.shadowElevationDp, 0.001f)
    }

    @Test fun pillAlphaHiddenBelowContentWidth() {
        // contentVisibleAtWidth gate: < 112dp grown width.
        assertEquals(
            0f, frame(0f, capsuleWidthDp = 100f).pillAlpha, 0.001f
        )
        assertEquals(
            1f, frame(0f, capsuleWidthDp = 112f).pillAlpha, 0.001f
        )
    }

    @Test fun sweepMatchesPreRefactorFormulas() {
        // Independent re-derivation of the old IslandRoot
        // composition math; guards parameter-order wiring in
        // the extraction across the whole morph range.
        for (s in listOf(-0.03f, 0f, 0.12f, 0.3f, 0.45f, 0.7f,
            0.92f, 1f, 1.03f)) {
            for (expanding in listOf(true, false)) {
                val f = frame(s, expanding = expanding)
                val t = MorphMath.geometryT(s)
                val (waist, bump, lift) = if (!expanding) {
                    IslandMotion.waistJelly(s)
                } else {
                    Triple(1f, 0f, 0f)
                }
                val width = MorphMath.lerp(136f, 368f, t) * waist
                val content = IslandMotion.contentAlpha(s)
                val shell = (1f - content).coerceIn(0f, 1f)
                assertEquals(width, f.widthDp, 0.0001f)
                assertEquals(
                    MorphMath.lerp(41f, 300f, t) + bump,
                    f.heightDp, 0.0001f
                )
                assertEquals(
                    MorphMath.lerp(10f, 40f, t) + lift,
                    f.topDp, 0.0001f
                )
                assertEquals(
                    200f - width / 2f +
                        8f * (1f - t.coerceIn(0f, 1f)),
                    f.leftDp, 0.0001f
                )
                assertEquals(content, f.contentAlpha, 0.0001f)
                assertEquals(shell, f.shellAlpha, 0.0001f)
                assertEquals(
                    MorphMath.shellTintAlpha(s) * shell,
                    f.shellTintAlpha, 0.0001f
                )
            }
        }
    }

    @Test fun capsuleSizeGrowBounceAndUpdateAppear() {
        val eps = 0.001f
        // Grow-in: 28dp dot -> uniform 136dp pill.
        assertEquals(
            28f,
            MorphGeometry.capsuleSize(
                widthProgress = 0f, pillWidthDp = 136f,
                pillHeightDp = 41f, capsuleBounce = false,
                appUpdated = false, capsuleElapsedMs = 0L
            ).widthDp, eps
        )
        assertEquals(
            82f,
            MorphGeometry.capsuleSize(
                widthProgress = 0.5f, pillWidthDp = 136f,
                pillHeightDp = 41f, capsuleBounce = false,
                appUpdated = false, capsuleElapsedMs = 0L
            ).widthDp, eps
        )
        val resting = MorphGeometry.capsuleSize(
            widthProgress = 1f, pillWidthDp = 136f,
            pillHeightDp = 41f, capsuleBounce = false,
            appUpdated = false, capsuleElapsedMs = 0L
        )
        assertEquals(136f, resting.widthDp, eps)
        assertEquals(41f, resting.heightDp, eps)
        // Bounce peak (350ms): width +9.5%, height +3%.
        val peak = MorphGeometry.capsuleSize(
            widthProgress = 1f, pillWidthDp = 136f,
            pillHeightDp = 41f, capsuleBounce = true,
            appUpdated = false, capsuleElapsedMs = 350L
        )
        assertEquals(148.92f, peak.widthDp, eps)
        assertEquals(42.23f, peak.heightDp, eps)
        // App-update appear starts at the 28dp dot.
        assertEquals(
            28f,
            MorphGeometry.capsuleSize(
                widthProgress = 1f, pillWidthDp = 136f,
                pillHeightDp = 41f, capsuleBounce = true,
                appUpdated = true, capsuleElapsedMs = 0L
            ).widthDp, eps
        )
    }
}
