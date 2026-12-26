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
 * Ultra-light, zero-layout-pass 60fps Vertical Right-Edge Liquid Glass Volume HUD.
 * Sized (86x290dp) and timed (3.3s) to cleanly cover Android TV 11's stock right-edge
 * VolumeDialogImpl (which sits underneath at Window #1 and times out at 3.0s).
 */
class VolumeHudView(context: Context) : View(context) {

    private var isDark: Boolean = false
    private var accentColor: Int = GlassTheme.ACCENT_AZURE
    private var animatedProgress: Float = 0.45f
    private var targetProgress: Float = 0.45f
    private var displayPercent: Int = 45
    private var isMuted: Boolean = false

    private var barAnimator: ValueAnimator? = null
    private val smoothInterpolator = DecelerateInterpolator(2.0f)

    private val rect = RectF()
    private val shadowRect = RectF()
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
        textAlign = Paint.Align.CENTER
    }

    private var cachedW = -1
    private var cachedH = -1
    private var cachedDark = false

    private val autoHideRunnable = Runnable {
        animate()
            .alpha(0f)
            .translationX(GlassTheme.dp(context, 24f))
            .setDuration(240L)
            .setInterpolator(smoothInterpolator)
            .withEndAction { visibility = GONE }
            .start()
    }

    init {
        visibility = GONE
        alpha = 0f
        translationX = GlassTheme.dp(context, 24f)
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

        barAnimator?.cancel()
        barAnimator = ValueAnimator.ofFloat(animatedProgress, targetProgress).apply {
            duration = 135L
            interpolator = smoothInterpolator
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
                .translationX(0f)
                .setDuration(170L)
                .setInterpolator(smoothInterpolator)
                .start()
        }
        invalidate()
        // 3.3s outlasts Android 11 VolumeDialogImpl's 3.0s timeout so stock bar never peeks out
        postDelayed(autoHideRunnable, 3300L)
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

        val pad = GlassTheme.dp(context, 6f)
        rect.set(pad, pad, w - pad, h - pad)
        val r = GlassTheme.dp(context, 30f).coerceAtMost(rect.width() * 0.5f)

        if (cachedW != width || cachedH != height || cachedDark != isDark) {
            cachedW = width
            cachedH = height
            cachedDark = isDark
            rebuildShaders()
        }

        // 1. Soft floating elevation shadow
        shadowPaint.color = if (isDark) 0x6E000000 else 0x2418304D
        shadowRect.set(rect.left - 1f, rect.top + pad * 0.45f, rect.right + 1f, rect.bottom + pad * 0.65f)
        canvas.drawRoundRect(shadowRect, r, r, shadowPaint)

        // 2. High-opacity frosted Liquid Glass body (cleanly masks VolumeDialogImpl underneath)
        canvas.drawRoundRect(rect, r, r, bodyPaint)

        // 3. Top liquid specular highlight
        sheenRect.set(rect.left + 2f, rect.top + 2f, rect.right - 2f, rect.top + rect.height() * 0.34f)
        canvas.drawRoundRect(sheenRect, r - 2f, r - 2f, sheenPaint)

        // 4. Crisp outer refraction border
        borderPaint.strokeWidth = GlassTheme.dp(context, 1.4f)
        canvas.drawRoundRect(rect, r, r, borderPaint)

        val cx = rect.centerX()

        // 5. Top percentage / mute readout
        textPaint.textSize = GlassTheme.dp(context, if (isMuted) 11.5f else 13.5f)
        textPaint.color = if (isMuted) GlassTheme.ACCENT_RED else GlassTheme.inkPrimary(isDark)
        val labelText = if (isMuted) "Sessiz" else "%$displayPercent"
        val topTextY = rect.top + GlassTheme.dp(context, 28f)
        canvas.drawText(labelText, cx, topTextY, textPaint)

        // 6. Center vertical pill progress track (fills bottom -> top)
        val trackW = GlassTheme.dp(context, 12f)
        val trackR = trackW * 0.5f
        val trackTop = rect.top + GlassTheme.dp(context, 44f)
        val trackBottom = rect.bottom - GlassTheme.dp(context, 52f)
        trackRect.set(cx - trackW * 0.5f, trackTop, cx + trackW * 0.5f, trackBottom)
        trackPaint.color = if (isDark) 0x33FFFFFF else 0x2218304D
        canvas.drawRoundRect(trackRect, trackR, trackR, trackPaint)

        val fillH = (trackRect.height() * animatedProgress).coerceAtLeast(0f)
        if (fillH > 1f) {
            val topY = (trackBottom - fillH.coerceAtLeast(trackW)).coerceAtLeast(trackTop)
            fillRect.set(trackRect.left, topY, trackRect.right, trackBottom)
            fillPaint.shader = LinearGradient(
                fillRect.left, fillRect.bottom, fillRect.left, fillRect.top,
                GlassTheme.accentPrimary(isDark),
                GlassTheme.blendColors(GlassTheme.accentPrimary(isDark), Color.WHITE, if (isDark) 0.30f else 0.16f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(fillRect, trackR, trackR, fillPaint)
        }

        // 7. Bottom speaker / mute glyph
        val iconCy = rect.bottom - GlassTheme.dp(context, 26f)
        val iconSize = GlassTheme.dp(context, 22f)
        drawSpeakerIcon(canvas, cx, iconCy, iconSize)
    }

    private fun rebuildShaders() {
        if (isDark) {
            // 96% opaque smoked glass cleanly hides stock VolumeDialogImpl behind it
            bodyPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0xF51D2940.toInt(), 0xF5121B2E.toInt(), 0xF70A101E.toInt()),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            sheenPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.top + rect.height() * 0.34f,
                0x2BFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP
            )
            borderPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0x78FFFFFF, 0x2AFFFFFF, 0x4AFFFFFF),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            // 96% opaque frosted pearl glass cleanly hides stock VolumeDialogImpl behind it
            bodyPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0xF8FFFFFF.toInt(), 0xF5F2F7FD.toInt(), 0xF2E5EEF9.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            sheenPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.top + rect.height() * 0.34f,
                0x99FFFFFF.toInt(), 0x00FFFFFF, Shader.TileMode.CLAMP
            )
            borderPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0xFFFFFFFF.toInt(), 0x99FFFFFF.toInt(), 0xDDFFFFFF.toInt()),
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
