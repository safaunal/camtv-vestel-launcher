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
 * Modern visionOS / iOS 26 inspired Vertical Right-Edge Liquid Glass Volume HUD.
 * - Snaps to full opacity immediately (0ms entrance fade) so Vestel's underlying stock
 *   VolumeDialogImpl never flashes through during entrance.
 * - Renders a wide recessed glass channel with luminous liquid fill, specular meniscus edge,
 *   dynamic 1/2/3-wave speaker glyph, and crisp numeric readout at 60fps with zero layout passes.
 */
class VolumeHudView(context: Context) : View(context) {

    private var isDark: Boolean = false
    private var accentColor: Int = GlassTheme.ACCENT_AZURE
    private var animatedProgress: Float = 0.45f
    private var targetProgress: Float = 0.45f
    private var displayPercent: Int = 45
    private var isMuted: Boolean = false

    private var barAnimator: ValueAnimator? = null
    private val smoothInterpolator = DecelerateInterpolator(2.1f)

    private val rect = RectF()
    private val shadowRect = RectF()
    private val sheenRect = RectF()
    private val wellRect = RectF()
    private val fillRect = RectF()
    private val meniscusRect = RectF()
    private val arcRect = RectF()
    private val speakerPath = Path()
    private val clipPath = Path()

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val wellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wellStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val meniscusPaint = Paint(Paint.ANTI_ALIAS_FLAG)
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
            .translationX(GlassTheme.dp(context, 18f))
            .setDuration(240L)
            .setInterpolator(smoothInterpolator)
            .withEndAction {
                visibility = GONE
                translationX = 0f
            }
            .start()
    }

    init {
        visibility = GONE
        alpha = 1f
        translationX = 0f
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

        // Instant 0ms opaque cover so stock VolumeDialogImpl underneath never flashes through!
        removeCallbacks(autoHideRunnable)
        animate().cancel()
        if (visibility != VISIBLE || alpha < 1f || translationX != 0f) {
            translationX = 0f
            alpha = 1f
            visibility = VISIBLE
            // Subtle micro-pop on the glass pill itself while already 100% opaque
            scaleX = 0.96f
            scaleY = 0.98f
            animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(140L)
                .setInterpolator(smoothInterpolator)
                .start()
        }

        // Smooth 60fps liquid level glide
        barAnimator?.cancel()
        barAnimator = ValueAnimator.ofFloat(animatedProgress, targetProgress).apply {
            duration = 120L
            interpolator = smoothInterpolator
            addUpdateListener {
                animatedProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }

        invalidate()
        // 3.4s cleanly outlasts stock Android 11 VolumeDialogImpl's 3.0s timeout
        postDelayed(autoHideRunnable, 3400L)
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
        val r = GlassTheme.dp(context, 34f).coerceAtMost(rect.width() * 0.5f)

        if (cachedW != width || cachedH != height || cachedDark != isDark) {
            cachedW = width
            cachedH = height
            cachedDark = isDark
            rebuildShaders()
        }

        // 1. Soft floating elevation shadow
        shadowPaint.color = if (isDark) 0x78000000 else 0x2618304D
        shadowRect.set(rect.left - 1f, rect.top + pad * 0.45f, rect.right + 1f, rect.bottom + pad * 0.65f)
        canvas.drawRoundRect(shadowRect, r, r, shadowPaint)

        // 2. High-opacity frosted Liquid Glass shell (completely masks stock bar underneath)
        canvas.drawRoundRect(rect, r, r, bodyPaint)

        // 3. Top liquid specular reflection
        sheenRect.set(rect.left + 2f, rect.top + 2f, rect.right - 2f, rect.top + rect.height() * 0.28f)
        canvas.drawRoundRect(sheenRect, r - 2f, r - 2f, sheenPaint)

        // 4. Crisp outer dual-refraction border
        borderPaint.strokeWidth = GlassTheme.dp(context, 1.5f)
        canvas.drawRoundRect(rect, r, r, borderPaint)

        val cx = rect.centerX()

        // 5. Top clean numeric readout (or "Sessiz")
        textPaint.textSize = GlassTheme.dp(context, if (isMuted) 12f else 15.5f)
        textPaint.color = if (isMuted) GlassTheme.ACCENT_RED else GlassTheme.inkPrimary(isDark)
        val labelText = if (isMuted) "Sessiz" else "$displayPercent"
        canvas.drawText(labelText, cx, rect.top + GlassTheme.dp(context, 30f), textPaint)

        // 6. Wide visionOS-style recessed vertical liquid channel
        val wellW = GlassTheme.dp(context, 40f)
        val wellR = GlassTheme.dp(context, 20f)
        val wellTop = rect.top + GlassTheme.dp(context, 44f)
        val wellBottom = rect.bottom - GlassTheme.dp(context, 52f)
        wellRect.set(cx - wellW * 0.5f, wellTop, cx + wellW * 0.5f, wellBottom)

        wellPaint.color = if (isDark) 0x55060A14 else 0x1A18304D
        canvas.drawRoundRect(wellRect, wellR, wellR, wellPaint)

        // Clip liquid fill cleanly inside the rounded channel
        val saveCount = canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(wellRect, wellR, wellR, Path.Direction.CW)
        canvas.clipPath(clipPath)

        val fillH = (wellRect.height() * animatedProgress).coerceAtLeast(0f)
        if (fillH > 1f) {
            val topY = (wellBottom - fillH).coerceAtLeast(wellTop)
            fillRect.set(wellRect.left, topY, wellRect.right, wellBottom)

            val highVol = animatedProgress > 0.82f
            val botCol = when {
                isMuted -> GlassTheme.ACCENT_RED
                highVol -> 0xFF0A84FF.toInt()
                isDark -> 0xFF1D6BFF.toInt()
                else -> 0xFF0A84FF.toInt()
            }
            val topCol = when {
                isMuted -> 0xFFFF6B6B.toInt()
                highVol -> 0xFF7BE3FF.toInt()
                isDark -> 0xFF7AD4FF.toInt()
                else -> 0xFF56C4FF.toInt()
            }

            fillPaint.shader = LinearGradient(
                fillRect.left, wellBottom, fillRect.right, wellTop,
                botCol, topCol, Shader.TileMode.CLAMP
            )
            canvas.drawRect(fillRect, fillPaint)

            // Subtle vertical glass gloss reflection along left edge of liquid
            meniscusPaint.shader = LinearGradient(
                wellRect.left, topY, wellRect.left + wellW * 0.45f, topY,
                0x55FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP
            )
            canvas.drawRect(wellRect.left, topY, wellRect.left + wellW * 0.45f, wellBottom, meniscusPaint)

            // Crisp glowing liquid meniscus top highlight line
            meniscusPaint.shader = null
            meniscusPaint.color = 0xAAFFFFFF.toInt()
            val menH = GlassTheme.dp(context, 3f)
            meniscusRect.set(wellRect.left + 3f, topY, wellRect.right - 3f, topY + menH)
            canvas.drawRoundRect(meniscusRect, menH * 0.5f, menH * 0.5f, meniscusPaint)
        }
        canvas.restoreToCount(saveCount)

        // Delicate recessed channel border
        wellStrokePaint.strokeWidth = GlassTheme.dp(context, 1f)
        wellStrokePaint.color = if (isDark) 0x33FFFFFF else 0x55FFFFFF
        canvas.drawRoundRect(wellRect, wellR, wellR, wellStrokePaint)

        // 7. Bottom dynamic speaker / mute glyph
        val iconCy = rect.bottom - GlassTheme.dp(context, 26f)
        val iconSize = GlassTheme.dp(context, 22f)
        drawSpeakerIcon(canvas, cx, iconCy, iconSize)
    }

    private fun rebuildShaders() {
        if (isDark) {
            // 98% opaque smoked liquid glass completely masks underlying system dialog
            bodyPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0xFA1E2C46.toInt(), 0xFA111A2E.toInt(), 0xFC080E1B.toInt()),
                floatArrayOf(0f, 0.46f, 1f),
                Shader.TileMode.CLAMP
            )
            sheenPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.top + rect.height() * 0.28f,
                0x2EFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP
            )
            borderPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0x88FFFFFF.toInt(), 0x2AFFFFFF, 0x55FFFFFF),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            // 98% opaque frosted pearl liquid glass completely masks underlying system dialog
            bodyPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0xFCFFFFFF.toInt(), 0xFAF1F6FD.toInt(), 0xF8E3ECF8.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            sheenPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.top + rect.height() * 0.28f,
                0xAAFFFFFF.toInt(), 0x00FFFFFF, Shader.TileMode.CLAMP
            )
            borderPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0xFFFFFFFF.toInt(), 0xAAFFFFFF.toInt(), 0xEEFFFFFF.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    private fun drawSpeakerIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val color = if (isMuted) GlassTheme.ACCENT_RED else GlassTheme.accentPrimary(isDark)
        iconPaint.color = color
        iconPaint.style = Paint.Style.FILL
        val sx = cx - s * 0.14f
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
            if (animatedProgress > 0.02f) {
                arcRect.set(sx + s * 0.02f, cy - s * 0.16f, sx + s * 0.23f, cy + s * 0.16f)
                canvas.drawArc(arcRect, -48f, 96f, false, iconPaint)
            }
            if (animatedProgress > 0.35f) {
                arcRect.set(sx - s * 0.01f, cy - s * 0.26f, sx + s * 0.34f, cy + s * 0.26f)
                canvas.drawArc(arcRect, -46f, 92f, false, iconPaint)
            }
            if (animatedProgress > 0.70f) {
                arcRect.set(sx - s * 0.04f, cy - s * 0.36f, sx + s * 0.45f, cy + s * 0.36f)
                canvas.drawArc(arcRect, -44f, 88f, false, iconPaint)
            }
        }
    }
}
