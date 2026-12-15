package com.mohnish.island

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import androidx.compose.ui.graphics.Color

enum class CardType(val key: String, val heightDp: Int, val condensedDp: Int) {
    MEDIA("media", 216, 152),
    GRAVL("gravl", 188, 100),
    NAVIGATION("navigation", 208, 120),
    FLASHLIGHT("flashlight", 140, 140),
    CLOCK("clock", 148, 148),
    CHARGING("charging", 148, 148),
    SPORTS("sports_score", 324, 112),
    VOICE("voice_recorder", 135, 112),
    PROGRESS("progress_indication", 156, 118),
    VOLUME("volume", 132, 132),
    BRIGHTNESS("brightness", 132, 132),
    WIDGET("widget", 183, 183);

    companion object {
        fun fromKey(key: String): CardType? = entries.firstOrNull { it.key == key }
    }
}

data class CardAction(
    val id: String,
    val label: String,
    val pendingIntent: PendingIntent? = null,
    val remoteInputKey: String? = null,
    val remoteInputLabel: String? = null,
    /** Notification.Action.getSemanticAction() (0 = none). Locale-proof
     *  matching key for pause/answer/reply etc. (v4.2.2). */
    val semanticAction: Int = 0
)

/** One live island card. Flexible fields; UI renders per type. */
data class CardData(
    val type: CardType,
    val id: String = type.key,
    val title: String = "",
    val subtitle: String = "",
    val body: String = "",
    val appName: String = "",
    val packageName: String = "",
    val iconBitmap: Bitmap? = null,
    val artBitmap: Bitmap? = null,
    val accent: Color = Color.White,
    val progress: Float = -1f,          // 0..1, -1 = none
    val percent: Int = -1,
    val isPlaying: Boolean = false,
    val isOn: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val timeText: String = "",
    val labelText: String = "",
    val actions: List<CardAction> = emptyList(),
    val contentIntent: PendingIntent? = null,
    val extra: Map<String, String> = emptyMap(),
    /** Preview cards are immune to live-source removeType (audit §1). */
    val isPreview: Boolean = false,
    /** Ongoing notification (order/upload/call): status store, no timer. */
    val isOngoing: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

/** 30 capsule events (spec §3.1 / animations §5.1 colours). */
enum class CapsuleEvent(val key: String, val label: String, val color: Color) {
    LOW_BATTERY_20("event_low_battery", "Low Battery 20%", Color(0xFFFF2D55)),
    LOW_BATTERY_10("event_low_battery", "Low Battery 10%", Color(0xFFFF2D55)),
    LOW_BATTERY_5("event_low_battery", "Low Battery 5%", Color(0xFFFF2D55)),
    DEVICE_UNLOCKED("event_device_unlocked", "Unlocked", Color(0xFF5AC8FA)),
    APP_UPDATED("event_app_updated", "Updated", Color(0xFF9D7BFF)),
    WIFI_CONNECTED("event_wifi_connected", "WiFi Connected", Color(0xFF32ADE6)),
    WIFI_DISCONNECTED("event_wifi_disconnected", "WiFi Disconnected", Color(0xFFEBEBF5)),
    HEADPHONES_CONNECTED("event_headphones_connected", "Headphones Connected", Color(0xFF34C759)),
    HEADPHONES_DISCONNECTED("event_headphones_disconnected", "Headphones Disconnected", Color(0xFFEBEBF5)),
    BLUETOOTH_CONNECTED("event_bluetooth_connected", "Bluetooth Connected", Color(0xFF0A84FF)),
    BLUETOOTH_DISCONNECTED("event_bluetooth_disconnected", "Bluetooth Disconnected", Color(0xFFEBEBF5)),
    AIRPLANE_MODE_ON("event_airplane_on", "Airplane Mode On", Color(0xFFFF9500)),
    AIRPLANE_MODE_OFF("event_airplane_off", "Airplane Mode Off", Color(0xFFEBEBF5)),
    HOTSPOT_ENABLED("event_hotspot_enabled", "Hotspot Enabled", Color(0xFF30B0C7)),
    HOTSPOT_DISABLED("event_hotspot_disabled", "Hotspot Disabled", Color(0xFFEBEBF5)),
    VPN_ENABLED("event_vpn_enabled", "VPN Enabled", Color(0xFF0A84FF)),
    VPN_DISABLED("event_vpn_disabled", "VPN Disabled", Color(0xFFEBEBF5)),
    DND_ENABLED("event_dnd_enabled", "Do Not Disturb On", Color(0xFFAF52DE)),
    DND_DISABLED("event_dnd_disabled", "Do Not Disturb Off", Color(0xFFEBEBF5)),
    ADAPTIVE_BRIGHTNESS_ENABLED("event_adaptive_brightness_enabled", "Adaptive Brightness On", Color(0xFFFFCC00)),
    ADAPTIVE_BRIGHTNESS_DISABLED("event_adaptive_brightness_disabled", "Adaptive Brightness Off", Color(0xFFEBEBF5)),
    DARK_THEME_ENABLED("event_dark_theme_enabled", "Dark Theme On", Color(0xFF5856D6)),
    DARK_THEME_DISABLED("event_dark_theme_disabled", "Dark Theme Off", Color(0xFFEBEBF5)),
    AUTO_ROTATE_ENABLED("event_auto_rotate_enabled", "Auto-rotate On", Color(0xFF34C759)),
    AUTO_ROTATE_DISABLED("event_auto_rotate_disabled", "Auto-rotate Off", Color(0xFFEBEBF5)),
    SOUND_PROFILE_SILENT("event_sound_profile", "Silent", Color(0xFF2FB9F0)),
    SOUND_PROFILE_VIBRATE("event_sound_profile", "Vibrate", Color(0xFF2FB9F0)),
    SOUND_PROFILE_SOUND("event_sound_profile", "Sound", Color(0xFF2FB9F0)),
    USB_MOUNTED("event_usb_mounted", "USB Connected", Color(0xFF34C759)),
    USB_UNMOUNTED("event_usb_unmounted", "USB Disconnected", Color(0xFFEBEBF5))
}

/** Sound-profile capsule: icon + check only, thick blue outline (2026-12-14). */
val CapsuleEvent.isSoundProfile: Boolean
    get() = this == CapsuleEvent.SOUND_PROFILE_SILENT ||
        this == CapsuleEvent.SOUND_PROFILE_VIBRATE ||
        this == CapsuleEvent.SOUND_PROFILE_SOUND

data class CapsuleData(
    val event: CapsuleEvent,
    val text: String = event.label,
    val icon: Icon? = null,
    val postedAtElapsed: Long = android.os.SystemClock.elapsedRealtime()
)

/** 26 capsule setting rows: key, title, hint (empty = title only). */
val CAPSULE_ROWS = listOf(
    Triple("event_low_battery", "Low Battery Warning", "At 20%, 10% and 5%"),
    Triple("event_device_unlocked", "Device Unlocked", ""),
    Triple("event_app_updated", "App Updated", ""),
    Triple("event_wifi_connected", "WiFi Connected", ""),
    Triple("event_wifi_disconnected", "WiFi Disconnected", ""),
    Triple("event_headphones_connected", "Headphones Connected", ""),
    Triple("event_headphones_disconnected", "Headphones Disconnected", ""),
    Triple("event_bluetooth_connected", "Bluetooth Connected", ""),
    Triple("event_bluetooth_disconnected", "Bluetooth Disconnected", ""),
    Triple("event_airplane_on", "Airplane Mode On", ""),
    Triple("event_airplane_off", "Airplane Mode Off", ""),
    Triple("event_hotspot_enabled", "Hotspot Enabled", ""),
    Triple("event_hotspot_disabled", "Hotspot Disabled", ""),
    Triple("event_vpn_enabled", "VPN Enabled", ""),
    Triple("event_vpn_disabled", "VPN Disabled", ""),
    Triple("event_dnd_enabled", "Do Not Disturb Enabled", ""),
    Triple("event_dnd_disabled", "Do Not Disturb Disabled", ""),
    Triple("event_adaptive_brightness_enabled", "Adaptive Brightness Enabled", ""),
    Triple("event_adaptive_brightness_disabled", "Adaptive Brightness Disabled", ""),
    Triple("event_dark_theme_enabled", "Dark Theme Enabled", ""),
    Triple("event_dark_theme_disabled", "Dark Theme Disabled", ""),
    Triple("event_auto_rotate_enabled", "Auto-rotate Enabled", ""),
    Triple("event_auto_rotate_disabled", "Auto-rotate Disabled", ""),
    Triple("event_sound_profile", "Sound Profile Changed", ""),
    Triple("event_usb_mounted", "USB Device Mounted", ""),
    Triple("event_usb_unmounted", "USB Device Unmounted", "")
)

object Tokens {
    val CardBg = Color(0xFF0C1017)
    val PillBg = Color(0xFF000000)
    val MediaLayer1 = Color(0xFF1C2430)
    val MediaLayer2 = Color(0xFF1F2A36)
    val ChargingGreen = Color(0xFF1BC36B)
    val ChargingGreenBright = Color(0xFF00E676)
    val ChargingGreenMid = Color(0xFF22E570)
    val CricketNavy = Color(0xFF081424)
    val CricketPanel = Color(0xFF0A1A30)
    val CricketAccent = Color(0xFF38B5FF)
    val SoundBlue = Color(0xFF3B82F6)
    val VibrateAmber = Color(0xFFF59E0B)
    val SilentRed = Color(0xFFEF4444)
    val NavEta = Color(0xFF64B5F6)
    val NavButton = Color(0xFF131824)
    val WorkoutLime = Color(0xFFCBFF00)
    val RecordingRed = Color(0xFFFF2D40)
    val FlashRed = Color(0xFFE5392B)
    val FlashSlate = Color(0xFF3E4A5E)
    val ProgressCyan = Color(0xFF22D3EE)
    const val CARD_RADIUS_DP = 38 // measured reference frame ≈37-42dp
    const val STACK_GAP_DP = 14 // 2026-12-14 frames: 18-24px ≈10-14dp
}

/** Rendered card height; notification height depends on actions/reply. */
fun cardHeightDp(card: CardData, condensed: Boolean): Int {
    if (card.type == CardType.GRAVL) {
        if (condensed) return 100
        val hasReply = card.actions.any { it.remoteInputKey != null }
        return when {
            hasReply -> 188
            card.actions.isNotEmpty() -> 160
            else -> 128
        }
    }
    return if (condensed) card.type.condensedDp else card.type.heightDp
}
