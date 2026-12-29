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
 * Upgrade #1: Apple tvOS-style one-shot diagonal specular glass glint on card focus.
 * Zero-allocation 60fps rendering: transforms cached LinearGradient via Matrix.setTranslate.
 * Zero idle cost: hides itself (GONE) immediately when the 380ms sweep finishes.
 */
class SpecularGlintView(
    context: Context,
    private val cornerRadiusPx: Float
) : View(context) {

    private var progress: Float = -1f
    private var animator: ValueAnimator? = null
    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val rect = RectF()
    private val shaderMatrix = Matrix()
    private var cachedShader: LinearGradient? = null
    private var lastW = -1f
    private var lastH = -1f
    private var bandW = 0f

    init {
        visibility = GONE
        isClickable = false
        isFocusable = false
    }

    fun triggerGlint() {
        animator?.cancel()
        visibility = VISIBLE
        animator = ValueAnimator.ofFloat(-0.35f, 1.35f).apply {
            duration = 380L
            interpolator = DecelerateInterpolator(1.6f)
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
        rect.set(0f, 0f, w, h)

        if (w != lastW || h != lastH || cachedShader == null) {
            lastW = w
            lastH = h
            bandW = w * 0.42f
            cachedShader = LinearGradient(
                -bandW * 0.5f, 0f,
                bandW * 0.5f, h * 0.65f,
                intArrayOf(0x00FFFFFF, 0x36FFFFFF, 0x52FFFFFF, 0x36FFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.34f, 0.50f, 0.66f, 1f),
                Shader.TileMode.CLAMP
            )
            glintPaint.shader = cachedShader
        }

        val cx = w * progress
        shaderMatrix.setTranslate(cx, 0f)
        cachedShader?.setLocalMatrix(shaderMatrix)

        val save = canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(rect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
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
