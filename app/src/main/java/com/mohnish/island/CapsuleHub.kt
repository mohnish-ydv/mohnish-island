package com.mohnish.island

import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.hardware.usb.UsbManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.provider.Settings

/** System-event funnel for capsule pills (spec §3, animations §5). */
object CapsuleHub {
    // v4.2.1 latch fix: per-subsystem flags set ONLY on success, so a
    // transient registration failure retries on the next anchor
    // start() instead of disabling the subsystem for the process.
    private var receiverRegistered = false
    private var networkRegistered = false
    private var adaptiveObserverRegistered = false
    private var rotateObserverRegistered = false
    private var capsuleReceiver: BroadcastReceiver? = null
    private var settingsObserver: ContentObserver? = null
    private var lastAdaptive = false
    private var lastRotate = false
    private var lastVolumeLogMs = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var lastWifi: Boolean? = null
    private var lastVpn: Boolean? = null
    private var lastRinger: Int = -1
    private var lastNight: Boolean? = null
    private var btDebounce: Runnable? = null

    fun start(context: Context) {
        if (receiverRegistered && networkRegistered &&
            adaptiveObserverRegistered && rotateObserverRegistered
        ) return
        val app = context.applicationContext
        if (!receiverRegistered) {
        lastRinger = VolumeSource.ringerMode(app)
        lastNight = isNight(app)

        val receiver = capsuleReceiver ?: object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_USER_PRESENT ->
                        fire(CapsuleEvent.DEVICE_UNLOCKED, "Unlocked")
                    Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                        val on = intent.getBooleanExtra("state", false)
                        fire(
                            if (on) CapsuleEvent.AIRPLANE_MODE_ON else CapsuleEvent.AIRPLANE_MODE_OFF,
                            if (on) "Airplane Mode On" else "Airplane Mode Off"
                        )
                    }
                    AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                        val mode = VolumeSource.ringerMode(app)
                        if (mode != lastRinger && lastRinger != -1) {
                            DiagLog.log(
                                DiagLog.SOURCE,
                                "ringer $lastRinger->$mode -> capsule"
                            )
                            val (event, label) = when (mode) {
                                AudioManager.RINGER_MODE_SILENT ->
                                    CapsuleEvent.SOUND_PROFILE_SILENT to "Silent"
                                AudioManager.RINGER_MODE_VIBRATE ->
                                    CapsuleEvent.SOUND_PROFILE_VIBRATE to "Vibrate"
                                else -> CapsuleEvent.SOUND_PROFILE_SOUND to "Sound"
                            }
                            fire(event, label)
                            // Keep volume card in sync if open
                            if (IslandState.state.value.sheet == CardType.VOLUME) {
                                IslandState.upsertCard(VolumeSource.card(app))
                            }
                        }
                        lastRinger = mode
                    }
                    UsbManager.ACTION_USB_DEVICE_ATTACHED ->
                        fire(CapsuleEvent.USB_MOUNTED, "USB Connected")
                    UsbManager.ACTION_USB_DEVICE_DETACHED ->
                        fire(CapsuleEvent.USB_UNMOUNTED, "USB Disconnected")
                    Intent.ACTION_HEADSET_PLUG -> {
                        val state = intent.getIntExtra("state", 0)
                        debounceBt {
                            if (state == 1) fire(CapsuleEvent.HEADPHONES_CONNECTED, "Headphones Connected")
                            else if (state == 0) fire(CapsuleEvent.HEADPHONES_DISCONNECTED, "Headphones Disconnected")
                        }
                    }
                    BluetoothDevice.ACTION_ACL_CONNECTED -> {
                        val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                        onBluetooth(app, device, connected = true)
                    }
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                        onBluetooth(app, device, connected = false)
                    }
                    NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> {
                        val nm = app.getSystemService(NotificationManager::class.java)
                        val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
                        val dnd = filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                            filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
                        fire(
                            if (dnd) CapsuleEvent.DND_ENABLED else CapsuleEvent.DND_DISABLED,
                            if (dnd) "Do Not Disturb On" else "Do Not Disturb Off"
                        )
                    }
                    Intent.ACTION_CONFIGURATION_CHANGED -> {
                        val night = isNight(app)
                        if (lastNight != null && night != lastNight) {
                            fire(
                                if (night) CapsuleEvent.DARK_THEME_ENABLED else CapsuleEvent.DARK_THEME_DISABLED,
                                if (night) "Dark Theme On" else "Dark Theme Off"
                            )
                        }
                        lastNight = night
                    }
                    "android.net.wifi.WIFI_AP_STATE_CHANGED" -> {
                        val state = intent.getIntExtra("wifi_state", 0)
                        when (state) {
                            13 -> fire(CapsuleEvent.HOTSPOT_ENABLED, "Hotspot Enabled")
                            11 -> fire(CapsuleEvent.HOTSPOT_DISABLED, "Hotspot Disabled")
                        }
                    }
                    "android.media.VOLUME_CHANGED_ACTION" -> {
                        val sheetOpen =
                            IslandState.state.value.sheet == CardType.VOLUME
                        val now = System.currentTimeMillis()
                        if (now - lastVolumeLogMs > 2000) {
                            lastVolumeLogMs = now
                            DiagLog.log(
                                DiagLog.SOURCE,
                                "volume changed pct=${VolumeSource.percent(app)} " +
                                    "sheetOpen=$sheetOpen" +
                                    if (sheetOpen) " -> refresh card"
                                    else " -> no pill (by design)"
                            )
                        }
                        if (sheetOpen) {
                            IslandState.upsertCard(VolumeSource.card(app))
                        }
                    }
                }
            }
        }.also { capsuleReceiver = it }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(Intent.ACTION_HEADSET_PLUG)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
            addAction("android.net.wifi.WIFI_AP_STATE_CHANGED")
            addAction("android.media.VOLUME_CHANGED_ACTION")
        }
        try {
            app.registerReceiver(receiver, filter)
            receiverRegistered = true
            DiagLog.log(DiagLog.SOURCE, "capsule receiver registered actions=12")
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.SOURCE,
                "capsule receiver register FAILED ${e.javaClass.simpleName}: " +
                    "${e.message} (will retry on next start)"
            )
        }
        }

        // WiFi / VPN via network callbacks
        if (!networkRegistered) try {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm?.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    if (lastWifi != null && wifi != lastWifi) {
                        if (wifi) fire(CapsuleEvent.WIFI_CONNECTED, "WiFi Connected")
                        else fire(CapsuleEvent.WIFI_DISCONNECTED, "WiFi Disconnected")
                    }
                    if (lastVpn != null && vpn != lastVpn) {
                        if (vpn) fire(CapsuleEvent.VPN_ENABLED, "VPN Enabled")
                        else fire(CapsuleEvent.VPN_DISABLED, "VPN Disabled")
                    }
                    lastWifi = wifi; lastVpn = vpn
                }
                override fun onLost(network: Network) {
                    // Re-evaluate on next capabilities change; avoid flap spam.
                }
            })
            if (cm != null) {
                networkRegistered = true
                DiagLog.log(DiagLog.SOURCE, "capsule network callback registered")
            }
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.SOURCE,
                "capsule network register FAILED ${e.javaClass.simpleName}: " +
                    "${e.message} (will retry on next start)"
            )
        }

        // Settings observers: adaptive brightness + auto-rotate
        if (!adaptiveObserverRegistered || !rotateObserverRegistered) {
        if (!adaptiveObserverRegistered && !rotateObserverRegistered) {
            lastAdaptive = BrightnessSource.adaptive(app)
            lastRotate = autoRotate(app)
        }
        val observer = settingsObserver ?: object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                val ad = BrightnessSource.adaptive(app)
                if (ad != lastAdaptive) {
                    lastAdaptive = ad
                    DiagLog.log(
                        DiagLog.SOURCE,
                        "adaptive brightness ${if (ad) "on" else "off"} -> capsule"
                    )
                    fire(
                        if (ad) CapsuleEvent.ADAPTIVE_BRIGHTNESS_ENABLED
                        else CapsuleEvent.ADAPTIVE_BRIGHTNESS_DISABLED,
                        if (ad) "Adaptive Brightness On" else "Adaptive Brightness Off"
                    )
                    if (IslandState.state.value.sheet == CardType.BRIGHTNESS) {
                        IslandState.upsertCard(BrightnessSource.card(app))
                    }
                }
                val rot = autoRotate(app)
                if (rot != lastRotate) {
                    lastRotate = rot
                    fire(
                        if (rot) CapsuleEvent.AUTO_ROTATE_ENABLED else CapsuleEvent.AUTO_ROTATE_DISABLED,
                        if (rot) "Auto-rotate On" else "Auto-rotate Off"
                    )
                }
            }
        }.also { settingsObserver = it }
        if (!adaptiveObserverRegistered) try {
            app.contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE), false, observer
            )
            adaptiveObserverRegistered = true
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.SOURCE,
                "capsule adaptive observer register FAILED " +
                    "${e.javaClass.simpleName}: ${e.message} (will retry)"
            )
        }
        if (!rotateObserverRegistered) try {
            app.contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false, observer
            )
            rotateObserverRegistered = true
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.SOURCE,
                "capsule rotate observer register FAILED " +
                    "${e.javaClass.simpleName}: ${e.message} (will retry)"
            )
        }
        if (adaptiveObserverRegistered && rotateObserverRegistered) {
            DiagLog.log(
                DiagLog.SOURCE,
                "capsule settings observers registered (adaptive, rotate)"
            )
        }
        }
    }

    private fun autoRotate(context: Context): Boolean = try {
        Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION) == 1
    } catch (e: Exception) { false }

    private fun isNight(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun debounceBt(action: () -> Unit) {
        btDebounce?.let { handler.removeCallbacks(it) }
        val r = Runnable { action() }
        btDebounce = r
        handler.postDelayed(r, 350) // 350ms coalesce (spec)
    }

    private val AUDIO_KEYWORDS = listOf(
        "headphone", "headset", "earbud", "earphone", "airpod", "pixel bud",
        "galaxy bud", "beats", "bose", "sony wf", "sennheiser", "nothing ear",
        "soundcore", "jabra", "jbl", "soundbar", "speaker", "car audio",
        "car stereo", "hifi", "hi-fi", "loudspeaker", "hearing aid",
        "hearing-aid", "neckband", "wireless audio"
    )

    private fun onBluetooth(context: Context, device: BluetoothDevice?, connected: Boolean) {
        if (device == null) return
        val name = try { device.name } catch (e: SecurityException) { null }
        val address = try { device.address } catch (e: Exception) { null }
        if (address != null && address in Prefs.bluetoothExcludedAddresses) return
        if (name != null && name in Prefs.bluetoothExcludedNames) return
        val cls = try { device.bluetoothClass?.deviceClass ?: 0 } catch (e: Exception) { 0 }
        val audioClass = cls in setOf(1028, 1032, 1040, 1044, 1048, 1052, 1056, 1064)
        val audioName = name != null && AUDIO_KEYWORDS.any { name.contains(it, true) }
        debounceBt {
            val label = name ?: address ?: "Unknown"
            if (audioClass || audioName) {
                fire(
                    if (connected) CapsuleEvent.HEADPHONES_CONNECTED
                    else CapsuleEvent.HEADPHONES_DISCONNECTED,
                    label
                )
            } else {
                fire(
                    if (connected) CapsuleEvent.BLUETOOTH_CONNECTED
                    else CapsuleEvent.BLUETOOTH_DISCONNECTED,
                    label
                )
            }
        }
    }

    fun fire(event: CapsuleEvent, text: String) {
        IslandState.showCapsule(CapsuleData(event, text))
    }

    /** Paired devices for exclusions screen. */
    fun pairedDevices(context: Context): List<Pair<String, String>> {
        return try {
            val bm = context.getSystemService(BluetoothManager::class.java)
            val adapter: BluetoothAdapter? = bm?.adapter
            adapter?.bondedDevices?.map { device ->
                val name = try { device.name } catch (e: SecurityException) { null } ?: "Unknown"
                name to (device.address ?: "")
            } ?: emptyList()
        } catch (e: Exception) { emptyList() }
    }
}
