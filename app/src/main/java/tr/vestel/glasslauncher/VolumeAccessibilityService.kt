package tr.vestel.glasslauncher

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Global V1 Ultra-Slim 60fps Liquid Glass Volume HUD Service.
 * Zero-overhead while idle: attaches the overlay to WindowManager ONLY when volume changes
 * and immediately detaches it once auto-hidden so YouTube/Nuvio/beIN have 0% extra GPU load!
 */
class VolumeAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var isHomeInForeground: Boolean = false

        @Volatile
        var lastKeyInterceptMs: Long = 0L

        @Volatile
        var pendingColorShortcutId: String? = null

        @Volatile
        var pendingColorShortcutAtMs: Long = 0L

        @Volatile
        var lastInterceptedKeyCode: Int = 0

        @Volatile
        var lastInterceptedTimeMs: Long = 0L

        fun consumePendingColorShortcut(): String? {
            val id = pendingColorShortcutId ?: return null
            val age = SystemClock.uptimeMillis() - pendingColorShortcutAtMs
            pendingColorShortcutId = null
            return if (age in 0L..3500L) id else null
        }

        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val ACTION_STREAM_MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION"
    }

    private lateinit var audioManager: AudioManager
    private lateinit var prefs: PrefsStore
    private lateinit var windowManager: WindowManager
    private var hudView: VolumeHudView? = null
    private var isOverlayAttached: Boolean = false
    private var receiverRegistered: Boolean = false

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val bgExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile
    private var cachedDefaultTargets: Map<String, String> = emptyMap()
    @Volatile
    private var cachedInputs: List<TvInputItem> = emptyList()

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (SystemClock.uptimeMillis() - lastKeyInterceptMs < 180L) return
            showCurrentVolumeHud()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        prefs = PrefsStore(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        try {
            val info = serviceInfo ?: AccessibilityServiceInfo()
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            info.notificationTimeout = 100
            serviceInfo = info
        } catch (_: Throwable) {
        }

        if (!receiverRegistered) {
            try {
                val filter = IntentFilter().apply {
                    addAction(ACTION_VOLUME_CHANGED)
                    addAction(ACTION_STREAM_MUTE_CHANGED)
                }
                registerReceiver(volumeReceiver, filter)
                receiverRegistered = true
            } catch (_: Throwable) {
            }
        }

        isRunning = true
        preloadShortcutCacheAsync()
        // Do NOT attach overlay at idle — zero SurfaceFlinger/GPU footprint when watching video!
    }

    private fun preloadShortcutCacheAsync() {
        bgExecutor.execute {
            try {
                val inputs = TvInputRepository(this).loadInputs()
                cachedInputs = inputs

                val pkgs = mutableListOf<Pair<String, String>>()
                val pm = packageManager
                val seen = HashSet<String>()
                for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
                    val q = Intent(Intent.ACTION_MAIN).addCategory(cat)
                    val resolved = pm.queryIntentActivities(q, 0)
                    for (ri in resolved) {
                        val pkg = ri.activityInfo?.packageName ?: continue
                        if (pkg == packageName || !seen.add(pkg)) continue
                        val lbl = ri.loadLabel(pm)?.toString().orEmpty()
                        pkgs.add(Pair(pkg, lbl))
                    }
                }
                fun findApp(vararg keys: String): String {
                    val m = pkgs.firstOrNull { (pkg, lbl) ->
                        val s = "$pkg $lbl".lowercase()
                        keys.any { s.contains(it) }
                    }
                    return if (m != null) "app:${m.first}" else ""
                }
                val hdmi1 = inputs.firstOrNull { it.kind == TvInputKind.HDMI && it.hdmiNumber == 1 }
                    ?: inputs.firstOrNull { it.kind == TvInputKind.HDMI }
                cachedDefaultTargets = mapOf(
                    "red" to findApp("youtube"),
                    "green" to findApp("nuvio"),
                    "yellow" to (if (hdmi1 != null) "input:${hdmi1.id}" else ""),
                    "blue" to findApp("bein", "digiturk", "netflix")
                )
            } catch (_: Throwable) {
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    }

    override fun onInterrupt() {
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_DOWN &&
            code != KeyEvent.KEYCODE_VOLUME_UP &&
            code != KeyEvent.KEYCODE_VOLUME_DOWN &&
            code != KeyEvent.KEYCODE_VOLUME_MUTE
        ) {
            lastInterceptedKeyCode = code
            lastInterceptedTimeMs = SystemClock.uptimeMillis()
        }

        // Global Color-Key Shortcuts:
        // - If OHALOS Home is in foreground, return false so MainActivity handles it directly.
        // - If another app (YouTube/Nuvio/Netflix/HDMI 1) is open, bring OHALOS to foreground
        //   via GLOBAL_ACTION_HOME (+ MainActivity fallback) so MainActivity launches the target!
        val colorId = when (code) {
            KeyEvent.KEYCODE_PROG_RED -> "red"
            KeyEvent.KEYCODE_PROG_GREEN -> "green"
            KeyEvent.KEYCODE_PROG_YELLOW -> "yellow"
            KeyEvent.KEYCODE_PROG_BLUE -> "blue"
            else -> null
        }
        if (colorId != null) {
            if (isHomeInForeground) return false
            val saved = prefs.getColorKeyAction(colorId)
            if (saved != null && saved.isBlank()) return false // Explicitly disabled ("Kapalı")
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                pendingColorShortcutId = colorId
                pendingColorShortcutAtMs = SystemClock.uptimeMillis()
                mainHandler.post {
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    mainHandler.postDelayed({
                        if (pendingColorShortcutId == colorId && !isHomeInForeground) {
                            try {
                                val homeIntent = Intent(this, MainActivity::class.java).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                }
                                startActivity(homeIntent)
                            } catch (_: Throwable) {
                            }
                        }
                    }, 90L)
                }
            }
            return true
        }

        if (code != KeyEvent.KEYCODE_VOLUME_UP &&
            code != KeyEvent.KEYCODE_VOLUME_DOWN &&
            code != KeyEvent.KEYCODE_VOLUME_MUTE
        ) {
            return false
        }

        lastKeyInterceptMs = SystemClock.uptimeMillis()
        if (event.action == KeyEvent.ACTION_DOWN) {
            val direction = when (code) {
                KeyEvent.KEYCODE_VOLUME_UP -> AudioManager.ADJUST_RAISE
                KeyEvent.KEYCODE_VOLUME_DOWN -> AudioManager.ADJUST_LOWER
                else -> AudioManager.ADJUST_TOGGLE_MUTE
            }
            handleGlobalVolume(direction)
        }
        return true
    }

    private fun launchGlobalShortcut(colorId: String, target: String) {
        val colorName = when (colorId) {
            "red" -> "Kırmızı"
            "green" -> "Yeşil"
            "yellow" -> "Sarı"
            else -> "Mavi"
        }
        try {
            if (target.startsWith("app:")) {
                val pkg = target.removePrefix("app:")
                val intent = packageManager.getLeanbackLaunchIntentForPackage(pkg)
                    ?: packageManager.getLaunchIntentForPackage(pkg)
                if (intent != null) {
                    intent.addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                    )
                    try {
                        startActivity(intent)
                    } catch (_: Throwable) {
                        // Android 11 fallback via PendingIntent
                        val pi = android.app.PendingIntent.getActivity(
                            this,
                            pkg.hashCode(),
                            intent,
                            android.app.PendingIntent.FLAG_UPDATE_CURRENT
                        )
                        pi.send()
                    }
                    prefs.recordAppLaunch(pkg)
                    val label = try {
                        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
                    } catch (_: Throwable) {
                        pkg.substringAfterLast('.')
                    }
                    android.widget.Toast.makeText(this, "$colorName · $label", android.widget.Toast.LENGTH_SHORT).show()
                }
            } else if (target.startsWith("input:")) {
                val id = target.removePrefix("input:")
                val inputRepo = TvInputRepository(this)
                val inp = cachedInputs.firstOrNull { it.id == id }
                    ?: inputRepo.loadInputs().firstOrNull { it.id == id }
                if (inp != null) {
                    val customName = prefs.getCustomInputLabel(inp)
                    inputRepo.launchInput(inp)
                    android.widget.Toast.makeText(this, "$colorName · $customName", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun handleGlobalVolume(direction: Int) {
        try {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
            showCurrentVolumeHud()
        } catch (_: Throwable) {
        }
    }

    private fun showCurrentVolumeHud() {
        try {
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val muted = cur == 0 || audioManager.isStreamMute(AudioManager.STREAM_MUSIC)

            ensureOverlayAttached()
            val resolvedPalette = GlassTheme.resolveActivePalette(prefs.getPalette())
            hudView?.let { hud ->
                hud.applyTheme(resolvedPalette.isDark)
                hud.showVolume(cur, max, muted)
            }
        } catch (_: Throwable) {
        }
    }

    private fun ensureOverlayAttached() {
        if (isOverlayAttached && hudView != null) return
        try {
            val hud = VolumeHudView(this).apply {
                val resolved = GlassTheme.resolveActivePalette(prefs.getPalette())
                applyTheme(resolved.isDark)
                onAutoHidden = { detachOverlayOnly() }
            }
            val lp = WindowManager.LayoutParams(
                GlassTheme.dpInt(this, 78f),
                GlassTheme.dpInt(this, 376f),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                x = GlassTheme.dpInt(this@VolumeAccessibilityService, 8f)
                y = 0
            }
            windowManager.addView(hud, lp)
            hudView = hud
            isOverlayAttached = true
        } catch (_: Throwable) {
            isOverlayAttached = false
        }
    }

    private fun detachOverlayOnly() {
        val hud = hudView
        if (isOverlayAttached && hud != null) {
            try {
                windowManager.removeViewImmediate(hud)
            } catch (_: Throwable) {
            }
        }
        hudView = null
        isOverlayAttached = false
    }

    private fun cleanupAll() {
        if (receiverRegistered) {
            try {
                unregisterReceiver(volumeReceiver)
            } catch (_: Throwable) {
            }
            receiverRegistered = false
        }
        detachOverlayOnly()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isRunning = false
        cleanupAll()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isRunning = false
        cleanupAll()
        super.onDestroy()
    }
}
