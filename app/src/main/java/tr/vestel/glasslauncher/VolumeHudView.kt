package tr.vestel.glasslauncher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * Ultra-light, zero-layout-pass 60fps floating Liquid Glass Volume HUD.
 * Draws the entire glass capsule, speaker/mute icon, smooth progress bar, and percentage
 * in a single hardware-accelerated Canvas pass — eliminates Vestel TV's laggy stock volume overlay.
 */
class VolumeHudView(context: Context) : View(context) {

    private var isDark: Boolean = false
    private var accentColor: Int = GlassTheme.ACCENT_AZURE
    private var animatedProgress: Float = 0.45f
    private var targetProgress: Float = 0.45f
    private var displayPercent: Int = 45
    private var isMuted: Boolean = false

    private var barAnimator: ValueAnimator? = null
    private val hideInterpolator = DecelerateInterpolator(2.0f)

    private val rect = RectF()
    private val innerRect = RectF()
    private val sheenRect = RectF()
    private val trackRect = RectF()
    private val fillRect = RectF()
    private val arcRect = RectF()
    private val speakerPath = Path()

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.RIGHT
    }

    private var cachedW = -1
    private var cachedH = -1
    private var cachedDark = false

    private val autoHideRunnable = Runnable {
        animate()
            .alpha(0f)
            .translationY(GlassTheme.dp(context, 18f))
            .setDuration(240L)
            .setInterpolator(hideInterpolator)
            .withEndAction { visibility = GONE }
            .start()
    }

    init {
        visibility = GONE
        alpha = 0f
        translationY = GlassTheme.dp(context, 18f)
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun applyTheme(dark: Boolean, accent: Int = GlassTheme.accentPrimary(dark)) {
        isDark = dark
        accentColor = accent
        cachedW = -1
        invalidate()
    }

    fun showVolume(current: Int, max: Int, muted: Boolean) {
        val safeMax = max.coerceAtLeast(1)
        isMuted = muted || current == 0
        val newTarget = if (isMuted) 0f else (current.toFloat() / safeMax.toFloat()).coerceIn(0f, 1f)
        displayPercent = if (isMuted) 0 else ((current * 100f) / safeMax).toInt().coerceIn(0, 100)
        targetProgress = newTarget

        // Smoothly glide bar fill without any layout pass
        barAnimator?.cancel()
        barAnimator = ValueAnimator.ofFloat(animatedProgress, targetProgress).apply {
            duration = 135L
            interpolator = hideInterpolator
            addUpdateListener {
                animatedProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }

        removeCallbacks(autoHideRunnable)
        if (visibility != VISIBLE || alpha < 0.99f) {
            visibility = VISIBLE
            animate().cancel()
            animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(170L)
                .setInterpolator(hideInterpolator)
                .start()
        }
        invalidate()
        postDelayed(autoHideRunnable, 2200L)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(autoHideRunnable)
        barAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val pad = GlassTheme.dp(context, 8f)
        rect.set(pad, pad * 0.6f, w - pad, h - pad * 1.2f)
        val r = rect.height() * 0.5f

        if (cachedW != width || cachedH != height || cachedDark != isDark) {
            cachedW = width
            cachedH = height
            cachedDark = isDark
            rebuildShaders(r)
        }

        // 1. Soft floating shadow
        shadowPaint.color = if (isDark) 0x66000000 else 0x1F18304D
        innerRect.set(rect.left, rect.top + pad * 0.35f, rect.right, rect.bottom + pad * 0.55f)
        canvas.drawRoundRect(innerRect, r, r, shadowPaint)

        // 2. Frosted glass capsule body
        canvas.drawRoundRect(rect, r, r, bodyPaint)

        // 3. Top specular sheen
        sheenRect.set(rect.left + 2f, rect.top + 2f, rect.right - 2f, rect.top + rect.height() * 0.46f)
        canvas.drawRoundRect(sheenRect, r, r, sheenPaint)

        // 4. Crisp outer refraction border
        borderPaint.strokeWidth = GlassTheme.dp(context, 1.3f)
        canvas.drawRoundRect(rect, r, r, borderPaint)

        // 5. Left speaker / mute glyph
        val cy = rect.centerY()
        val iconCx = rect.left + GlassTheme.dp(context, 28f)
        val iconSize = GlassTheme.dp(context, 20f)
        drawSpeakerIcon(canvas, iconCx, cy, iconSize)

        // 6. Right percentage text
        textPaint.textSize = GlassTheme.dp(context, 13.5f)
        textPaint.color = if (isMuted) GlassTheme.ACCENT_RED else GlassTheme.inkPrimary(isDark)
        val labelText = if (isMuted) "Sessiz" else "%$displayPercent"
        val textX = rect.right - GlassTheme.dp(context, 20f)
        val textY = cy - (textPaint.descent() + textPaint.ascent()) * 0.5f
        canvas.drawText(labelText, textX, textY, textPaint)

        // 7. Center smooth pill progress bar
        val trackLeft = rect.left + GlassTheme.dp(context, 52f)
        val trackRight = rect.right - GlassTheme.dp(context, 72f)
        val trackH = GlassTheme.dp(context, 9f)
        val trackR = trackH * 0.5f
        trackRect.set(trackLeft, cy - trackH * 0.5f, trackRight, cy + trackH * 0.5f)
        trackPaint.color = if (isDark) 0x33FFFFFF else 0x2618304D
        canvas.drawRoundRect(trackRect, trackR, trackR, trackPaint)

        val fillW = (trackRect.width() * animatedProgress).coerceAtLeast(0f)
        if (fillW > 1f) {
            fillRect.set(trackLeft, trackRect.top, trackLeft + fillW.coerceAtLeast(trackH), trackRect.bottom)
            fillPaint.shader = LinearGradient(
                fillRect.left, fillRect.top, fillRect.right, fillRect.top,
                GlassTheme.accentPrimary(isDark),
                GlassTheme.blendColors(GlassTheme.accentPrimary(isDark), Color.WHITE, if (isDark) 0.25f else 0.12f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(fillRect, trackR, trackR, fillPaint)
        }
    }

    private fun rebuildShaders(r: Float) {
        if (isDark) {
            bodyPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0x38E6F0FF, 0xCC162033.toInt(), 0xD90C1322.toInt()),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            sheenPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.top + rect.height() * 0.46f,
                0x2BFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP
            )
            borderPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0x70FFFFFF, 0x28FFFFFF, 0x45FFFFFF),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            bodyPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0xE8FFFFFF.toInt(), 0xD8F5FAFF.toInt(), 0xC8EAF2FC.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            sheenPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.top + rect.height() * 0.46f,
                0x88FFFFFF.toInt(), 0x00FFFFFF, Shader.TileMode.CLAMP
            )
            borderPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0xFFFFFFFF.toInt(), 0x88FFFFFF.toInt(), 0xCCFFFFFF.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    private fun drawSpeakerIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val color = if (isMuted) GlassTheme.ACCENT_RED else GlassTheme.accentPrimary(isDark)
        iconPaint.color = color
        iconPaint.style = Paint.Style.FILL
        val sx = cx - s * 0.12f
        speakerPath.reset()
        speakerPath.moveTo(sx - s * 0.24f, cy - s * 0.12f)
        speakerPath.lineTo(sx - s * 0.08f, cy - s * 0.12f)
        speakerPath.lineTo(sx + s * 0.09f, cy - s * 0.28f)
        speakerPath.lineTo(sx + s * 0.09f, cy + s * 0.28f)
        speakerPath.lineTo(sx - s * 0.08f, cy + s * 0.12f)
        speakerPath.lineTo(sx - s * 0.24f, cy + s * 0.12f)
        speakerPath.close()
        canvas.drawPath(speakerPath, iconPaint)

        iconPaint.style = Paint.Style.STROKE
        iconPaint.strokeWidth = (s * 0.09f).coerceAtLeast(2f)
        if (isMuted) {
            canvas.drawLine(sx + s * 0.18f, cy - s * 0.13f, sx + s * 0.38f, cy + s * 0.13f, iconPaint)
            canvas.drawLine(sx + s * 0.38f, cy - s * 0.13f, sx + s * 0.18f, cy + s * 0.13f, iconPaint)
        } else {
            arcRect.set(sx + s * 0.02f, cy - s * 0.19f, sx + s * 0.26f, cy + s * 0.19f)
            canvas.drawArc(arcRect, -48f, 96f, false, iconPaint)
            if (animatedProgress > 0.35f) {
                arcRect.set(sx - s * 0.02f, cy - s * 0.31f, sx + s * 0.38f, cy + s * 0.31f)
                canvas.drawArc(arcRect, -46f, 92f, false, iconPaint)
            }
        }
    }
}
