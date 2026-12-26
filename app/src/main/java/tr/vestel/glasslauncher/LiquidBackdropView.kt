package tr.vestel.glasslauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/**
 * Low-overhead living Liquid Glass backdrop supporting BOTH Light Frosted and Dark Smoked modes
 * with smooth analogous gradient morphing matched to the currently focused app's logo color.
 * Renders onto a compact 240x135 bitmap and upscales smoothly — zero costly blur shaders on Android 11 TV.
 */
class LiquidBackdropView(context: Context) : View(context) {

    private var palette: GlassPalette = GlassTheme.resolveActivePalette(GlassPalette.AUTO)
    private var intensity: DynamicBgIntensity = DynamicBgIntensity.BALANCED

    // Live animated color states (morph smoothly in ~500ms)
    private var curBase: Int = palette.baseColor
    private var curOrb1: Int = palette.blob1
    private var curOrb2: Int = palette.blob2
    private var curOrb3: Int = palette.blob3
    private var curOrb4: Int = palette.blob4

    // Target colors (blended between static palette and focused app's analogous gradient)
    private var tgtBase: Int = palette.baseColor
    private var tgtOrb1: Int = palette.blob1
    private var tgtOrb2: Int = palette.blob2
    private var tgtOrb3: Int = palette.blob3
    private var tgtOrb4: Int = palette.blob4

    private var lastAccentColor: Int = 0
    private var running = false
    private var ambientMode = false
    private var idleStopAtMs: Long = 0L

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var buffer: Bitmap? = null
    private var bufferCanvas: Canvas? = null
    private val destRect = Rect()
    private val startTime = SystemClock.uptimeMillis()

    private val bufW = 240
    private val bufH = 135

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            invalidate()
            // Zero-CPU idle sleep: once color morph settles (~1.6s), pause until next focus/palette change.
            // In Ambient/Screensaver mode, keep a gentle 15fps aurora drift.
            if (!ambientMode && SystemClock.uptimeMillis() >= idleStopAtMs) {
                running = false
                return
            }
            postDelayed(this, if (ambientMode) 66L else 42L)
        }
    }

    init {
        buffer = Bitmap.createBitmap(bufW, bufH, Bitmap.Config.ARGB_8888)
        bufferCanvas = Canvas(buffer!!)
        setLayerType(LAYER_TYPE_NONE, null)
    }

    fun setPalette(selected: GlassPalette) {
        val resolved = GlassTheme.resolveActivePalette(selected)
        val modeFlipped = resolved.isDark != palette.isDark
        palette = resolved
        recomputeTargets()
        if (modeFlipped) {
            curBase = tgtBase
            curOrb1 = tgtOrb1
            curOrb2 = tgtOrb2
            curOrb3 = tgtOrb3
            curOrb4 = tgtOrb4
        }
        wakeAnimation(1600L)
    }

    fun setDynamicIntensity(newIntensity: DynamicBgIntensity) {
        intensity = newIntensity
        recomputeTargets()
        wakeAnimation(1600L)
    }

    fun setFocusAmbientColor(color: Int, strength: Float = 0.75f) {
        if (lastAccentColor == color && running) return
        lastAccentColor = color
        recomputeTargets()
        wakeAnimation(1600L)
    }

    fun setAmbientMode(enabled: Boolean) {
        if (ambientMode == enabled) return
        ambientMode = enabled
        if (enabled) {
            running = true
            removeCallbacks(frameRunnable)
            post(frameRunnable)
        } else {
            wakeAnimation(900L)
        }
    }

    fun wakeAnimation(durationMs: Long = 1600L) {
        idleStopAtMs = SystemClock.uptimeMillis() + durationMs
        if (!running) {
            running = true
            removeCallbacks(frameRunnable)
            post(frameRunnable)
        } else {
            invalidate()
        }
    }

    private fun recomputeTargets() {
        val mix = intensity.blendFactor
        if (mix <= 0.01f || lastAccentColor == 0) {
            tgtBase = palette.baseColor
            tgtOrb1 = palette.blob1
            tgtOrb2 = palette.blob2
            tgtOrb3 = palette.blob3
            tgtOrb4 = palette.blob4
            return
        }
        val derived = GlassTheme.deriveAnalogousGradient(lastAccentColor, palette.isDark)
        tgtBase = GlassTheme.blendColors(palette.baseColor, derived.base, mix)
        tgtOrb1 = GlassTheme.blendColors(palette.blob1, derived.orb1, mix)
        tgtOrb2 = GlassTheme.blendColors(palette.blob2, derived.orb2, mix)
        tgtOrb3 = GlassTheme.blendColors(palette.blob3, derived.orb3, mix)
        tgtOrb4 = GlassTheme.blendColors(palette.blob4, derived.orb4, mix)
    }

    fun startAmbientAnimation() {
        wakeAnimation(1800L)
    }

    fun stopAmbientAnimation() {
        running = false
        removeCallbacks(frameRunnable)
    }

    override fun onDetachedFromWindow() {
        stopAmbientAnimation()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        // Smooth ~500ms liquid color interpolation (lerp factor at 24fps)
        val lerp = 0.11f
        curBase = GlassTheme.blendColors(curBase, tgtBase, lerp)
        curOrb1 = GlassTheme.blendColors(curOrb1, tgtOrb1, lerp)
        curOrb2 = GlassTheme.blendColors(curOrb2, tgtOrb2, lerp)
        curOrb3 = GlassTheme.blendColors(curOrb3, tgtOrb3, lerp)
        curOrb4 = GlassTheme.blendColors(curOrb4, tgtOrb4, lerp)

        val bc = bufferCanvas ?: return
        val bw = bufW.toFloat()
        val bh = bufH.toFloat()
        val t = (SystemClock.uptimeMillis() - startTime) * 0.00018f

        bc.drawColor(curBase)

        // Orb 1: dominant app hue sweeping from upper-left
        drawOrb(
            bc,
            cx = bw * (0.20f + 0.07f * sin(t * 1.1f)),
            cy = bh * (0.22f + 0.06f * cos(t * 0.9f)),
            radius = bw * 0.56f,
            color = curOrb1,
            alpha = if (palette.isDark) 0.92f else 0.94f
        )

        // Orb 2: +30° analogous hue floating upper-right
        drawOrb(
            bc,
            cx = bw * (0.84f + 0.06f * cos(t * 0.8f)),
            cy = bh * (0.26f + 0.08f * sin(t * 1.2f)),
            radius = bw * 0.50f,
            color = curOrb2,
            alpha = if (palette.isDark) 0.82f else 0.88f
        )

        // Orb 3: -24° analogous hue glowing lower-left
        drawOrb(
            bc,
            cx = bw * (0.26f + 0.08f * cos(t * 1.0f + 1.2f)),
            cy = bh * (0.84f + 0.06f * sin(t * 0.7f)),
            radius = bw * 0.54f,
            color = curOrb3,
            alpha = if (palette.isDark) 0.80f else 0.84f
        )

        // Orb 4: soft bridge hue lower-right
        drawOrb(
            bc,
            cx = bw * (0.76f + 0.07f * sin(t * 0.85f + 2.0f)),
            cy = bh * (0.78f + 0.07f * cos(t * 1.05f)),
            radius = bw * 0.50f,
            color = curOrb4,
            alpha = if (palette.isDark) 0.78f else 0.82f
        )

        destRect.set(0, 0, w, h)
        canvas.drawBitmap(buffer!!, null, destRect, paint)
    }

    private fun drawOrb(
        c: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        color: Int,
        alpha: Float
    ) {
        orbPaint.shader = RadialGradient(
            cx, cy, radius,
            GlassTheme.withAlpha(color, alpha),
            GlassTheme.withAlpha(color, 0f),
            Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, radius, orbPaint)
    }
}
