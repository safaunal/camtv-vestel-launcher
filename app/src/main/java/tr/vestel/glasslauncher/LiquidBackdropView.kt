package tr.vestel.glasslauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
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
 * Uses Matrix-transformed unit RadialGradient slots to avoid per-frame shader allocations.
 */
class LiquidBackdropView(context: Context) : View(context) {

    private class CachedOrbSlot {
        var colorArgb: Int = 0
        var shader: RadialGradient? = null
        val matrix = Matrix()
    }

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
    private var focusStrength: Float = 0.75f
    private var running = false
    private var ambientMode = false
    private var idleStopAtMs: Long = 0L

    // Rotating 16:9 Cinema Backdrop state (with smooth 850ms crossfade)
    private var curCinemaBmp: Bitmap? = null
    private var prevCinemaBmp: Bitmap? = null
    private var cinemaFadeStartMs: Long = 0L
    private val cinemaFadeDurationMs: Long = 850L

    // Upgrade #6: Atakum Weather-Responsive subtle atmosphere
    private var weatherCode: Int = 2
    private var weatherIsDay: Boolean = true
    private val rainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.6f
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val leftScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbSlots = Array(6) { CachedOrbSlot() }
    private var buffer: Bitmap? = null
    private var bufferCanvas: Canvas? = null
    private val destRect = Rect()
    private val srcRect = Rect()
    private val startTime = SystemClock.uptimeMillis()

    private var lastVigW = -1
    private var lastVigH = -1
    private var lastVigDark = true

    private val bufW = 240
    private val bufH = 135

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            invalidate()
            // Zero-CPU idle sleep: once color morph / cinema crossfade settles, pause until next event.
            if (!ambientMode && SystemClock.uptimeMillis() >= idleStopAtMs) {
                prevCinemaBmp = null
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

    fun getCurrentCinemaBitmap(): Bitmap? = curCinemaBmp

    fun setWeatherAtmosphere(code: Int, isDay: Boolean) {
        if (weatherCode == code && weatherIsDay == isDay) return
        weatherCode = code
        weatherIsDay = isDay
        wakeAnimation(900L)
    }

    fun setCinemaBitmap(bmp: Bitmap?) {
        if (bmp === curCinemaBmp) return
        prevCinemaBmp = curCinemaBmp
        curCinemaBmp = bmp
        cinemaFadeStartMs = SystemClock.uptimeMillis()
        wakeAnimation(cinemaFadeDurationMs + 250L)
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
        wakeAnimation(1400L)
    }

    fun setDynamicIntensity(newIntensity: DynamicBgIntensity) {
        intensity = newIntensity
        recomputeTargets()
        wakeAnimation(1400L)
    }

    fun setFocusAmbientColor(color: Int, strength: Float = 0.75f) {
        val clamped = strength.coerceIn(0.2f, 1.0f)
        if (lastAccentColor == color && focusStrength == clamped && running) return
        lastAccentColor = color
        focusStrength = clamped
        recomputeTargets()
        wakeAnimation(1400L)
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

    fun wakeAnimation(durationMs: Long = 1400L) {
        idleStopAtMs = maxOf(idleStopAtMs, SystemClock.uptimeMillis() + durationMs)
        if (!running) {
            running = true
            removeCallbacks(frameRunnable)
            post(frameRunnable)
        } else {
            invalidate()
        }
    }

    private fun recomputeTargets() {
        // Keep Obsidian aesthetic restrained & flagship (never loud neon!)
        val baseWeight = if (palette.isDark) 0.42f else 0.75f
        val mix = (intensity.blendFactor * baseWeight * (focusStrength / 0.75f)).coerceIn(0f, 1f)
        if (mix <= 0.01f || lastAccentColor == 0) {
            tgtBase = palette.baseColor
            tgtOrb1 = palette.blob1
            tgtOrb2 = palette.blob2
            tgtOrb3 = palette.blob3
            tgtOrb4 = palette.blob4
            return
        }
        val derived = GlassTheme.deriveAnalogousGradient(lastAccentColor, palette.isDark)
        tgtBase = GlassTheme.blendColors(palette.baseColor, derived.base, mix * 0.55f)
        tgtOrb1 = GlassTheme.blendColors(palette.blob1, derived.orb1, mix)
        tgtOrb2 = GlassTheme.blendColors(palette.blob2, derived.orb2, mix * 0.75f)
        tgtOrb3 = GlassTheme.blendColors(palette.blob3, derived.orb3, mix * 0.75f)
        tgtOrb4 = GlassTheme.blendColors(palette.blob4, derived.orb4, mix * 0.65f)
    }

    fun startAmbientAnimation() {
        wakeAnimation(1500L)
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

        val lerp = 0.13f
        curBase = GlassTheme.blendColors(curBase, tgtBase, lerp)
        curOrb1 = GlassTheme.blendColors(curOrb1, tgtOrb1, lerp)
        curOrb2 = GlassTheme.blendColors(curOrb2, tgtOrb2, lerp)
        curOrb3 = GlassTheme.blendColors(curOrb3, tgtOrb3, lerp)
        curOrb4 = GlassTheme.blendColors(curOrb4, tgtOrb4, lerp)

        val cinema = curCinemaBmp
        val prevCinema = prevCinemaBmp

        if (cinema != null) {
            val elapsed = SystemClock.uptimeMillis() - cinemaFadeStartMs
            val fadeP = (elapsed.toFloat() / cinemaFadeDurationMs.toFloat()).coerceIn(0f, 1f)

            if (prevCinema != null && fadeP < 1f) {
                bmpPaint.alpha = 255
                drawCenterCrop(canvas, prevCinema, w, h)
                bmpPaint.alpha = (fadeP * 255f).toInt().coerceIn(0, 255)
                drawCenterCrop(canvas, cinema, w, h)
            } else {
                bmpPaint.alpha = 255
                drawCenterCrop(canvas, cinema, w, h)
            }

            // Dual-Axis BeoCinema Editorial Vignette:
            // 1. Vertical cinema floor + soft top feathering for clock/weather
            // 2. Subtle left-lane reading scrim behind rail & Serif hero while upper-right art breathes
            if (w != lastVigW || h != lastVigH || palette.isDark != lastVigDark) {
                lastVigW = w
                lastVigH = h
                lastVigDark = palette.isDark
                vignettePaint.shader = LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    if (palette.isDark) {
                        intArrayOf(0x94080A0F.toInt(), 0x2A080A0F, 0x7A080A0F, 0xEA07090E.toInt())
                    } else {
                        intArrayOf(0xA6EDF3FA.toInt(), 0x4EEDF3FA, 0x8CEDF3FA.toInt(), 0xDCEAF1FA.toInt())
                    },
                    floatArrayOf(0f, 0.34f, 0.68f, 1f),
                    Shader.TileMode.CLAMP
                )
                leftScrimPaint.shader = LinearGradient(
                    0f, 0f, w * 0.62f, 0f,
                    if (palette.isDark) {
                        intArrayOf(0x9E080A0F.toInt(), 0x52080A0F, 0x00080A0F)
                    } else {
                        intArrayOf(0x88EDF3FA.toInt(), 0x38EDF3FA, 0x00EDF3FA)
                    },
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), vignettePaint)
            canvas.drawRect(0f, 0f, w * 0.62f, h.toFloat(), leftScrimPaint)

            // Very subtle top-right ambient tint from focused app
            if (lastAccentColor != 0 && intensity.blendFactor > 0.01f) {
                drawOrb(
                    canvas,
                    slotIndex = 4,
                    cx = w * 0.80f,
                    cy = h * 0.14f,
                    radius = w * 0.46f,
                    color = curOrb1,
                    alpha = if (palette.isDark) 0.22f else 0.16f
                )
            }
            drawWeatherAtmosphere(canvas, w, h)
            return
        }

        // Pure Obsidian / Liquid Glass atmospheric backdrop (zero cinema image)
        val bc = bufferCanvas ?: return
        val bw = bufW.toFloat()
        val bh = bufH.toFloat()
        val t = (SystemClock.uptimeMillis() - startTime) * 0.00014f

        bc.drawColor(curBase)

        drawOrb(
            bc,
            slotIndex = 0,
            cx = bw * (0.78f + 0.05f * cos(t * 0.9f)),
            cy = bh * (0.16f + 0.05f * sin(t * 1.0f)),
            radius = bw * 0.56f,
            color = curOrb1,
            alpha = if (palette.isDark) 0.56f else 0.88f
        )
        drawOrb(
            bc,
            slotIndex = 1,
            cx = bw * (0.18f + 0.06f * sin(t * 1.1f)),
            cy = bh * (0.86f + 0.05f * cos(t * 0.8f)),
            radius = bw * 0.52f,
            color = curOrb2,
            alpha = if (palette.isDark) 0.48f else 0.82f
        )
        drawOrb(
            bc,
            slotIndex = 2,
            cx = bw * (0.24f + 0.05f * cos(t * 0.7f + 1.2f)),
            cy = bh * (0.20f + 0.05f * sin(t * 0.9f)),
            radius = bw * 0.46f,
            color = curOrb3,
            alpha = if (palette.isDark) 0.36f else 0.78f
        )
        drawOrb(
            bc,
            slotIndex = 3,
            cx = bw * (0.76f + 0.05f * sin(t * 0.8f + 2.0f)),
            cy = bh * (0.82f + 0.05f * cos(t * 1.0f)),
            radius = bw * 0.46f,
            color = curOrb4,
            alpha = if (palette.isDark) 0.34f else 0.76f
        )

        destRect.set(0, 0, w, h)
        canvas.drawBitmap(buffer!!, null, destRect, paint)
        drawWeatherAtmosphere(canvas, w, h)
    }

    /** Upgrade #6: Ultra-subtle Atakum weather atmosphere (cool rain shimmer, golden clear day, or indigo night). */
    private fun drawWeatherAtmosphere(canvas: Canvas, w: Int, h: Int) {
        val wf = w.toFloat()
        val hf = h.toFloat()
        when {
            weatherCode >= 51 -> {
                // Cool slate-teal mist + delicate diagonal raindrop light streaks in top glass zone
                drawOrb(canvas, 5, wf * 0.16f, hf * 0.10f, wf * 0.36f, 0xFF3A7CA5.toInt(), if (palette.isDark) 0.14f else 0.10f)
                rainPaint.color = if (palette.isDark) 0x1A9FD5FF else 0x1E2A6496
                val phase = ((SystemClock.uptimeMillis() - startTime) % 2400L) / 2400f
                for (i in 0 until 14) {
                    val rx = ((i * 0.073f + 0.04f) % 1f) * wf
                    val ry = (((i * 0.19f + phase) % 1f) * hf * 0.55f)
                    canvas.drawLine(rx, ry, rx - 8f, ry + 26f, rainPaint)
                }
            }
            weatherIsDay && weatherCode <= 1 -> {
                // Crisp warm crystal sunlit shimmer at top-left
                drawOrb(canvas, 5, wf * 0.18f, hf * 0.08f, wf * 0.34f, 0xFFFFD580.toInt(), if (palette.isDark) 0.10f else 0.14f)
            }
            !weatherIsDay -> {
                // Deep obsidian-indigo night velvet at top-left
                drawOrb(canvas, 5, wf * 0.20f, hf * 0.10f, wf * 0.36f, 0xFF283A6B.toInt(), if (palette.isDark) 0.12f else 0.06f)
            }
        }
    }

    private fun drawCenterCrop(canvas: Canvas, bmp: Bitmap, dstW: Int, dstH: Int) {
        val bw = bmp.width
        val bh = bmp.height
        if (bw <= 0 || bh <= 0) return
        val scale = maxOf(dstW.toFloat() / bw.toFloat(), dstH.toFloat() / bh.toFloat())
        val cropW = (dstW / scale).toInt().coerceAtMost(bw)
        val cropH = (dstH / scale).toInt().coerceAtMost(bh)
        val left = (bw - cropW) / 2
        val top = (bh - cropH) / 2
        srcRect.set(left, top, left + cropW, top + cropH)
        destRect.set(0, 0, dstW, dstH)
        canvas.drawBitmap(bmp, srcRect, destRect, bmpPaint)
    }

    private fun drawOrb(
        c: Canvas,
        slotIndex: Int,
        cx: Float,
        cy: Float,
        radius: Float,
        color: Int,
        alpha: Float
    ) {
        if (radius <= 0.5f) return
        val slot = orbSlots[slotIndex]
        val argb = GlassTheme.withAlpha(color, alpha)
        // Quantize color subtly while morphing or reuse exact shader once settled -> zero per-frame allocs in ambient drift
        var shader = slot.shader
        if (shader == null || slot.colorArgb != argb) {
            slot.colorArgb = argb
            shader = RadialGradient(
                0f, 0f, 1f,
                argb,
                GlassTheme.withAlpha(color, 0f),
                Shader.TileMode.CLAMP
            )
            slot.shader = shader
        }
        slot.matrix.setScale(radius, radius)
        slot.matrix.postTranslate(cx, cy)
        shader.setLocalMatrix(slot.matrix)
        orbPaint.shader = shader
        c.drawCircle(cx, cy, radius, orbPaint)
    }
}
