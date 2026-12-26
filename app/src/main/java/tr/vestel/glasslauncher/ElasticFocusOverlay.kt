package tr.vestel.glasslauncher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.sin

/**
 * 60fps Liquid Glass Elastic Focus Glide ("sünme efekti") overlay:
 * When focus moves from one app tile or button to another, the leading edge
 * accelerates ahead while the trailing edge stretches smoothly behind, then
 * settles crisply onto the target with zero CPU usage at rest.
 */
class ElasticFocusOverlay(context: Context) : View(context) {

    private val currentRect = RectF()
    private val fromRect = RectF()
    private val toRect = RectF()
    private val glowRect = RectF()

    private var fromRadius = 24f
    private var toRadius = 24f
    private var curRadius = 24f

    private var accentColor: Int = GlassTheme.ACCENT_AZURE
    private var darkMode: Boolean = true
    private var visibleActive: Boolean = false

    private var animator: ValueAnimator? = null

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    init {
        isFocusable = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun hide() {
        animator?.cancel()
        if (visibleActive) {
            visibleActive = false
            invalidate()
        }
    }

    fun glideTo(
        target: View,
        rootContainer: View,
        cornerRadiusPx: Float,
        accent: Int,
        isDark: Boolean,
        insetPx: Float = 0f
    ) {
        if (target.width <= 0 || target.height <= 0) {
            target.post { glideTo(target, rootContainer, cornerRadiusPx, accent, isDark, insetPx) }
            return
        }

        val targetLoc = IntArray(2)
        val rootLoc = IntArray(2)
        target.getLocationInWindow(targetLoc)
        rootContainer.getLocationInWindow(rootLoc)

        val l = (targetLoc[0] - rootLoc[0]).toFloat() + insetPx
        val t = (targetLoc[1] - rootLoc[1]).toFloat() + insetPx
        val r = l + target.width.toFloat() - insetPx * 2f
        val b = t + target.height.toFloat() - insetPx * 2f

        accentColor = accent
        darkMode = isDark

        // If first focus or jumping very far vertically, snap cleanly without stretching across whole screen
        val prevVisible = visibleActive
        val dy = if (prevVisible) abs(t - currentRect.top) else 999f
        val dx = if (prevVisible) abs(l - currentRect.left) else 999f

        toRect.set(l, t, r, b)
        toRadius = cornerRadiusPx
        visibleActive = true

        if (!prevVisible || (dy > 260f && dx > 480f)) {
            animator?.cancel()
            currentRect.set(toRect)
            curRadius = toRadius
            invalidate()
            return
        }

        fromRect.set(currentRect)
        fromRadius = curRadius

        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 250L
            interpolator = DecelerateInterpolator(1.3f)
            addUpdateListener { va ->
                val p = va.animatedValue as Float
                // Asymmetric leading vs trailing progress creates the organic liquid "sünme" stretch!
                val lead = 1f - (1f - p) * (1f - p) * (1f - p)          // fast leading edge
                val trail = p * p * (3f - 2f * p) * 0.85f + p * 0.15f   // trailing elastic pull

                val movingRight = toRect.left >= fromRect.left
                val movingDown = toRect.top >= fromRect.top

                val curL = if (movingRight) lerp(fromRect.left, toRect.left, trail) else lerp(fromRect.left, toRect.left, lead)
                val curR = if (movingRight) lerp(fromRect.right, toRect.right, lead) else lerp(fromRect.right, toRect.right, trail)
                val curT = if (movingDown) lerp(fromRect.top, toRect.top, trail) else lerp(fromRect.top, toRect.top, lead)
                val curB = if (movingDown) lerp(fromRect.bottom, toRect.bottom, lead) else lerp(fromRect.bottom, toRect.bottom, trail)

                // Subtle vertical squash mid-flight when gliding horizontally for liquid feel
                val midStretch = sin(p * Math.PI).toFloat()
                val horizRatio = if (abs(toRect.left - fromRect.left) > abs(toRect.top - fromRect.top)) 1f else 0f
                val squash = midStretch * horizRatio * GlassTheme.dp(context, 3.2f)

                currentRect.set(curL, curT + squash, curR, curB - squash)
                curRadius = lerp(fromRadius, toRadius, p)
                invalidate()
            }
            start()
        }
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    override fun onDraw(canvas: Canvas) {
        if (!visibleActive || currentRect.isEmpty) return

        val r = curRadius.coerceAtMost(minOf(currentRect.width(), currentRect.height()) * 0.5f)

        // 1. Soft accent outer aura
        val haloW = GlassTheme.dp(context, 6f)
        haloPaint.strokeWidth = haloW
        haloPaint.color = GlassTheme.withAlpha(accentColor, if (darkMode) 0.34f else 0.24f)
        glowRect.set(
            currentRect.left - haloW * 0.25f,
            currentRect.top - haloW * 0.25f,
            currentRect.right + haloW * 0.25f,
            currentRect.bottom + haloW * 0.25f
        )
        canvas.drawRoundRect(glowRect, r + haloW * 0.2f, r + haloW * 0.2f, haloPaint)

        // 2. Subtle top liquid sheen inside the gliding frame
        sheenPaint.shader = LinearGradient(
            currentRect.left, currentRect.top,
            currentRect.left, currentRect.top + currentRect.height() * 0.45f,
            GlassTheme.withAlpha(Color.WHITE, if (darkMode) 0.14f else 0.24f),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(currentRect, r, r, sheenPaint)

        // 3. Crisp luminous white Liquid Glass focus rim
        rimPaint.strokeWidth = GlassTheme.dp(context, 2.3f)
        rimPaint.color = if (darkMode) 0xF2FFFFFF.toInt() else GlassTheme.ACCENT_AZURE
        canvas.drawRoundRect(currentRect, r, r, rimPaint)
    }
}
