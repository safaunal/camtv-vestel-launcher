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
import android.view.animation.LinearInterpolator
import android.widget.HorizontalScrollView
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/**
 * 60fps Bold Liquid-Mercury Elastic Focus Lens (v2.3.2):
 * - Uses two-edge fluid physics (fast leading edge + thick delayed trailing pull,
 *   area-conserving mid-flight vertical pinch, and subtle jelly settle).
 * - Compensates source bounds by live HorizontalScrollView scrollDelta on EVERY frame
 *   so scrolling past card 5 or whipping rapidly back to card 0 stays 100% fluid and
 *   never drifts or clips.
 * - Renders a bold 3.5dp luminous Liquid Glass rim with soft app-accent outer bloom.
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
    private var scrollHostRef: WeakReference<HorizontalScrollView>? = null
    private var startScrollX: Int = 0

    private var animator: ValueAnimator? = null
    private var animProgress: Float = 1f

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
        if (visibleActive && animProgress >= 0.99f) {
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
        animProgress = 1f
        targetRef = null
        scrollHostRef = null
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
            invalidate()
        }
    }

    fun glideTo(
        target: View,
        rootContainer: View,
        cornerRadiusPx: Float,
        accent: Int,
        isDark: Boolean,
        insetPx: Float = 0f,
        scrollHost: HorizontalScrollView? = null
    ) {
        targetRef = WeakReference(target)
        rootRef = WeakReference(rootContainer)
        scrollHostRef = if (scrollHost != null) WeakReference(scrollHost) else null
        startScrollX = scrollHost?.scrollX ?: 0
        currentInsetPx = insetPx
        accentColor = accent
        darkMode = isDark

        if (target.width <= 0 || target.height <= 0) {
            target.post {
                if (target.hasFocus()) {
                    glideTo(target, rootContainer, cornerRadiusPx, accent, isDark, insetPx, scrollHost)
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

        // Only do fluid horizontal/nearby glide; snap cleanly when jumping across distant bands
        if (!wasVisible || dy > GlassTheme.dp(context, 130f) || dx > GlassTheme.dp(context, 620f)) {
            animator?.cancel()
            animProgress = 1f
            currentRect.set(liveTargetRect)
            curRadius = toRadius
            invalidate()
            postDelayed({ syncToLiveTargetIfSettled() }, 180L)
            return
        }

        fromRect.set(currentRect)
        fromRadius = curRadius
        animProgress = 0f

        val maxPinchPx = GlassTheme.dp(context, 9.0f)
        val maxJellyPx = GlassTheme.dp(context, 2.2f)
        val maxRadBoostPx = GlassTheme.dp(context, 9.0f)

        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 300L
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                val t = va.animatedValue as Float
                animProgress = t

                val tView = targetRef?.get()
                val rView = rootRef?.get()
                if (tView != null && rView != null && tView.isShown) {
                    computeLiveVisualRect(tView, rView, liveTargetRect)
                }

                // Compensate source rect by live horizontal scroll delta so off-screen cards 6..12
                // and fast return to card 0 glide with the exact same silky liquidity!
                val curScrollX = scrollHostRef?.get()?.scrollX ?: startScrollX
                val scrollDelta = (curScrollX - startScrollX).toFloat()
                val adjSrcL = fromRect.left - scrollDelta
                val adjSrcR = fromRect.right - scrollDelta

                // Liquid-mercury two-edge physics:
                val leadT = (t * 1.45f).coerceAtMost(1f)
                val leadRaw = 1f - (1f - leadT).pow(4)
                val overshoot = if (t > 0.55f) {
                    sin(((t - 0.55f) / 0.45f) * Math.PI).toFloat() * 0.04f * (1f - t) * 2.2f
                } else 0f
                val lead = leadRaw + overshoot

                val trailNorm = ((t - 0.14f) / 0.86f).coerceIn(0f, 1f)
                val trailPow = trailNorm.pow(2.15f)
                val trailSmooth = trailPow * (2f - trailPow)

                val movingRight = liveTargetRect.left >= adjSrcL
                val curL = if (movingRight) {
                    lerp(adjSrcL, liveTargetRect.left, trailSmooth)
                } else {
                    lerp(adjSrcL, liveTargetRect.left, lead)
                }
                val curR = if (movingRight) {
                    lerp(adjSrcR, liveTargetRect.right, lead)
                } else {
                    lerp(adjSrcR, liveTargetRect.right, trailSmooth)
                }

                val stretch = ((curR - curL) - liveTargetRect.width()).coerceAtLeast(0f)
                val pinch = (stretch * 0.11f).coerceAtMost(maxPinchPx)
                val jelly = if (t > 0.65f) {
                    sin(((t - 0.65f) / 0.35f) * Math.PI).toFloat() * maxJellyPx
                } else 0f

                val easeOutCubic = 1f - (1f - t).pow(3)
                val curT = lerp(fromRect.top, liveTargetRect.top, easeOutCubic) + pinch - jelly
                val curB = lerp(fromRect.bottom, liveTargetRect.bottom, easeOutCubic) - pinch + jelly

                if (t >= 0.999f) {
                    currentRect.set(liveTargetRect)
                    curRadius = toRadius
                } else {
                    currentRect.set(curL, curT, curR.coerceAtLeast(curL + 16f), curB.coerceAtLeast(curT + 16f))
                    curRadius = lerp(fromRadius, toRadius, easeOutCubic) + (stretch * 0.08f).coerceAtMost(maxRadBoostPx)
                }
                invalidate()
            }
            start()
        }
    }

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

        // 1. Bold app-tinted outer bloom
        val haloW = GlassTheme.dp(context, 7.5f)
        haloPaint.strokeWidth = haloW
        haloPaint.color = GlassTheme.withAlpha(accentColor, if (darkMode) 0.36f else 0.24f)
        glowRect.set(
            currentRect.left - haloW * 0.22f,
            currentRect.top - haloW * 0.22f,
            currentRect.right + haloW * 0.22f,
            currentRect.bottom + haloW * 0.22f
        )
        canvas.drawRoundRect(glowRect, r + haloW * 0.18f, r + haloW * 0.18f, haloPaint)

        // 2. Luminous Liquid Glass surface highlight
        fillPaint.shader = LinearGradient(
            currentRect.left, currentRect.top,
            currentRect.right * 0.65f, currentRect.bottom,
            intArrayOf(
                GlassTheme.withAlpha(Color.WHITE, if (darkMode) 0.18f else 0.26f),
                GlassTheme.withAlpha(Color.WHITE, 0.03f),
                GlassTheme.withAlpha(accentColor, if (darkMode) 0.14f else 0.08f)
            ),
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(currentRect, r, r, fillPaint)

        // 3. Bold 3.4dp luminous white Liquid Glass rim
        rimPaint.strokeWidth = GlassTheme.dp(context, 3.4f)
        rimPaint.shader = LinearGradient(
            currentRect.left, currentRect.top,
            currentRect.right, currentRect.bottom,
            if (darkMode) {
                intArrayOf(
                    0xFAFFFFFF.toInt(),
                    0xCCFFFFFF.toInt(),
                    GlassTheme.withAlpha(accentColor, 0.88f)
                )
            } else {
                intArrayOf(
                    GlassTheme.ACCENT_AZURE,
                    GlassTheme.withAlpha(GlassTheme.ACCENT_AZURE, 0.78f),
                    GlassTheme.ACCENT_AZURE
                )
            },
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(currentRect, r, r, rimPaint)
    }
}
