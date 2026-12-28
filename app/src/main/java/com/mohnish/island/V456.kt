package com.mohnish.island

/**
 * v4.2.56 story catalogue (identity only): every alert's own
 * path + prop + mechanism, on/off pairs inverse, RED surfaces
 * (OTP/payment/call/message/MyQR/scanner/widget/private HUDs)
 * have no story at all. Staging, timing, pose and mechanism
 * steps live in V457.kt (the v4.2.57 rebuild); this file is
 * the distinct-real-work table it wraps.
 */
enum class StoryPath456 {
    DRAG_BOWL, CRANK_SIPHON, SHAKE_TANK, KEY_CLIMB_HANG,
    PUSH_RAMP, DASH_FLIP, COIL_CIRCLE, CASE_OPEN_BOB,
    CONVEYOR_BYE, PLUG_TWIST, UNPLUG_COIL, RUNWAY_LOOP,
    CATCH_PLANT, MAST_CLIMB, MAST_SLIDE, ZIP_SHIELD,
    UNZIP_FOLD, ROPE_MOON, BLANKET_MALLET, METER_HOLD,
    DRAG_PIN_SUN, CURTAIN_PULL, CURTAIN_YANK, CARTWHEEL_ORBIT,
    WEDGE_BRAKE, TIPTOE_SCARF, HUG_BUZZ, MALLET_RING,
    USB_FLIP_PUSH, EJECT_CATCH,
    HAUL_CABLE, UNPLUG_FULL, VINYL_PUSH, NEEDLE_LIFT,
    MAP_TRACE, MAP_SPIN, FLAG_PLANT_PATH, WIND_KEY,
    LAP_ORBIT, DESK_STUDY, STRETCH_SIP_PATH, HAMMOCK_CLIMB,
    CALENDAR_TEAR, CLAPPER_EXIT, FREEZE_SIGN, MIC_HOLD_PATH,
    MIC_LOWER_PATH, SHUTTLE_BOXES, TAPE_STAMP, TRIP_SPILL_PATH,
    SWEEP_PATH, FLAG_WAVE_PATH, PACK_FOLD, STIR_CIRCLE,
    LOAD_LIFT, SCOOTER_RIDE, HAND_BOW, SPOT_LIFT_PATH
}

enum class StoryProp456 {
    BOWL_TAP_20, BOWL_SIPHON_10, BOWL_TANK_5, PADLOCK_KEY,
    CRATE_RAMP, ROUTER_ON, ROUTER_OFF, BUDS_CASE_ON,
    BUDS_CASE_OFF, DEVICE_PLUG_ON, DEVICE_PLUG_OFF,
    PLANE_TOWERS_ON, PLANE_FLAG_OFF, MAST_LANTERN_ON,
    MAST_LANTERN_OFF, SHIELD_ZIP_ON, SHIELD_FOLD_OFF,
    MOON_BLANKET_BELL, BELL_MALLET_WAKE, SUN_METER,
    SUN_PIN, CURTAIN_NIGHT, CURTAIN_DAY, PHONE_GYRO,
    PHONE_BRAKE, BELL_SCARF, BELL_BUZZ, BELL_RINGING,
    USB_PORT_ON, USB_PORT_OFF,
    PHONE_CHARGE, PHONE_FULL, TURNTABLE_ON, TURNTABLE_OFF,
    MAP_PIN, MAP_SPIN_PROP, MAP_FLAG, CLOCK_KEY,
    STOPWATCH_TRACK, DESK_TOMATO, CUP_TOMATO, HAMMOCK_CLOCK,
    CALENDAR_PROP, CLAPPER_REC, PAUSE_SIGN_PROP, MIC_WAVE_ON,
    MIC_WAVE_OFF, TRUCK_BOXES, BOX_TAPE, BOX_SPILL,
    DUSTBIN_SWEEP, SCORE_FLAG, PARCEL_PACK, POT_STIR,
    SCOOTER_LOAD, SCOOTER_RIDE_PROP, PARCEL_HAND, BARBELL
}

data class StorySpec456(
    val id: String,
    val path: StoryPath456,
    val prop: StoryProp456,
    val durationMs: Long,
    /** Fraction of story when paw contacts the mechanism. */
    val contact: Float,
    val startX: Float,
    val workX: Float,
    val endX: Float,
    val workYDp: Float = 0f,
    val endYDp: Float = 0f,
    val inverseId: String? = null
)

object StoryCatalog456 {
    private fun s(
        id: String, path: StoryPath456, prop: StoryProp456,
        ms: Long, contact: Float, startX: Float, workX: Float,
        endX: Float, workY: Float = 0f, endY: Float = 0f,
        inverse: String? = null
    ) = StorySpec456(
        id, path, prop, ms, contact, startX, workX, endX,
        workY, endY, inverse
    )

    /** All 30 quick alerts, exhaustive: a new event fails
     *  compile until its real-work story is decided. */
    fun forEvent(event: CapsuleEvent): StorySpec456 = when (event) {
        CapsuleEvent.LOW_BATTERY_20 -> s(
            "low20", StoryPath456.DRAG_BOWL,
            StoryProp456.BOWL_TAP_20, 2200, 0.42f, 0.30f, 0.66f, 0.70f)
        CapsuleEvent.LOW_BATTERY_10 -> s(
            "low10", StoryPath456.CRANK_SIPHON,
            StoryProp456.BOWL_SIPHON_10, 2200, 0.30f, 0.62f, 0.66f, 0.66f)
        CapsuleEvent.LOW_BATTERY_5 -> s(
            "low5", StoryPath456.SHAKE_TANK,
            StoryProp456.BOWL_TANK_5, 2400, 0.28f, 0.60f, 0.66f, 0.68f,
            workY = -8f)
        CapsuleEvent.DEVICE_UNLOCKED -> s(
            "unlock", StoryPath456.KEY_CLIMB_HANG,
            StoryProp456.PADLOCK_KEY, 2400, 0.48f, 0.16f, 0.72f, 0.76f,
            workY = -13f, endY = -4f)
        CapsuleEvent.APP_UPDATED -> s(
            "updated", StoryPath456.PUSH_RAMP,
            StoryProp456.CRATE_RAMP, 2600, 0.22f, 0.34f, 0.62f, 0.58f,
            workY = -7f, endY = -2f)
        CapsuleEvent.WIFI_CONNECTED -> s(
            "wifi_on", StoryPath456.DASH_FLIP,
            StoryProp456.ROUTER_ON, 2200, 0.40f, 0.14f, 0.68f, 0.64f,
            inverse = "wifi_off")
        CapsuleEvent.WIFI_DISCONNECTED -> s(
            "wifi_off", StoryPath456.COIL_CIRCLE,
            StoryProp456.ROUTER_OFF, 2200, 0.26f, 0.68f, 0.68f, 0.52f,
            inverse = "wifi_on")
        CapsuleEvent.HEADPHONES_CONNECTED -> s(
            "buds_on", StoryPath456.CASE_OPEN_BOB,
            StoryProp456.BUDS_CASE_ON, 2200, 0.34f, 0.58f, 0.66f, 0.62f,
            inverse = "buds_off")
        CapsuleEvent.HEADPHONES_DISCONNECTED -> s(
            "buds_off", StoryPath456.CONVEYOR_BYE,
            StoryProp456.BUDS_CASE_OFF, 2000, 0.30f, 0.66f, 0.66f, 0.56f,
            inverse = "buds_on")
        CapsuleEvent.BLUETOOTH_CONNECTED -> s(
            "bt_on", StoryPath456.PLUG_TWIST,
            StoryProp456.DEVICE_PLUG_ON, 2200, 0.44f, 0.24f, 0.66f, 0.62f,
            inverse = "bt_off")
        CapsuleEvent.BLUETOOTH_DISCONNECTED -> s(
            "bt_off", StoryPath456.UNPLUG_COIL,
            StoryProp456.DEVICE_PLUG_OFF, 2000, 0.28f, 0.66f, 0.66f, 0.50f,
            inverse = "bt_on")
        CapsuleEvent.AIRPLANE_MODE_ON -> s(
            "plane_on", StoryPath456.RUNWAY_LOOP,
            StoryProp456.PLANE_TOWERS_ON, 2400, 0.30f, 0.18f, 0.44f, 0.72f,
            workY = -12f, inverse = "plane_off")
        CapsuleEvent.AIRPLANE_MODE_OFF -> s(
            "plane_off", StoryPath456.CATCH_PLANT,
            StoryProp456.PLANE_FLAG_OFF, 2200, 0.38f, 0.44f, 0.64f, 0.60f,
            workY = -6f, inverse = "plane_on")
        CapsuleEvent.HOTSPOT_ENABLED -> s(
            "hotspot_on", StoryPath456.MAST_CLIMB,
            StoryProp456.MAST_LANTERN_ON, 2400, 0.40f, 0.58f, 0.70f, 0.70f,
            workY = -13f, endY = -8f, inverse = "hotspot_off")
        CapsuleEvent.HOTSPOT_DISABLED -> s(
            "hotspot_off", StoryPath456.MAST_SLIDE,
            StoryProp456.MAST_LANTERN_OFF, 2000, 0.24f, 0.70f, 0.70f, 0.62f,
            workY = -13f, inverse = "hotspot_on")
        CapsuleEvent.VPN_ENABLED -> s(
            "vpn_on", StoryPath456.ZIP_SHIELD,
            StoryProp456.SHIELD_ZIP_ON, 2200, 0.34f, 0.50f, 0.66f, 0.68f,
            inverse = "vpn_off")
        CapsuleEvent.VPN_DISABLED -> s(
            "vpn_off", StoryPath456.UNZIP_FOLD,
            StoryProp456.SHIELD_FOLD_OFF, 2000, 0.28f, 0.68f, 0.66f, 0.56f,
            inverse = "vpn_on")
        CapsuleEvent.DND_ENABLED -> s(
            "dnd_on", StoryPath456.ROPE_MOON,
            StoryProp456.MOON_BLANKET_BELL, 2200, 0.36f, 0.40f, 0.62f, 0.58f,
            inverse = "dnd_off")
        CapsuleEvent.DND_DISABLED -> s(
            "dnd_off", StoryPath456.BLANKET_MALLET,
            StoryProp456.BELL_MALLET_WAKE, 2000, 0.34f, 0.58f, 0.66f, 0.62f,
            inverse = "dnd_on")
        CapsuleEvent.ADAPTIVE_BRIGHTNESS_ENABLED -> s(
            "bright_auto_on", StoryPath456.METER_HOLD,
            StoryProp456.SUN_METER, 2200, 0.32f, 0.56f, 0.62f, 0.62f,
            inverse = "bright_auto_off")
        CapsuleEvent.ADAPTIVE_BRIGHTNESS_DISABLED -> s(
            "bright_auto_off", StoryPath456.DRAG_PIN_SUN,
            StoryProp456.SUN_PIN, 2000, 0.30f, 0.66f, 0.70f, 0.66f,
            workY = -8f, inverse = "bright_auto_on")
        CapsuleEvent.DARK_THEME_ENABLED -> s(
            "dark_on", StoryPath456.CURTAIN_PULL,
            StoryProp456.CURTAIN_NIGHT, 2200, 0.24f, 0.72f, 0.30f, 0.26f,
            inverse = "dark_off")
        CapsuleEvent.DARK_THEME_DISABLED -> s(
            "dark_off", StoryPath456.CURTAIN_YANK,
            StoryProp456.CURTAIN_DAY, 2000, 0.26f, 0.30f, 0.68f, 0.62f,
            inverse = "dark_on")
        CapsuleEvent.AUTO_ROTATE_ENABLED -> s(
            "rotate_on", StoryPath456.CARTWHEEL_ORBIT,
            StoryProp456.PHONE_GYRO, 2200, 0.30f, 0.44f, 0.66f, 0.52f,
            inverse = "rotate_off")
        CapsuleEvent.AUTO_ROTATE_DISABLED -> s(
            "rotate_off", StoryPath456.WEDGE_BRAKE,
            StoryProp456.PHONE_BRAKE, 2000, 0.40f, 0.36f, 0.66f, 0.62f,
            inverse = "rotate_on")
        CapsuleEvent.SOUND_PROFILE_SILENT -> s(
            "silent", StoryPath456.TIPTOE_SCARF,
            StoryProp456.BELL_SCARF, 2000, 0.44f, 0.22f, 0.66f, 0.62f)
        CapsuleEvent.SOUND_PROFILE_VIBRATE -> s(
            "vibrate", StoryPath456.HUG_BUZZ,
            StoryProp456.BELL_BUZZ, 2000, 0.30f, 0.58f, 0.66f, 0.66f)
        CapsuleEvent.SOUND_PROFILE_SOUND -> s(
            "sound", StoryPath456.MALLET_RING,
            StoryProp456.BELL_RINGING, 2000, 0.36f, 0.52f, 0.66f, 0.60f)
        CapsuleEvent.USB_MOUNTED -> s(
            "usb_on", StoryPath456.USB_FLIP_PUSH,
            StoryProp456.USB_PORT_ON, 2400, 0.34f, 0.38f, 0.64f, 0.60f,
            inverse = "usb_off")
        CapsuleEvent.USB_UNMOUNTED -> s(
            "usb_off", StoryPath456.EJECT_CATCH,
            StoryProp456.USB_PORT_OFF, 2000, 0.30f, 0.64f, 0.64f, 0.56f,
            workY = -5f, inverse = "usb_on")
    }

    /** Live story, or null = no strip (RED / user-driven
     *  control / pet home). Keyed to type+variant only. */
    fun forCard(card: CardData): StorySpec456? {
        if (card.extra["call"] == "true" ||
            !card.extra["callState"].isNullOrBlank()
        ) return null
        return when (card.type) {
            CardType.CHARGING -> if (card.percent >= 100) s(
                "charge_full", StoryPath456.UNPLUG_FULL,
                StoryProp456.PHONE_FULL, 2600, 0.30f,
                0.66f, 0.68f, 0.54f)
            else s(
                "charging", StoryPath456.HAUL_CABLE,
                StoryProp456.PHONE_CHARGE, 3200, 0.52f,
                0.20f, 0.68f, 0.64f)
            CardType.MEDIA -> if (card.isPlaying) s(
                "media_play", StoryPath456.VINYL_PUSH,
                StoryProp456.TURNTABLE_ON, 2800, 0.36f,
                0.36f, 0.64f, 0.58f)
            else s(
                "media_pause", StoryPath456.NEEDLE_LIFT,
                StoryProp456.TURNTABLE_OFF, 2400, 0.32f,
                0.64f, 0.66f, 0.68f, workY = -6f, endY = -6f)
            CardType.NAVIGATION -> when (card.extra["phase"]) {
                "REROUTING" -> s(
                    "nav_reroute", StoryPath456.MAP_SPIN,
                    StoryProp456.MAP_SPIN_PROP, 2600, 0.30f,
                    0.58f, 0.64f, 0.60f)
                "ARRIVED" -> s(
                    "nav_arrived", StoryPath456.FLAG_PLANT_PATH,
                    StoryProp456.MAP_FLAG, 2600, 0.40f,
                    0.40f, 0.66f, 0.62f)
                else -> s(
                    "nav_guide", StoryPath456.MAP_TRACE,
                    StoryProp456.MAP_PIN, 2800, 0.34f,
                    0.30f, 0.64f, 0.60f)
            }
            CardType.CLOCK -> when {
                card.extra["pomodoro"] == "true" ->
                    when (card.extra["pomodoroPhase"]) {
                        "REST" -> s(
                            "pomo_rest",
                            StoryPath456.STRETCH_SIP_PATH,
                            StoryProp456.CUP_TOMATO, 2400, 0.30f,
                            0.60f, 0.64f, 0.60f, workY = -6f)
                        "LONG_REST" -> s(
                            "pomo_long",
                            StoryPath456.HAMMOCK_CLIMB,
                            StoryProp456.HAMMOCK_CLOCK, 2600, 0.38f,
                            0.44f, 0.64f, 0.66f,
                            workY = -10f, endY = -10f)
                        else -> s(
                            "pomo_focus", StoryPath456.DESK_STUDY,
                            StoryProp456.DESK_TOMATO, 2600, 0.28f,
                            0.58f, 0.62f, 0.62f)
                    }
                card.extra["kind"] == "stopwatch" -> s(
                    "stopwatch", StoryPath456.LAP_ORBIT,
                    StoryProp456.STOPWATCH_TRACK, 2600, 0.26f,
                    0.40f, 0.66f, 0.54f)
                else -> s(
                    "timer", StoryPath456.WIND_KEY,
                    StoryProp456.CLOCK_KEY, 2600, 0.34f,
                    0.52f, 0.64f, 0.60f)
            }
            CardType.COUNTDOWN -> s(
                "countdown", StoryPath456.CALENDAR_TEAR,
                StoryProp456.CALENDAR_PROP, 2600, 0.32f,
                0.56f, 0.66f, 0.60f, workY = -6f)
            CardType.SCREEN_RECORDING ->
                if (card.extra["paused"] == "true") s(
                    "rec_pause", StoryPath456.FREEZE_SIGN,
                    StoryProp456.PAUSE_SIGN_PROP, 2200, 0.28f,
                    0.52f, 0.62f, 0.62f)
                else s(
                    "recording", StoryPath456.CLAPPER_EXIT,
                    StoryProp456.CLAPPER_REC, 2200, 0.36f,
                    0.58f, 0.64f, 0.34f)
            CardType.VOICE ->
                if (card.extra["paused"] == "true") s(
                    "voice_pause", StoryPath456.MIC_LOWER_PATH,
                    StoryProp456.MIC_WAVE_OFF, 2200, 0.30f,
                    0.62f, 0.64f, 0.60f, endY = 2f)
                else s(
                    "voice_rec", StoryPath456.MIC_HOLD_PATH,
                    StoryProp456.MIC_WAVE_ON, 2400, 0.30f,
                    0.56f, 0.64f, 0.62f, workY = -5f)
            CardType.PROGRESS -> when {
                card.extra["failed"] == "true" -> s(
                    "progress_fail", StoryPath456.TRIP_SPILL_PATH,
                    StoryProp456.BOX_SPILL, 2600, 0.42f,
                    0.30f, 0.62f, 0.64f)
                card.percent >= 100 -> s(
                    "progress_done", StoryPath456.TAPE_STAMP,
                    StoryProp456.BOX_TAPE, 2800, 0.34f,
                    0.52f, 0.64f, 0.66f, endY = -8f)
                else -> s(
                    "progress", StoryPath456.SHUTTLE_BOXES,
                    StoryProp456.TRUCK_BOXES, 3000, 0.30f,
                    0.28f, 0.64f, 0.40f)
            }
            CardType.UNINSTALL -> s(
                "uninstall", StoryPath456.SWEEP_PATH,
                StoryProp456.DUSTBIN_SWEEP, 3000, 0.30f,
                0.34f, 0.64f, 0.58f)
            CardType.SPORTS -> s(
                "sports", StoryPath456.FLAG_WAVE_PATH,
                StoryProp456.SCORE_FLAG, 2600, 0.30f,
                0.56f, 0.62f, 0.60f, workY = -7f)
            CardType.LIVE_UPDATE -> when (
                card.extra["stageIndex"]?.toIntOrNull()
                    ?: card.extra["stage"]?.toIntOrNull() ?: 3
            ) {
                0 -> s(
                    "live0", StoryPath456.PACK_FOLD,
                    StoryProp456.PARCEL_PACK, 2800, 0.32f,
                    0.54f, 0.64f, 0.60f)
                1 -> s(
                    "live1", StoryPath456.STIR_CIRCLE,
                    StoryProp456.POT_STIR, 2800, 0.30f,
                    0.58f, 0.64f, 0.62f)
                2 -> s(
                    "live2", StoryPath456.LOAD_LIFT,
                    StoryProp456.SCOOTER_LOAD, 2800, 0.38f,
                    0.38f, 0.64f, 0.60f, workY = -6f)
                4 -> s(
                    "live4", StoryPath456.HAND_BOW,
                    StoryProp456.PARCEL_HAND, 2800, 0.36f,
                    0.52f, 0.64f, 0.58f)
                else -> s(
                    "live3", StoryPath456.SCOOTER_RIDE,
                    StoryProp456.SCOOTER_RIDE_PROP, 3000, 0.24f,
                    0.22f, 0.56f, 0.74f, workY = -4f, endY = -4f)
            }
            CardType.GRAVL ->
                if (card.extra["kind"] == RestTimerLogic.KIND) s(
                    "rest_timer", StoryPath456.SPOT_LIFT_PATH,
                    StoryProp456.BARBELL, 2600, 0.30f,
                    0.58f, 0.64f, 0.62f)
                else null // message/call content: RED
            // User-driven controls + RED + home: no strip.
            CardType.FLASHLIGHT, CardType.VOLUME,
            CardType.BRIGHTNESS, CardType.TOOLBOX,
            CardType.SCANNER, CardType.IDLE, CardType.OTP,
            CardType.PAYMENT, CardType.MYQR,
            CardType.WIDGET -> null
        }
    }

    fun allQuick(): List<StorySpec456> =
        CapsuleEvent.entries.map { forEvent(it) }

}
