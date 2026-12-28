package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Circle-to-select crop adjustment: after the lasso the
 * rect must enlarge/shrink by its handles and move by
 * its inside — never a fixed auto-scan box.
 */
class SenseCropAdjustTest {

    private val r = SenseRect(100f, 200f, 500f, 600f)
    private val w = 1080f
    private val h = 2400f
    private val min = 120f

    private fun adj(
        handle: SenseScanLogic.CropHandle, dx: Float, dy: Float
    ) = SenseScanLogic.adjustCrop(r, handle, dx, dy, w, h, min)

    @Test fun cornerDragEnlarges() {
        val out = adj(SenseScanLogic.CropHandle.BOTTOM_RIGHT, 80f, 60f)
        assertEquals(SenseRect(100f, 200f, 580f, 660f), out)
    }

    @Test fun cornerDragShrinks() {
        val out = adj(SenseScanLogic.CropHandle.TOP_LEFT, 50f, 40f)
        assertEquals(SenseRect(150f, 240f, 500f, 600f), out)
    }

    @Test fun edgeDragResizesOneAxisOnly() {
        val out = adj(SenseScanLogic.CropHandle.RIGHT, -100f, 999f)
        assertEquals(SenseRect(100f, 200f, 400f, 600f), out)
    }

    @Test fun shrinkStopsAtMinSizeNeverInverts() {
        val out = adj(SenseScanLogic.CropHandle.LEFT, 10000f, 0f)
        assertEquals(min, out.width, 0.01f)
        assertEquals(500f, out.right, 0.01f)
        val out2 = adj(SenseScanLogic.CropHandle.BOTTOM, 0f, -10000f)
        assertEquals(min, out2.height, 0.01f)
        assertEquals(200f, out2.top, 0.01f)
    }

    @Test fun enlargeClampsToScreen() {
        val out = adj(
            SenseScanLogic.CropHandle.BOTTOM_RIGHT, 10000f, 10000f
        )
        assertEquals(w, out.right, 0.01f)
        assertEquals(h, out.bottom, 0.01f)
    }

    @Test fun insideDragMovesKeepingSize() {
        val out = adj(SenseScanLogic.CropHandle.MOVE, 30f, -50f)
        assertEquals(SenseRect(130f, 150f, 530f, 550f), out)
        val clamped = adj(SenseScanLogic.CropHandle.MOVE, -10000f, 10000f)
        assertEquals(0f, clamped.left, 0.01f)
        assertEquals(h, clamped.bottom, 0.01f)
        assertEquals(400f, clamped.width, 0.01f)
    }

    @Test fun hitTestCornersEdgesInsideOutside() {
        val g = 60f
        fun hit(x: Float, y: Float) =
            SenseScanLogic.hitCropHandle(r, x, y, g)
        assertEquals(
            SenseScanLogic.CropHandle.TOP_LEFT, hit(110f, 190f)
        )
        assertEquals(
            SenseScanLogic.CropHandle.BOTTOM_RIGHT, hit(490f, 610f)
        )
        assertEquals(SenseScanLogic.CropHandle.LEFT, hit(95f, 400f))
        assertEquals(SenseScanLogic.CropHandle.BOTTOM, hit(300f, 605f))
        assertEquals(SenseScanLogic.CropHandle.MOVE, hit(300f, 400f))
        assertEquals(SenseScanLogic.CropHandle.NONE, hit(30f, 400f))
        assertEquals(SenseScanLogic.CropHandle.NONE, hit(300f, 900f))
    }
}
