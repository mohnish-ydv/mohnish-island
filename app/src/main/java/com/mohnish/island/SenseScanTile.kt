package com.mohnish.island

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Screen Sense Quick Settings tile (v4.2.66).
 *
 * Honest trigger note: the two-finger press-and-hold that
 * ColorOS uses is detected by the system framework; no
 * third-party app can receive raw multi-touch over other
 * apps without touch-exploration (which breaks normal
 * touch). Island ships the triggers it can actually own:
 * Toolbox tile, this QS tile, and pill long-press (user
 * choice in Shortcuts; Toolbox stays the default).
 */
class ScreenSenseTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.let { tile ->
            tile.label = "Screen Sense"
            tile.state = Tile.STATE_INACTIVE
            tile.updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            DiagLog.log(
                DiagLog.STATE, "senseScan qs tile locked ignored"
            )
            return
        }
        // Collapse the shade onto the trampoline; capture
        // waits for the shade to leave so it reads the app
        // underneath, not Quick Settings.
        val intent = Intent(this, SenseScanTrampolineActivity::class.java)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(
                        this, 1, intent,
                        PendingIntent.FLAG_IMMUTABLE or
                            PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.STATE,
                "senseScan qs tile failed " +
                    e.javaClass.simpleName
            )
            SenseScanHub.trigger(this, "qs_tile", settleMs = 600)
        }
    }
}

/** Transparent, no UI: collapses QS, starts the scan. */
class SenseScanTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            SenseScanHub.trigger(this, "qs_tile", settleMs = 550)
        } finally {
            finish()
        }
    }
}
