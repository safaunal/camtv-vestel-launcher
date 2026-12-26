package tr.vestel.glasslauncher

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.media.AudioManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Global 60fps Liquid Glass Volume HUD service for Android 11 Google TV.
 * Intercepts hardware Volume Up / Down / Mute keys across ALL apps (YouTube, Nuvio,
 * beIN Connect, Live TV, etc.) and renders a zero-lag TYPE_ACCESSIBILITY_OVERLAY pill
 * without stealing D-Pad focus or requiring SYSTEM_ALERT_WINDOW permission.
 */
class VolumeAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isRunning: Boolean = false
    }

    private lateinit var audioManager: AudioManager
    private lateinit var prefs: PrefsStore
    private lateinit var windowManager: WindowManager
    private var hudView: VolumeHudView? = null
    private var isOverlayAttached: Boolean = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        prefs = PrefsStore(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        isRunning = true
        ensureOverlayAttached()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Not needed; this service only filters hardware volume key events.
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

        // Consume both ACTION_DOWN and ACTION_UP so Vestel's laggy stock volume UI never triggers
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

    private fun handleGlobalVolume(direction: Int) {
        try {
            // flags = 0 suppresses stock Android / Vestel volume overlay everywhere
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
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
                GlassTheme.dpInt(this, 340f),
                GlassTheme.dpInt(this, 58f),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = GlassTheme.dpInt(this@VolumeAccessibilityService, 20f)
            }
            windowManager.addView(hud, lp)
            hudView = hud
            isOverlayAttached = true
        } catch (_: Throwable) {
            isOverlayAttached = false
        }
    }

    private fun detachOverlay() {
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

    override fun onUnbind(intent: android.content.Intent?): Boolean {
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
