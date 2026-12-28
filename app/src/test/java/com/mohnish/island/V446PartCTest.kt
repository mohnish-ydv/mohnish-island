package com.mohnish.island

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v446 part C: IslandService safe-mode gates + FGS stop,
 * self-reposting loop guards, bounded media art decode,
 * notification text caps. Pure logic where possible,
 * source-scan gates for the lifecycle wiring (same style
 * as BalLaunchGateTest).
 */
class V446PartCTest {

    private fun mainDir(): File {
        var dir: File? = File(System.getProperty("user.dir"))
        repeat(6) {
            val d = dir ?: return@repeat
            for (rel in listOf(
                "src/main/java/com/mohnish/island",
                "app/src/main/java/com/mohnish/island"
            )) {
                val f = File(d, rel)
                if (File(f, "IslandService.kt").isFile) return f
            }
            dir = d.parentFile
        }
        error("main source dir not found from user.dir")
    }

    private fun src(name: String): String =
        File(mainDir(), name).readText()

    /** Source between [start] marker and the next [end]. */
    private fun segment(
        text: String, start: String, end: String
    ): String {
        val a = text.indexOf(start)
        assertTrue("missing marker: $start", a >= 0)
        val b = text.indexOf(end, a + start.length)
        assertTrue("missing end marker: $end", b > a)
        return text.substring(a, b)
    }

    // -- Media art bounds ------------------------------------

    @Test fun artSampleSize() {
        assertEquals(1, MediaArtBounds.sampleSize(512, 512))
        assertEquals(1, MediaArtBounds.sampleSize(1024, 768))
        assertEquals(2, MediaArtBounds.sampleSize(2048, 2048))
        assertEquals(4, MediaArtBounds.sampleSize(4000, 4000))
        assertEquals(4, MediaArtBounds.sampleSize(4000, 500))
        assertEquals(1, MediaArtBounds.sampleSize(0, 0))
        assertEquals(1, MediaArtBounds.sampleSize(-5, 100))
    }

    @Test fun artScaledSize() {
        assertEquals(
            512 to 512, MediaArtBounds.scaledSize(4000, 4000)
        )
        assertEquals(
            512 to 288, MediaArtBounds.scaledSize(1280, 720)
        )
        assertEquals(
            300 to 200, MediaArtBounds.scaledSize(300, 200)
        )
        assertEquals(
            512 to 100, MediaArtBounds.scaledSize(513, 100)
        )
        assertEquals(
            1 to 512, MediaArtBounds.scaledSize(1, 4000)
        )
    }

    @Test fun artDecodeIsSampledAndGuarded() {
        val media = src("MediaSource.kt")
        assertTrue(media.contains("inJustDecodeBounds = true"))
        assertTrue(media.contains("MediaArtBounds.sampleSize("))
        assertTrue(media.contains("boundedArtOrNull("))
    }

    // -- Notification text caps ------------------------------

    @Test fun notificationCaps() {
        assertEquals("", NotificationTextCaps.cap(null, 500))
        assertEquals("hi", NotificationTextCaps.cap("hi", 500))
        assertEquals(
            500,
            NotificationTextCaps.cap(
                "x".repeat(5_000), NotificationTextCaps.TITLE
            ).length
        )
        assertEquals(
            1_000,
            NotificationTextCaps.cap(
                "x".repeat(5_000), NotificationTextCaps.TEXT
            ).length
        )
        assertEquals(
            4_000,
            NotificationTextCaps.cap(
                "x".repeat(9_000), NotificationTextCaps.BIG_TEXT
            ).length
        )
        // Surrogate pair is never split at the cut.
        val emoji = "ab\uD83D\uDE00cd"
        assertEquals("ab", NotificationTextCaps.cap(emoji, 3))
        assertEquals(
            "ab\uD83D\uDE00", NotificationTextCaps.cap(emoji, 4)
        )
    }

    @Test fun notificationCapsAppliedAtEntry() {
        val gravl = src("GravlNotificationListenerService.kt")
        val entry = segment(
            gravl, "val rawTitle", "val messageTexts"
        )
        assertTrue(entry.contains("NotificationTextCaps.TITLE"))
        assertTrue(entry.contains("NotificationTextCaps.TEXT"))
        assertTrue(entry.contains("NotificationTextCaps.BIG_TEXT"))
    }

    // -- IslandService safe gates ----------------------------

    @Test fun serviceSafeGates() {
        val svc = src("IslandService.kt")
        // onCreate: safe check, minimal foreground, stop.
        val onCreate = segment(
            svc, "override fun onCreate()",
            "override fun onStartCommand"
        )
        assertTrue(onCreate.contains("safeMode(this)") || onCreate.contains("if (safeMode(this))"))
        assertTrue(
            onCreate.contains("startForegroundWithNotification()")
        )
        assertTrue(onCreate.contains("cancelRevivalNets(this)"))
        assertTrue(onCreate.contains("stopSelf()"))
        // onStartCommand: safe/master foreground-then-stop.
        val onStart = segment(
            svc, "override fun onStartCommand",
            "override fun onTaskRemoved"
        )
        assertTrue(onStart.contains("val safe = safeMode(this)"))
        assertTrue(onStart.contains("if (safe || !master)"))
        assertTrue(onStart.contains("START_NOT_STICKY"))
        // start / arms / nets refuse in safe mode.
        assertTrue(
            segment(svc, "fun start(context: Context)",
                "fun stop(context: Context)")
                .contains("safeMode(context)")
        )
        assertTrue(
            segment(svc, "fun armCrashNet",
                "fun scheduleExpeditedRevival")
                .contains("!safeMode(context)")
        )
        assertTrue(
            segment(svc, "fun armHeartbeat",
                "private fun scheduleAlarm")
                .contains("!safeMode(context)")
        )
        assertTrue(
            segment(svc, "fun scheduleRestart",
                "fun armCrashNet")
                .contains("if (safeMode(context)) return")
        )
        assertTrue(
            segment(svc, "fun scheduleWatchdogJob",
                "class IslandWatchdogJobService")
                .contains("if (safeMode(context)) return")
        )
        // Watchdog + restart + boot receivers gate and cancel.
        for (cls in listOf(
            "class IslandWatchdogJobService",
            "class RestartReceiver",
            "class BootReceiver"
        )) {
            val body = svc.substring(svc.indexOf(cls))
            assertTrue(
                "$cls safe gate",
                body.contains("safeMode(") &&
                    body.contains("cancelRevivalNets(")
            )
        }
        // Both-fail foreground: Boolean result, callers stop.
        assertTrue(
            svc.contains(
                "private fun startForegroundWithNotification()" +
                    ": Boolean"
            )
        )
        assertTrue(
            svc.contains(
                "if (!startForegroundWithNotification())"
            )
        )
    }

    // -- Self-reposting loops --------------------------------

    @Test fun loopsThrowableGuardedWithFinallyRepost() {
        val battery = segment(
            src("Sources.kt"), "private val statsPoll",
            "fun setStatsVisible"
        )
        assertTrue(battery.contains("catch (t: Throwable)"))
        assertTrue(battery.contains("finally"))
        assertTrue(battery.contains("postDelayed(this, 1000)"))

        val call = segment(
            src("CallControls.kt"), "private fun startPolling()",
            "private fun cleanup"
        )
        assertTrue(call.contains("catch (t: Throwable)"))
        assertTrue(call.contains("finally"))
        assertTrue(call.contains("postDelayed(this, 500L)"))

        val mirror = segment(
            src("Features442.kt"), "private val tick",
            "private fun sync()"
        )
        assertTrue(mirror.contains("catch (t: Throwable)"))
        assertTrue(mirror.contains("finally"))
        assertTrue(mirror.contains("postDelayed(this, 1_000)"))

        val banner = segment(
            src("IslandService.kt"), "private val bannerVerify",
            "override fun onCreate()"
        )
        assertTrue(banner.contains("catch (t: Throwable)"))
        assertTrue(banner.contains("finally"))
        assertTrue(banner.contains("postDelayed(this, 60_000L)"))
    }
}
