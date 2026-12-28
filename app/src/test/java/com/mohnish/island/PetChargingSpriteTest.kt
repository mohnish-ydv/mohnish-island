package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Master prompt Phase 2-4: sprite frame mapping is the
 *  single timing source shared by gallery + island. */
class PetChargingSpriteTest {

    @Test fun frameMappingCoversWholeStory() {
        val d = PetChargingSprite.DURATION_MS
        assertEquals(0, PetChargingSprite.frameAt(0, d))
        assertEquals(
            PetChargingSprite.FRAMES / 2,
            PetChargingSprite.frameAt(d / 2, d))
        assertEquals(
            PetChargingSprite.FRAMES - 1,
            PetChargingSprite.frameAt(d, d))
        // Holds final pose after completion, never wraps.
        assertEquals(
            PetChargingSprite.FRAMES - 1,
            PetChargingSprite.frameAt(d * 3, d))
        assertEquals(0, PetChargingSprite.frameAt(-50, d))
    }

    @Test fun sheetGeometryIsConsistent() {
        assertEquals(
            PetChargingSprite.FRAMES,
            PetChargingSprite.COLS * PetChargingSprite.ROWS)
        assertTrue(PetChargingSprite.FRAME_W >
            PetChargingSprite.FRAME_H)
    }
}
