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
 * Global 60fps Liquid Glass Volume HUD service for Android 11 Google TV.
 * 1) Programmatically enforces FLAG_REQUEST_FILTER_KEY_EVENTS via setServiceInfo() so
 *    Android TV 11 intercepts hardware Volume Up/Down/Mute BEFORE VolumeDialogImpl appears.
 * 2) Also listens to android.media.VOLUME_CHANGED_ACTION as a guaranteed fallback if the
 *    OEM remote/CEC routes volume directly to AudioService.
 */
class VolumeAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var lastKeyInterceptMs: Long = 0L

        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val ACTION_STREAM_MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION"
    }

    private lateinit var audioManager: AudioManager
    private lateinit var prefs: PrefsStore
    private lateinit var windowManager: WindowManager
    private var hudView: VolumeHudView? = null
    private var isOverlayAttached: Boolean = false
    private var receiverRegistered: Boolean = false

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // Skip if onKeyEvent already updated the HUD within the last 180ms
            if (SystemClock.uptimeMillis() - lastKeyInterceptMs < 180L) return
            showCurrentVolumeHud()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        prefs = PrefsStore(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        // Explicitly re-apply FLAG_REQUEST_FILTER_KEY_EVENTS for Android 11 TV ROMs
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
        ensureOverlayAttached()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No-op
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        val code = event.keyCode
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
        // Consume both ACTION_DOWN and ACTION_UP to suppress stock VolumeDialogImpl
        return true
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
            }
            val lp = WindowManager.LayoutParams(
                GlassTheme.dpInt(this, 86f),
                GlassTheme.dpInt(this, 290f),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                x = GlassTheme.dpInt(this@VolumeAccessibilityService, 10f)
                y = 0
            }
            windowManager.addView(hud, lp)
            hudView = hud
            isOverlayAttached = true
        } catch (_: Throwable) {
            isOverlayAttached = false
        }
    }

    private fun detachOverlay() {
        if (receiverRegistered) {
            try {
                unregisterReceiver(volumeReceiver)
            } catch (_: Throwable) {
            }
            receiverRegistered = false
        }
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

    override fun onUnbind(intent: Intent?): Boolean {
        isRunning = false
        detachOverlay()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isRunning = false
        detachOverlay()
        super.onDestroy()
    }
}
