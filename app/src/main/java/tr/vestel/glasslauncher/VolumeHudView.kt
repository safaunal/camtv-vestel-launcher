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
 * V1 Ultra-Slim Liquid Glass Vertical Volume HUD (56x264dp):
 * - Sleek narrow frosted capsule with 6dp luminous liquid line, crisp top number,
 *   and dynamic bottom speaker/mute icon.
 * - Snaps opaque at 0ms on show to avoid stock VolumeDialogImpl flashing through.
 * - Invokes onAutoHidden callback when dismissed so VolumeAccessibilityService can detach
 *   the overlay from WindowManager — zero GPU texture/SurfaceFlinger overhead in YouTube/apps!
 */
class VolumeHudView(context: Context) : View(context) {

    var onAutoHidden: (() -> Unit)? = null

    private var isDark: Boolean = false
    private var animatedProgress: Float = 0.45f
    private var targetProgress: Float = 0.45f
    private var displayPercent: Int = 45
    private var isMuted: Boolean = false

    private var barAnimator: ValueAnimator? = null
    private val smoothInterpolator = DecelerateInterpolator(2.1f)

    private val rect = RectF()
    private val shadowRect = RectF()
    private val sheenRect = RectF()
    private val trackRect = RectF()
    private val fillRect = RectF()
    private val glowRect = RectF()
    private val arcRect = RectF()
    private val speakerPath = Path()
    private val clipPath = Path()

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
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
            .translationX(GlassTheme.dp(context, 14f))
            .setDuration(220L)
            .setInterpolator(smoothInterpolator)
            .withEndAction {
                visibility = GONE
                translationX = 0f
                onAutoHidden?.invoke()
            }
            .start()
    }

    init {
        visibility = GONE
        alpha = 1f
        translationX = 0f
        setLayerType(LAYER_TYPE_NONE, null)
    }

    fun applyTheme(dark: Boolean) {
        isDark = dark
        cachedW = -1
        invalidate()
    }

    fun showVolume(current: Int, max: Int, muted: Boolean) {
        val safeMax = max.coerceAtLeast(1)
        isMuted = muted || current == 0
        val newTarget = if (isMuted) 0f else (current.toFloat() / safeMax.toFloat()).coerceIn(0f, 1f)
        displayPercent = if (isMuted) 0 else ((current * 100f) / safeMax).toInt().coerceIn(0, 100)
        targetProgress = newTarget

        // Instant 0ms opaque entrance
        removeCallbacks(autoHideRunnable)
        animate().cancel()
        if (visibility != VISIBLE || alpha < 1f || translationX != 0f) {
            translationX = 0f
            alpha = 1f
            visibility = VISIBLE
            scaleX = 0.96f
            scaleY = 0.98f
            animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(130L)
                .setInterpolator(smoothInterpolator)
                .start()
        }

        barAnimator?.cancel()
        barAnimator = ValueAnimator.ofFloat(animatedProgress, targetProgress).apply {
            duration = 115L
            interpolator = smoothInterpolator
            addUpdateListener {
                animatedProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }

        invalidate()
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

        val pad = GlassTheme.dp(context, 4f)
        rect.set(pad, pad, w - pad, h - pad)
        val r = rect.width() * 0.5f

        if (cachedW != width || cachedH != height || cachedDark != isDark) {
            cachedW = width
            cachedH = height
            cachedDark = isDark
            rebuildShaders()
        }

        // 1. Soft shadow
        shadowPaint.color = if (isDark) 0x72000000 else 0x2418304D
        shadowRect.set(rect.left - 1f, rect.top + pad * 0.4f, rect.right + 1f, rect.bottom + pad * 0.6f)
        canvas.drawRoundRect(shadowRect, r, r, shadowPaint)

        // 2. Clipped frosted capsule body + top specular sheen (zero radius mismatch)
        val save = canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW)
        canvas.clipPath(clipPath)

        canvas.drawRect(rect, bodyPaint)
        sheenRect.set(rect.left, rect.top, rect.right, rect.top + rect.height() * 0.28f)
        canvas.drawRect(sheenRect, sheenPaint)
        canvas.restoreToCount(save)

        // 3. Crisp outer border
        borderPaint.strokeWidth = GlassTheme.dp(context, 1.3f)
        canvas.drawRoundRect(rect, r, r, borderPaint)

        val cx = rect.centerX()

        // 4. Top clean numeric level
        textPaint.textSize = GlassTheme.dp(context, if (isMuted) 10.5f else 13.5f)
        textPaint.color = if (isMuted) GlassTheme.ACCENT_RED else GlassTheme.inkPrimary(isDark)
        val labelText = if (isMuted) "—" else "$displayPercent"
        canvas.drawText(labelText, cx, rect.top + GlassTheme.dp(context, 26f), textPaint)

        // 5. V1 Ultra-slim 6dp vertical luminous liquid line
        val trackW = GlassTheme.dp(context, 6.5f)
        val trackR = trackW * 0.5f
        val trackTop = rect.top + GlassTheme.dp(context, 38f)
        val trackBottom = rect.bottom - GlassTheme.dp(context, 44f)
        trackRect.set(cx - trackW * 0.5f, trackTop, cx + trackW * 0.5f, trackBottom)
        trackPaint.color = if (isDark) 0x2EFFFFFF else 0x2218304D
        canvas.drawRoundRect(trackRect, trackR, trackR, trackPaint)

        val fillH = (trackRect.height() * animatedProgress).coerceAtLeast(0f)
        if (fillH > 1f) {
            val topY = (trackBottom - fillH.coerceAtLeast(trackW)).coerceAtLeast(trackTop)
            fillRect.set(trackRect.left, topY, trackRect.right, trackBottom)

            // Soft luminous glow aura around the slim liquid line
            val gPad = GlassTheme.dp(context, 3.5f)
            glowRect.set(fillRect.left - gPad, fillRect.top - gPad * 0.5f, fillRect.right + gPad, fillRect.bottom + gPad * 0.5f)
            glowPaint.color = GlassTheme.withAlpha(GlassTheme.accentPrimary(isDark), if (isDark) 0.28f else 0.18f)
            canvas.drawRoundRect(glowRect, trackR + gPad, trackR + gPad, glowPaint)

            fillPaint.shader = LinearGradient(
                fillRect.left, trackBottom, fillRect.left, trackTop,
                0xFF0A84FF.toInt(),
                0xFF72D2FF.toInt(),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(fillRect, trackR, trackR, fillPaint)
        }

        // 6. Bottom crisp speaker / mute glyph
        val iconCy = rect.bottom - GlassTheme.dp(context, 22f)
        drawSpeakerIcon(canvas, cx, iconCy, GlassTheme.dp(context, 18f))
    }

    private fun rebuildShaders() {
        if (isDark) {
            bodyPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0xFA1B2840.toInt(), 0xFA10182B.toInt(), 0xFC080E1B.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            sheenPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.top + rect.height() * 0.28f,
                0x2BFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP
            )
            borderPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0x78FFFFFF, 0x26FFFFFF, 0x4AFFFFFF),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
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
        iconPaint.strokeWidth = (s * 0.10f).coerceAtLeast(1.8f)
        if (isMuted) {
            canvas.drawLine(sx + s * 0.18f, cy - s * 0.13f, sx + s * 0.38f, cy + s * 0.13f, iconPaint)
            canvas.drawLine(sx + s * 0.38f, cy - s * 0.13f, sx + s * 0.18f, cy + s * 0.13f, iconPaint)
        } else {
            if (animatedProgress > 0.02f) {
                arcRect.set(sx + s * 0.02f, cy - s * 0.17f, sx + s * 0.24f, cy + s * 0.17f)
                canvas.drawArc(arcRect, -48f, 96f, false, iconPaint)
            }
            if (animatedProgress > 0.45f) {
                arcRect.set(sx - s * 0.02f, cy - s * 0.29f, sx + s * 0.36f, cy + s * 0.29f)
                canvas.drawArc(arcRect, -46f, 92f, false, iconPaint)
            }
        }
    }
}
