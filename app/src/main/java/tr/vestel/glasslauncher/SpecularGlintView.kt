package tr.vestel.glasslauncher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.sin

/**
 * Shared 128x128 tileable monochromatic film-grain BitmapShader (allocated once, reused everywhere).
 */
object GrainTexturePool {
    private var cachedBitmap: Bitmap? = null

    fun getShader(): BitmapShader {
        val bmp = cachedBitmap ?: createGrain(128).also { cachedBitmap = it }
        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private fun createGrain(size: Int): Bitmap {
        val pixels = IntArray(size * size)
        var seed = 0x4E31A927.toInt()
        for (i in pixels.indices) {
            seed = seed xor (seed shl 13)
            seed = seed xor (seed ushr 17)
            seed = seed xor (seed shl 5)
            val v = seed and 0xFF
            val lum = if (v > 128) 255 else 0
            val a = ((v * 22) ushr 8).coerceIn(3, 22)
            pixels[i] = Color.argb(a, lum, lum, lum)
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }
}

/**
 * BeoCinema Zero-Alloc Machined Glass Surface Overlay:
 * - Replaces per-frame RadialGradient allocations in card overlays with strictly cached shaders
 *   rebuilt only when dimensions or focus state change (0 allocations during scroll/animation).
 * - Renders 4 tactile luxury cues:
 *   1. Fine monochromatic film grain (shared GrainTexturePool)
 *   2. Soft bottom-center accent floor bloom (intensifies gracefully on focus)
 *   3. Upper-third specular glass sheen
 *   4. Precision top-edge metallic catch-light bevel (anodized titanium / chamfered sapphire glass)
 */
class BeoCardSurfaceView(
    context: Context,
    private val cornerRadiusPx: Float,
    private val accentColor: Int,
    private val isDark: Boolean,
    private val drawGrain: Boolean = true,
    private val drawAccentBloom: Boolean = true,
    private val grainAlpha: Int = if (isDark) 20 else 11
) : View(context) {

    private var isCardFocused: Boolean = false
    private var cachedW = -1
    private var cachedH = -1
    private var cachedFocused = false

    private val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        if (drawGrain) {
            shader = GrainTexturePool.getShader()
            alpha = grainAlpha
            isFilterBitmap = false
        }
    }
    private val washPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val clipPath = Path()
    private val rect = RectF()
    private val sheenRect = RectF()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setCardFocused(focused: Boolean) {
        if (isCardFocused != focused) {
            isCardFocused = focused
            invalidate()
        }
    }

    private fun rebuildShaders(w: Float, h: Float) {
        if (drawAccentBloom) {
            val coreAlpha = when {
                isDark && isCardFocused -> 0.44f
                isDark -> 0.24f
                isCardFocused -> 0.22f
                else -> 0.12f
            }
            val midAlpha = coreAlpha * 0.42f
            washPaint.shader = RadialGradient(
                w * 0.5f,
                h * 1.06f,
                maxOf(w, h) * 0.78f,
                intArrayOf(
                    GlassTheme.withAlpha(accentColor, coreAlpha),
                    GlassTheme.withAlpha(accentColor, midAlpha),
                    0x00000000
                ),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        val sheenTopAlpha = when {
            isDark && isCardFocused -> 0.14f
            isDark -> 0.06f
            isCardFocused -> 0.42f
            else -> 0.24f
        }
        sheenPaint.shader = LinearGradient(
            0f, 0f, 0f, h * 0.40f,
            GlassTheme.withAlpha(0xFFF4F1EA.toInt(), sheenTopAlpha),
            0x00F4F1EA,
            Shader.TileMode.CLAMP
        )

        // Precision top-edge metallic catch-light bevel (transparent -> luminous platinum -> transparent)
        val bevelCenter = when {
            isDark && isCardFocused -> 0x9EF4F1EA.toInt()
            isDark -> 0x36F4F1EA
            isCardFocused -> 0xE6FFFFFF.toInt()
            else -> 0x88FFFFFF.toInt()
        }
        val bevelEdge = if (isDark) 0x00F4F1EA else 0x00FFFFFF
        bevelPaint.strokeWidth = GlassTheme.dp(context, if (isCardFocused) 1.35f else 1.0f)
        bevelPaint.shader = LinearGradient(
            cornerRadiusPx * 0.6f, 0f,
            (w - cornerRadiusPx * 0.6f).coerceAtLeast(cornerRadiusPx + 2f), 0f,
            intArrayOf(bevelEdge, bevelCenter, bevelCenter, bevelEdge),
            floatArrayOf(0f, 0.28f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (width != cachedW || height != cachedH || isCardFocused != cachedFocused) {
            cachedW = width
            cachedH = height
            cachedFocused = isCardFocused
            rect.set(0f, 0f, w, h)
            sheenRect.set(0f, 0f, w, h * 0.40f)
            clipPath.reset()
            clipPath.addRoundRect(rect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
            rebuildShaders(w, h)
        }

        val save = canvas.save()
        canvas.clipPath(clipPath)
        if (drawGrain) canvas.drawRect(rect, grainPaint)
        if (drawAccentBloom) canvas.drawRect(rect, washPaint)
        canvas.drawRect(sheenRect, sheenPaint)
        canvas.restoreToCount(save)

        // Crisp top-edge architectural light catch
        val inset = cornerRadiusPx * 0.72f
        val y = bevelPaint.strokeWidth * 0.6f
        if (w > inset * 2f + 4f) {
            canvas.drawLine(inset, y, w - inset, y, bevelPaint)
        }
    }
}

/**
 * Lightweight zero-alloc top catch-light bevel + optional film grain for drawers & modals.
 */
class BeoPanelOverlayView(
    context: Context,
    private val cornerRadiusPx: Float,
    private val isDark: Boolean,
    private val drawGrain: Boolean = true
) : View(context) {

    private var cachedW = -1
    private var cachedH = -1
    private val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        if (drawGrain) {
            shader = GrainTexturePool.getShader()
            alpha = if (isDark) 20 else 12
            isFilterBitmap = false
        }
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val clipPath = Path()
    private val rect = RectF()
    private val sheenRect = RectF()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (width != cachedW || height != cachedH) {
            cachedW = width
            cachedH = height
            rect.set(0f, 0f, w, h)
            sheenRect.set(0f, 0f, w, minOf(h * 0.24f, GlassTheme.dp(context, 120f)))
            clipPath.reset()
            clipPath.addRoundRect(rect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)

            sheenPaint.shader = LinearGradient(
                0f, 0f, 0f, sheenRect.bottom,
                if (isDark) 0x16F4F1EA else 0x55FFFFFF,
                0x00FFFFFF,
                Shader.TileMode.CLAMP
            )
            val bevelCenter = if (isDark) 0x6EF4F1EA else 0xDDFFFFFF.toInt()
            bevelPaint.strokeWidth = GlassTheme.dp(context, 1.25f)
            bevelPaint.shader = LinearGradient(
                cornerRadiusPx, 0f,
                (w - cornerRadiusPx).coerceAtLeast(cornerRadiusPx + 2f), 0f,
                intArrayOf(0x00FFFFFF, bevelCenter, bevelCenter, 0x00FFFFFF),
                floatArrayOf(0f, 0.25f, 0.75f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        val save = canvas.save()
        canvas.clipPath(clipPath)
        if (drawGrain) canvas.drawRect(rect, grainPaint)
        canvas.drawRect(sheenRect, sheenPaint)
        canvas.restoreToCount(save)

        val inset = cornerRadiusPx * 0.85f
        val y = bevelPaint.strokeWidth * 0.6f
        if (w > inset * 2f + 4f) {
            canvas.drawLine(inset, y, w - inset, y, bevelPaint)
        }
    }
}

/**
 * Upgrade #1: Apple tvOS-style one-shot diagonal sapphire specular glass glint on card focus.
 * Zero per-frame allocation (caches a single LinearGradient and sweeps via Matrix.setTranslate)
 * and zero idle cost (hides itself GONE immediately when the 420ms sweep finishes).
 */
class SpecularGlintView(
    context: Context,
    private val cornerRadiusPx: Float
) : View(context) {

    private var progress: Float = -1f
    private var animator: ValueAnimator? = null
    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glintMatrix = Matrix()
    private var cachedShader: LinearGradient? = null
    private var cachedW = -1
    private var cachedH = -1
    private val clipPath = Path()
    private val rect = RectF()

    init {
        visibility = GONE
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun triggerGlint() {
        animator?.cancel()
        visibility = VISIBLE
        animator = ValueAnimator.ofFloat(-0.35f, 1.35f).apply {
            duration = 420L
            interpolator = DecelerateInterpolator(1.7f)
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    progress = -1f
                    visibility = GONE
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (progress < -0.34f || width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()

        if (width != cachedW || height != cachedH || cachedShader == null) {
            cachedW = width
            cachedH = height
            rect.set(0f, 0f, w, h)
            clipPath.reset()
            clipPath.addRoundRect(rect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
            val bandW = w * 0.44f
            cachedShader = LinearGradient(
                -bandW * 0.5f, 0f,
                bandW * 0.5f, h * 0.65f,
                intArrayOf(0x00F4F1EA, 0x24F4F1EA, 0x58FFFFFF, 0x22F4F1EA, 0x00F4F1EA),
                floatArrayOf(0f, 0.36f, 0.50f, 0.64f, 1f),
                Shader.TileMode.CLAMP
            )
            glintPaint.shader = cachedShader
        }

        val shader = cachedShader ?: return
        glintMatrix.setTranslate(w * progress, 0f)
        shader.setLocalMatrix(glintMatrix)

        val save = canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRect(rect, glintPaint)
        canvas.restoreToCount(save)
    }
}

/**
 * Upgrade #3: Tiny 3-bar Dynamic Island style equalizer indicator for the top-bar Now Playing pill.
 * Animates gently only while playing and visible; pauses cleanly in background (0% CPU).
 */
class MiniEqBarsView(context: Context) : View(context) {
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var playing = false
    private var barColor = 0xFF34C759.toInt()
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running || !playing || visibility != VISIBLE) {
                running = false
                return
            }
            invalidate()
            postDelayed(this, 60L)
        }
    }

    fun setState(isPlaying: Boolean, color: Int) {
        playing = isPlaying
        barColor = color
        if (playing && visibility == VISIBLE) {
            if (!running) {
                running = true
                post(tick)
            }
        } else {
            running = false
            removeCallbacks(tick)
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        running = false
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        barPaint.color = barColor
        val t = SystemClock.uptimeMillis() * 0.0065f
        val barW = (w / 5.2f).coerceAtLeast(2f)
        val gap = (w - barW * 3f) / 2f
        val r = barW * 0.5f

        val heights = if (playing) {
            floatArrayOf(
                0.35f + 0.55f * ((sin(t) + 1f) * 0.5f),
                0.30f + 0.68f * ((sin(t * 1.35f + 1.4f) + 1f) * 0.5f),
                0.32f + 0.52f * ((sin(t * 0.92f + 2.7f) + 1f) * 0.5f)
            )
        } else {
            floatArrayOf(0.32f, 0.55f, 0.32f)
        }

        for (i in 0..2) {
            val left = i * (barW + gap)
            val bh = h * heights[i]
            rect.set(left, h - bh, left + barW, h)
            canvas.drawRoundRect(rect, r, r, barPaint)
        }
    }
}

/**
 * Subtle monochromatic film-grain + gradient vignette overlay for Living-Room Ambient Mode (#5).
 */
class AmbientGrainOverlayView(context: Context) : View(context) {
    private val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = GrainTexturePool.getShader()
        alpha = 24
        isFilterBitmap = false
    }
    private val vigPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastH = -1

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (height != lastH) {
            lastH = height
            vigPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(0x3805070C, 0x1805070C, 0xCC05070C.toInt()),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, vigPaint)
        canvas.drawRect(0f, 0f, w, h, grainPaint)
    }
}
