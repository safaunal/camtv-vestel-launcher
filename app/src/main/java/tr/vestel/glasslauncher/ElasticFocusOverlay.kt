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
import android.view.ViewTreeObserver
import android.view.animation.PathInterpolator
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.sin

/**
 * 60fps Apple tvOS-style Liquid Glass Elastic Focus Lens (v2.3.1):
 * - Continuously tracks the live visual bounds of the focused view (including scale,
 *   translation, and parent HorizontalScrollView/ScrollView scrolling) on EVERY frame
 *   and on scroll changes, so it NEVER drifts outside cards on fast D-pad navigation.
 * - Uses Apple's silky ease-out spring curve (cubic-bezier 0.22, 1, 0.36, 1) with a
 *   refined leading-edge liquid glide and luminous glass specular edge instead of a
 *   harsh flat white wireframe.
 */
class ElasticFocusOverlay(context: Context) : View(context) {

    private val currentRect = RectF()
    private val fromRect = RectF()
    private val liveTargetRect = RectF()
    private val glowRect = RectF()
    private val tmpTargetLoc = IntArray(2)
    private val tmpRootLoc = IntArray(2)

    private var fromRadius = 20f
    private var toRadius = 20f
    private var curRadius = 20f
    private var currentInsetPx = 0f

    private var accentColor: Int = GlassTheme.ACCENT_AZURE
    private var darkMode: Boolean = true
    private var visibleActive: Boolean = false

    private var targetRef: WeakReference<View>? = null
    private var rootRef: WeakReference<View>? = null
    private var animator: ValueAnimator? = null
    private var animProgress: Float = 1f

    // Apple-style silky spring-out curve
    private val silkyCurve = PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val scrollListener = ViewTreeObserver.OnScrollChangedListener {
        if (visibleActive) {
            syncToLiveTargetIfSettled()
        }
    }

    init {
        isFocusable = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try {
            viewTreeObserver.addOnScrollChangedListener(scrollListener)
        } catch (_: Throwable) {
        }
    }

    override fun onDetachedFromWindow() {
        try {
            viewTreeObserver.removeOnScrollChangedListener(scrollListener)
        } catch (_: Throwable) {
        }
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    fun hide() {
        animator?.cancel()
        targetRef = null
        if (visibleActive) {
            visibleActive = false
            invalidate()
        }
    }

    fun syncToLiveTargetIfSettled() {
        val target = targetRef?.get() ?: return
        val root = rootRef?.get() ?: return
        if (!target.isShown || !target.hasFocus()) return
        if (!computeLiveVisualRect(target, root, liveTargetRect)) return
        if (animProgress >= 0.99f) {
            currentRect.set(liveTargetRect)
            curRadius = toRadius
        }
        invalidate()
    }

    fun glideTo(
        target: View,
        rootContainer: View,
        cornerRadiusPx: Float,
        accent: Int,
        isDark: Boolean,
        insetPx: Float = 0f
    ) {
        targetRef = WeakReference(target)
        rootRef = WeakReference(rootContainer)
        currentInsetPx = insetPx
        accentColor = accent
        darkMode = isDark

        if (target.width <= 0 || target.height <= 0) {
            target.post {
                if (target.hasFocus()) {
                    glideTo(target, rootContainer, cornerRadiusPx, accent, isDark, insetPx)
                }
            }
            return
        }

        if (!computeLiveVisualRect(target, rootContainer, liveTargetRect)) return

        val wasVisible = visibleActive
        val dy = if (wasVisible) abs(liveTargetRect.centerY() - currentRect.centerY()) else 999f
        val dx = if (wasVisible) abs(liveTargetRect.centerX() - currentRect.centerX()) else 999f

        toRadius = cornerRadiusPx
        visibleActive = true

        // Only do horizontal/nearby elastic glide; snap cleanly when jumping across distant bands
        if (!wasVisible || dy > GlassTheme.dp(context, 130f) || dx > GlassTheme.dp(context, 560f)) {
            animator?.cancel()
            animProgress = 1f
            currentRect.set(liveTargetRect)
            curRadius = toRadius
            invalidate()
            // Re-sync after view scale/scroll finishes settling
            postDelayed({ syncToLiveTargetIfSettled() }, 180L)
            return
        }

        fromRect.set(currentRect)
        fromRadius = curRadius
        animProgress = 0f

        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 210L
            interpolator = silkyCurve
            addUpdateListener { va ->
                val p = va.animatedValue as Float
                animProgress = p

                // Re-read target's LIVE screen rect every single frame so HorizontalScrollView
                // movement and card scale/lift NEVER cause the lens to drift out of bounds!
                val tView = targetRef?.get()
                val rView = rootRef?.get()
                if (tView != null && rView != null && tView.isShown) {
                    computeLiveVisualRect(tView, rView, liveTargetRect)
                }

                // Refined, subtle liquid stretch: leading edge glides slightly ahead of trailing edge
                val lead = (p * 1.14f).coerceAtMost(1f)
                val trail = ((p - 0.10f) / 0.90f).coerceIn(0f, 1f)

                val movingRight = liveTargetRect.centerX() >= fromRect.centerX()
                val movingDown = liveTargetRect.centerY() >= fromRect.centerY()

                val curL = if (movingRight) lerp(fromRect.left, liveTargetRect.left, trail) else lerp(fromRect.left, liveTargetRect.left, lead)
                val curR = if (movingRight) lerp(fromRect.right, liveTargetRect.right, lead) else lerp(fromRect.right, liveTargetRect.right, trail)
                val curT = if (movingDown) lerp(fromRect.top, liveTargetRect.top, trail) else lerp(fromRect.top, liveTargetRect.top, lead)
                val curB = if (movingDown) lerp(fromRect.bottom, liveTargetRect.bottom, lead) else lerp(fromRect.bottom, liveTargetRect.bottom, trail)

                // Ultra-gentle liquid vertical breathing mid-glide (max 1.8dp)
                val mid = sin(p * Math.PI).toFloat()
                val isHoriz = abs(liveTargetRect.centerX() - fromRect.centerX()) > abs(liveTargetRect.centerY() - fromRect.centerY())
                val breathe = if (isHoriz) mid * GlassTheme.dp(context, 1.8f) else 0f

                currentRect.set(curL, curT + breathe, curR, curB - breathe)
                curRadius = lerp(fromRadius, toRadius, p)
                invalidate()
            }
            start()
        }
    }

    /**
     * Computes the exact visual bounds of [target] inside [root] accounting for live
     * scaleX/scaleY, translation, and any ancestor scroll offset.
     */
    private fun computeLiveVisualRect(target: View, root: View, out: RectF): Boolean {
        if (target.width <= 0 || target.height <= 0) return false
        target.getLocationInWindow(tmpTargetLoc)
        root.getLocationInWindow(tmpRootLoc)

        val visW = target.width * target.scaleX
        val visH = target.height * target.scaleY
        val inset = currentInsetPx * target.scaleX

        val l = (tmpTargetLoc[0] - tmpRootLoc[0]).toFloat() + inset
        val t = (tmpTargetLoc[1] - tmpRootLoc[1]).toFloat() + inset * 0.7f
        val r = l + visW - inset * 2f
        val b = t + visH - inset * 1.8f

        if (r <= l || b <= t) return false
        out.set(l, t, r, b)
        return true
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    override fun onDraw(canvas: Canvas) {
        if (!visibleActive || currentRect.isEmpty) return

        val r = curRadius.coerceAtMost(minOf(currentRect.width(), currentRect.height()) * 0.5f)

        // 1. Soft atmospheric accent outer glow (never harsh)
        val haloW = GlassTheme.dp(context, 5.5f)
        haloPaint.strokeWidth = haloW
        haloPaint.color = GlassTheme.withAlpha(accentColor, if (darkMode) 0.24f else 0.18f)
        glowRect.set(
            currentRect.left - haloW * 0.2f,
            currentRect.top - haloW * 0.2f,
            currentRect.right + haloW * 0.2f,
            currentRect.bottom + haloW * 0.2f
        )
        canvas.drawRoundRect(glowRect, r + haloW * 0.15f, r + haloW * 0.15f, haloPaint)

        // 2. Luminous Liquid Glass surface sheen (subtle optical refraction feel)
        fillPaint.shader = LinearGradient(
            currentRect.left, currentRect.top,
            currentRect.right * 0.6f, currentRect.bottom,
            intArrayOf(
                GlassTheme.withAlpha(Color.WHITE, if (darkMode) 0.13f else 0.22f),
                GlassTheme.withAlpha(Color.WHITE, 0.02f),
                GlassTheme.withAlpha(accentColor, if (darkMode) 0.10f else 0.07f)
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(currentRect, r, r, fillPaint)

        // 3. Refined specular Liquid Glass rim (bright top-left light catch, soft tinted bottom)
        rimPaint.strokeWidth = GlassTheme.dp(context, 1.8f)
        rimPaint.shader = LinearGradient(
            currentRect.left, currentRect.top,
            currentRect.right, currentRect.bottom,
            if (darkMode) {
                intArrayOf(
                    0xE6FFFFFF.toInt(),
                    0x66FFFFFF,
                    GlassTheme.withAlpha(accentColor, 0.72f)
                )
            } else {
                intArrayOf(
                    GlassTheme.ACCENT_AZURE,
                    GlassTheme.withAlpha(GlassTheme.ACCENT_AZURE, 0.65f),
                    GlassTheme.ACCENT_AZURE
                )
            },
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(currentRect, r, r, rimPaint)
    }
}
