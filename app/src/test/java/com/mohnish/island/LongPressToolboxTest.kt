package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.32 part A: Toolbox long-press + pin history. */
class LongPressToolboxTest {

    private fun migrate(
        hasEnabled: Boolean = false,
        enabled: Boolean = false,
        storedAction: String? = null,
        hasToolboxEnabled: Boolean = false,
        toolboxEnabled: Boolean = true
    ) = LongPressLogic.migrate(
        hasEnabled, enabled, storedAction,
        hasToolboxEnabled, toolboxEnabled
    )

    @Test fun freshInstallDefaultsToToolbox() {
        val r = migrate()
        assertTrue(r.enabled)
        assertEquals("toolbox", r.action)
    }

    @Test fun existingNeverChoseGetsToolbox() {
        // Pre-toolbox user, never touched Tap & press.
        assertEquals(
            LongPressLogic.Migrated(true, "toolbox"), migrate())
        // Enabled long-press but never picked an action
        // (old default screenshot was only a display default).
        assertEquals(
            LongPressLogic.Migrated(true, "toolbox"),
            migrate(hasEnabled = true, enabled = true))
        // Explicitly disabled stays disabled even though the
        // old toolbox toggle defaulted on (key absent):
        // disabled opens nothing.
        assertEquals(
            LongPressLogic.Migrated(false, "toolbox"),
            migrate(hasEnabled = true, enabled = false,
                hasToolboxEnabled = false))
    }

    @Test fun priorChoiceIsKeptAndToolboxDoesNotOpen() {
        for (action in listOf(
            "screenshot", "assistant", "toggle_flashlight",
            "launch_app", "widget", "volume_card"
        )) {
            val r = migrate(
                hasEnabled = true, enabled = true,
                storedAction = action,
                hasToolboxEnabled = true, toolboxEnabled = true)
            assertEquals(action, r.action)
            assertTrue(r.enabled)
            assertEquals(
                LongPressLogic.Outcome.ACTION,
                LongPressLogic.decide(
                    r.enabled, r.action,
                    idle = true, capsule = false))
        }
    }

    @Test fun priorChoiceKeptWhenDisabled() {
        val r = migrate(
            hasEnabled = true, enabled = false,
            storedAction = "screenshot")
        assertEquals(
            LongPressLogic.Migrated(false, "screenshot"), r)
        assertEquals(
            LongPressLogic.Outcome.NONE,
            LongPressLogic.decide(
                r.enabled, r.action, idle = true, capsule = false))
    }

    @Test fun explicitDisableOpensNothing() {
        // Turned long-press off, never chose an action, and
        // never explicitly turned the old toolbox on.
        val r = migrate(hasEnabled = true, enabled = false)
        assertFalse(r.enabled)
        // Default for when they turn it back on is Toolbox.
        assertEquals("toolbox", r.action)
        assertEquals(
            LongPressLogic.Outcome.NONE,
            LongPressLogic.decide(
                r.enabled, r.action, idle = true, capsule = false))
    }

    @Test fun explicitToolboxOffIsRespected() {
        // Old toggle off + long-press on, no action chosen:
        // was screenshot, stays screenshot, no toolbox.
        assertEquals(
            LongPressLogic.Migrated(true, "screenshot"),
            migrate(hasEnabled = true, enabled = true,
                hasToolboxEnabled = true, toolboxEnabled = false))
        // Old toggle off + long-press off/absent: stays off.
        assertEquals(
            LongPressLogic.Migrated(false, "screenshot"),
            migrate(hasEnabled = true, enabled = false,
                hasToolboxEnabled = true, toolboxEnabled = false))
        assertEquals(
            LongPressLogic.Migrated(false, "screenshot"),
            migrate(hasToolboxEnabled = true,
                toolboxEnabled = false))
    }

    @Test fun explicitToolboxOnWithLongPressOffMigrates() {
        // v4.2.31: toolbox opened precisely in this state.
        assertEquals(
            LongPressLogic.Migrated(true, "toolbox"),
            migrate(hasEnabled = true, enabled = false,
                hasToolboxEnabled = true, toolboxEnabled = true))
    }

    @Test fun chosenActionWithoutEnabledKeyImpliesOn() {
        assertEquals(
            LongPressLogic.Migrated(true, "screenshot"),
            migrate(storedAction = "screenshot"))
        assertEquals(
            LongPressLogic.Migrated(true, "toolbox"),
            migrate(storedAction = "toolbox"))
    }

    @Test fun blankStoredActionIsNoChoice() {
        assertEquals(
            LongPressLogic.Migrated(true, "toolbox"),
            migrate(storedAction = "  "))
    }

    @Test fun decideToolboxOnlyWhenSelectedAndIdle() {
        assertEquals(
            LongPressLogic.Outcome.TOOLBOX,
            LongPressLogic.decide(true, "toolbox",
                idle = true, capsule = false))
        // Never over a live card or a capsule.
        assertEquals(
            LongPressLogic.Outcome.NONE,
            LongPressLogic.decide(true, "toolbox",
                idle = false, capsule = false))
        assertEquals(
            LongPressLogic.Outcome.NONE,
            LongPressLogic.decide(true, "toolbox",
                idle = true, capsule = true))
        // Disabled opens nothing, whatever is selected.
        assertEquals(
            LongPressLogic.Outcome.NONE,
            LongPressLogic.decide(false, "toolbox",
                idle = true, capsule = false))
        assertEquals(
            LongPressLogic.Outcome.NONE,
            LongPressLogic.decide(false, "screenshot",
                idle = true, capsule = false))
        // Other actions keep their previous reach.
        assertEquals(
            LongPressLogic.Outcome.ACTION,
            LongPressLogic.decide(true, "screenshot",
                idle = false, capsule = true))
    }

    @Test fun toolboxIsALongPressOption() {
        assertEquals("Toolbox", Actions.label("toolbox"))
        assertTrue(
            Actions.SHORTCUTS.any { it.first == "toolbox" })
    }

    @Test fun scanLabelsNeverOpenCamera() {
        assertEquals(
            "Scan code", ToolboxLogic.label("qr") { it })
        assertEquals(
            "Scan document", ToolboxLogic.label("doc") { it })
    }

    // ---- HUD ----

    @Test fun hudHeightIsAbout55Percent() {
        assertEquals(440, HudLogic.heightDp(800f))
        assertEquals(484, HudLogic.heightDp(880f))
        // Clamped on very small / large screens.
        assertEquals(340, HudLogic.heightDp(500f))
        assertEquals(620, HudLogic.heightDp(1400f))
        assertTrue(HudLogic.isHudMode("pin_entry"))
        assertTrue(HudLogic.isHudMode("scans"))
        assertFalse(HudLogic.isHudMode(null))
        assertFalse(HudLogic.isHudMode("grid"))
    }

    @Test fun islandTimerMath() {
        assertEquals(
            30_000L, IslandTimerLogic.remainingMs(100_000L, 70_000L))
        assertEquals(
            0L, IslandTimerLogic.remainingMs(100_000L, 120_000L))
        assertEquals(
            160_000L,
            IslandTimerLogic.deadlineAfterAddMinute(100_000L, 70_000L))
        // Expired timer +1m counts from now, not the past.
        assertEquals(
            180_000L,
            IslandTimerLogic.deadlineAfterAddMinute(100_000L, 120_000L))
    }

    // ---- Pin history ----

    @Test fun pinHistoryNewestFirstDedupedCapped() {
        var pins = emptyList<String>()
        pins = PinHistoryLogic.added(pins, "  milk ")
        pins = PinHistoryLogic.added(pins, "call mum")
        pins = PinHistoryLogic.added(pins, "milk")
        assertEquals(listOf("milk", "call mum"), pins)
        // Blank never saved.
        assertEquals(pins, PinHistoryLogic.added(pins, "   "))
        // Cap.
        var many = emptyList<String>()
        for (i in 1..40) {
            many = PinHistoryLogic.added(many, "pin $i")
        }
        assertEquals(PinHistoryLogic.MAX, many.size)
        assertEquals("pin 40", many.first())
        // Long text trimmed to the entry limit.
        assertEquals(
            PinHistoryLogic.MAX_CHARS,
            PinHistoryLogic.added(
                emptyList(), "x".repeat(200)).first().length)
    }

    @Test fun pinHistoryDeleteSingleAndAll() {
        val pins = listOf("a", "b", "c")
        assertEquals(
            listOf("a", "c"), PinHistoryLogic.removed(pins, "b"))
        assertEquals(pins, PinHistoryLogic.removed(pins, "zzz"))
        assertEquals(
            emptyList<String>(),
            PinHistoryLogic.decode(
                PinHistoryLogic.encode(emptyList())))
    }

    @Test fun pinHistoryEncodeRoundTrip() {
        val pins = listOf(
            "plain",
            "with \\ backslash",
            "with\nnewline",
            "emoji 🫶 and · dots",
            "trailing space kept inside  x"
        )
        assertEquals(
            pins,
            PinHistoryLogic.decode(
                PinHistoryLogic.encode(pins)))
        assertEquals(
            emptyList<String>(), PinHistoryLogic.decode(""))
        assertEquals(
            emptyList<String>(), PinHistoryLogic.decode("  "))
    }
}
