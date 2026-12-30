package tr.vestel.glasslauncher

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import java.util.Calendar

object GlassTheme {
    // Light frosted glass inks
    private const val LIGHT_INK_PRIMARY = 0xFF0F1C2E.toInt()
    private const val LIGHT_INK_SECONDARY = 0xFF475B75.toInt()
    private const val LIGHT_INK_TERTIARY = 0xFF6A7D96.toInt()

    // Dark smoked glass inks
    private const val DARK_INK_PRIMARY = 0xFFF4F7FB.toInt()
    private const val DARK_INK_SECONDARY = 0xFFB8C7DC.toInt()
    private const val DARK_INK_TERTIARY = 0xFF8396B0.toInt()

    // Shared Accents
    const val ACCENT_AZURE = 0xFF0A84FF.toInt()
    const val ACCENT_AZURE_DARK = 0xFF54ADFF.toInt()
    const val ACCENT_TEAL = 0xFF0EA59A.toInt()
    const val ACCENT_CORAL = 0xFFFF6B57.toInt()
    const val ACCENT_GREEN = 0xFF22C55E.toInt()
    const val ACCENT_RED = 0xFFEF4444.toInt()
    const val ACCENT_AMBER = 0xFFF59E0B.toInt()

    // Backward-compatible defaults (used by icons/fallbacks)
    const val INK_PRIMARY = LIGHT_INK_PRIMARY
    const val INK_SECONDARY = LIGHT_INK_SECONDARY
    const val INK_TERTIARY = LIGHT_INK_TERTIARY

    // Weighted flagship tvOS / BeoCinema motion curves (instant takeoff, velvety zero-jitter settle)
    private val focusInterpolator = PathInterpolator(0.20f, 1.0f, 0.32f, 1.0f)
    private val blurInterpolator = PathInterpolator(0.25f, 0.1f, 0.25f, 1.0f)
    val drawerInterpolator = PathInterpolator(0.16f, 1.0f, 0.30f, 1.0f)

    fun inkPrimary(isDark: Boolean): Int = if (isDark) DARK_INK_PRIMARY else LIGHT_INK_PRIMARY
    fun inkSecondary(isDark: Boolean): Int = if (isDark) DARK_INK_SECONDARY else LIGHT_INK_SECONDARY
    fun inkTertiary(isDark: Boolean): Int = if (isDark) DARK_INK_TERTIARY else LIGHT_INK_TERTIARY
    fun accentPrimary(isDark: Boolean): Int = if (isDark) ACCENT_AZURE_DARK else ACCENT_AZURE
    fun dividerColor(isDark: Boolean): Int = if (isDark) 0x33FFFFFF else 0x2E18304D
    fun modalScrim(isDark: Boolean): Int = if (isDark) 0x88060A14.toInt() else 0x58DCE7F5
    fun trackColor(isDark: Boolean): Int = if (isDark) 0x38FFFFFF else 0x2818304D
    fun medallionStroke(isDark: Boolean): Int = if (isDark) 0x44FFFFFF else 0xBBFFFFFF.toInt()

    fun dp(context: Context, value: Float): Float {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            context.resources.displayMetrics
        )
    }

    fun dpInt(context: Context, value: Float): Int = dp(context, value).toInt()

    fun withAlpha(color: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).toInt()
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    fun resolveActivePalette(selected: GlassPalette): GlassPalette {
        if (selected != GlassPalette.AUTO) return selected
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (hour) {
            in 7..12 -> GlassPalette.MORNING_PEARL
            in 13..17 -> GlassPalette.SKY_BREEZE
            in 18..19 -> GlassPalette.SUNSET_PEACH
            else -> GlassPalette.MIDNIGHT_GLASS
        }
    }

    /**
     * Apple tvOS / Bang & Olufsen 3D Kinetic Parallax Focus (v3.5.0):
     * - Cinematic 35mm 3D perspective (cameraDistance = 2200 * density) visible from 3m living-room distance.
     * - Bold directional 3D parallax tilt impulse (12.5 deg) + multi-layer inner content parallax shift.
     * - Hardware layer acceleration (.withLayer()) for locked 60fps rendering.
     */
    fun animateFocus(
        view: View,
        hasFocus: Boolean,
        scaleUp: Float = 1.10f,
        liftDp: Float = 8f,
        keyCode: Int = 0,
        tiltDegrees: Float = 12.5f,
        enable3D: Boolean = true,
        parallaxChild: View? = null
    ) {
        view.animate().cancel()
        val density = view.resources.displayMetrics.density
        if (enable3D && view.cameraDistance != 2200f * density) {
            view.cameraDistance = 2200f * density
        }

        val liftPx = if (hasFocus) -dp(view.context, liftDp) else 0f
        val targetScale = if (hasFocus) scaleUp else 1.0f
        val targetZ = if (hasFocus) dp(view.context, 10f) else 0f

        if (hasFocus) {
            if (enable3D && keyCode != 0) {
                val rotY = when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> -tiltDegrees
                    KeyEvent.KEYCODE_DPAD_LEFT -> tiltDegrees
                    else -> 0f
                }
                val rotX = when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> tiltDegrees * 0.72f
                    KeyEvent.KEYCODE_DPAD_UP -> -tiltDegrees * 0.72f
                    else -> 0f
                }
                view.rotationY = rotY
                view.rotationX = rotX

                // Multi-layer Apple tvOS inner parallax shift (icon + text float over glass)
                if (parallaxChild != null) {
                    parallaxChild.animate().cancel()
                    val pxX = when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_RIGHT -> dp(view.context, 9f)
                        KeyEvent.KEYCODE_DPAD_LEFT -> -dp(view.context, 9f)
                        else -> 0f
                    }
                    val pxY = when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_DOWN -> dp(view.context, 6f)
                        KeyEvent.KEYCODE_DPAD_UP -> -dp(view.context, 6f)
                        else -> 0f
                    }
                    parallaxChild.translationX = pxX
                    parallaxChild.translationY = pxY
                    parallaxChild.animate()
                        .translationX(0f)
                        .translationY(0f)
                        .setDuration(420L)
                        .setInterpolator(focusInterpolator)
                        .start()
                }
            }
            view.animate()
                .scaleX(targetScale)
                .scaleY(targetScale)
                .translationY(liftPx)
                .translationZ(targetZ)
                .rotationY(0f)
                .rotationX(0f)
                .setDuration(360L)
                .setInterpolator(focusInterpolator)
                .withLayer()
                .start()
        } else {
            if (parallaxChild != null) {
                parallaxChild.animate().cancel()
                parallaxChild.animate()
                    .translationX(0f)
                    .translationY(0f)
                    .setDuration(160L)
                    .start()
            }
            view.animate()
                .scaleX(targetScale)
                .scaleY(targetScale)
                .translationY(0f)
                .translationZ(0f)
                .rotationY(0f)
                .rotationX(0f)
                .setDuration(180L)
                .setInterpolator(blurInterpolator)
                .withLayer()
                .start()
        }
    }

    /**
     * Tactile mechanical select click depression (Apple TV / Leica feel):
     * Distinct machined-shutter press compression and elastic recoil in sync with select click sound.
     */
    fun animatePressCompression(view: View, onRelease: (() -> Unit)? = null) {
        if (!view.isAttachedToWindow) {
            onRelease?.invoke()
            return
        }
        val curScaleX = view.scaleX
        val curScaleY = view.scaleY
        val pressedScaleX = (curScaleX * 0.90f).coerceAtLeast(0.94f)
        val pressedScaleY = (curScaleY * 0.90f).coerceAtLeast(0.94f)

        view.animate().cancel()
        view.animate()
            .scaleX(pressedScaleX)
            .scaleY(pressedScaleY)
            .setDuration(80L)
            .setInterpolator(DecelerateInterpolator(2.0f))
            .withLayer()
            .withEndAction {
                view.animate()
                    .scaleX(curScaleX)
                    .scaleY(curScaleY)
                    .setDuration(140L)
                    .setInterpolator(focusInterpolator)
                    .withLayer()
                    .withEndAction { onRelease?.invoke() }
                    .start()
            }
            .start()
    }

    data class AnalogousGradient(
        val base: Int,
        val orb1: Int,
        val orb2: Int,
        val orb3: Int,
        val orb4: Int
    )

    /**
     * Generates a calm, harmonious 5-stop gradient palette from an app's dominant logo color
     * using analogous hue shifts (-22°, +28°, +14°), tuned for high readability in both Light & Dark modes.
     */
    fun deriveAnalogousGradient(accentColor: Int, isDark: Boolean): AnalogousGradient {
        val hsv = FloatArray(3)
        Color.colorToHSV(accentColor, hsv)
        val hue = hsv[0]
        val srcSat = hsv[1].coerceIn(0f, 1f)
        // If logo is almost grayscale, gently bias toward calm crystal azure
        val h0 = if (srcSat < 0.12f) 212f else hue
        val hMinus = (h0 - 24f + 360f) % 360f
        val hPlus = (h0 + 30f) % 360f
        val hSoft = (h0 + 12f) % 360f

        return if (isDark) {
            val base = Color.HSVToColor(floatArrayOf(h0, 0.44f, 0.10f))
            val orb1 = Color.HSVToColor(floatArrayOf(h0, (0.72f + srcSat * 0.12f).coerceAtMost(0.86f), 0.50f))
            val orb2 = Color.HSVToColor(floatArrayOf(hPlus, 0.68f, 0.44f))
            val orb3 = Color.HSVToColor(floatArrayOf(hMinus, 0.66f, 0.38f))
            val orb4 = Color.HSVToColor(floatArrayOf(hSoft, 0.52f, 0.30f))
            AnalogousGradient(base, orb1, orb2, orb3, orb4)
        } else {
            val base = Color.HSVToColor(floatArrayOf(h0, 0.11f, 0.96f))
            val orb1 = Color.HSVToColor(floatArrayOf(h0, (0.36f + srcSat * 0.10f).coerceAtMost(0.46f), 0.99f))
            val orb2 = Color.HSVToColor(floatArrayOf(hPlus, 0.34f, 0.98f))
            val orb3 = Color.HSVToColor(floatArrayOf(hMinus, 0.32f, 0.98f))
            val orb4 = Color.HSVToColor(floatArrayOf(hSoft, 0.24f, 0.97f))
            AnalogousGradient(base, orb1, orb2, orb3, orb4)
        }
    }

    fun blendColors(c1: Int, c2: Int, ratio: Float): Int {
        val r = ratio.coerceIn(0f, 1f)
        val inv = 1f - r
        val a = (Color.alpha(c1) * inv + Color.alpha(c2) * r).toInt()
        val red = (Color.red(c1) * inv + Color.red(c2) * r).toInt()
        val green = (Color.green(c1) * inv + Color.green(c2) * r).toInt()
        val blue = (Color.blue(c1) * inv + Color.blue(c2) * r).toInt()
        return Color.argb(a, red, green, blue)
    }
}
