package tr.vestel.glasslauncher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * CamTV v2.4.1 — Tall Anthracite & Monochromatic Film-Grain Platinum Volume HUD (78x376dp):
 * - Elongated 4.82:1 vertical capsule feels ultra-slim on TV while guaranteeing 100% coverage
 *   of Vestel's native VolumeDialogImpl.
 * - Multi-stop smoked anthracite-titanium diagonal gradient + pre-baked 128x128 tileable
 *   monochromatic film grain BitmapShader (zero per-frame allocation, 60fps).
 * - Recessed 5.5dp machined groove with luminous platinum-white vertical fill & tip aura.
 * - Custom SF Symbols / Bang & Olufsen minimalist vector speaker with dynamic 1/2/3 wave arcs.
 * - Embedded Urbanist SemiBold numeric readout at the bottom.
 * - Snaps opaque at 0ms on show and invokes onAutoHidden when dismissed so
 *   VolumeAccessibilityService detaches the overlay from WindowManager (0% idle GPU overhead).
 */
class VolumeHudView(context: Context) : View(context) {

    var onAutoHidden: (() -> Unit)? = null

    private var isDark: Boolean = true
    private var animatedProgress: Float = 0.45f
    private var targetProgress: Float = 0.45f
    private var displayPercent: Int = 45
    private var isMuted: Boolean = false

    private var barAnimator: ValueAnimator? = null
    private val smoothInterpolator = DecelerateInterpolator(2.2f)

    private val rect = RectF()
    private val shadowRect = RectF()
    private val sheenRect = RectF()
    private val trackRect = RectF()
    private val trackInnerRect = RectF()
    private val fillRect = RectF()
    private val glowRect = RectF()
    private val arcRect = RectF()
    private val speakerPath = Path()
    private val clipPath = Path()

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tipGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        letterSpacing = -0.02f
    }

    private var grainBitmap: Bitmap? = null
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

        textPaint.typeface = try {
            Typeface.createFromAsset(context.assets, "fonts/Urbanist-SemiBold.ttf")
        } catch (_: Throwable) {
            Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        // Pre-bake a 128x128 tileable monochromatic film-grain texture once (0% CPU during draw)
        val bmp = createMonochromeGrainBitmap(128)
        grainBitmap = bmp
        grainPaint.shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        grainPaint.isFilterBitmap = false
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

        // Instant 0ms opaque entrance so stock Vestel VolumeDialogImpl never flashes through
        removeCallbacks(autoHideRunnable)
        animate().cancel()
        if (visibility != VISIBLE || alpha < 1f || translationX != 0f) {
            translationX = 0f
            alpha = 1f
            visibility = VISIBLE
            scaleX = 0.96f
            scaleY = 0.985f
            animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(135L)
                .setInterpolator(smoothInterpolator)
                .start()
        }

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

        // 1. Deep floating ambient shadow
        shadowPaint.color = if (isDark) 0x8A000000.toInt() else 0x26121A26
        shadowRect.set(rect.left - 1.5f, rect.top + pad * 0.5f, rect.right + 1.5f, rect.bottom + pad * 0.85f)
        canvas.drawRoundRect(shadowRect, r, r, shadowPaint)

        // 2. Clipped smoked anthracite-titanium gradient + real film grain + top metallic sheen
        val save = canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW)
        canvas.clipPath(clipPath)

        canvas.drawRect(rect, bodyPaint)
        grainPaint.alpha = if (isDark) 30 else 18
        canvas.drawRect(rect, grainPaint)

        // Subtle brushed-metal top specular sheen
        sheenRect.set(rect.left, rect.top, rect.right, rect.top + rect.height() * 0.34f)
        canvas.drawRect(sheenRect, sheenPaint)

        canvas.restoreToCount(save)

        // 3. Subtle inner machined rim + hairline outer metallic border
        val innerInset = GlassTheme.dp(context, 1.3f)
        innerRimPaint.strokeWidth = GlassTheme.dp(context, 0.8f)
        innerRimPaint.color = if (isDark) 0x16FFFFFF else 0x55FFFFFF
        canvas.drawRoundRect(
            rect.left + innerInset,
            rect.top + innerInset,
            rect.right - innerInset,
            rect.bottom - innerInset,
            (r - innerInset).coerceAtLeast(0f),
            (r - innerInset).coerceAtLeast(0f),
            innerRimPaint
        )

        borderPaint.strokeWidth = GlassTheme.dp(context, 1.25f)
        canvas.drawRoundRect(rect, r, r, borderPaint)

        val cx = rect.centerX()

        // 4. Top premium minimalist vector speaker icon with dynamic 1/2/3 wave arcs
        val iconCy = rect.top + GlassTheme.dp(context, 30f)
        drawPremiumSpeakerIcon(canvas, cx, iconCy, GlassTheme.dp(context, 21f))

        // 5. Ultra-slim 5.5dp machined recessed groove + luminous platinum-white vertical line
        val trackW = GlassTheme.dp(context, 5.5f)
        val trackR = trackW * 0.5f
        val trackTop = rect.top + GlassTheme.dp(context, 54f)
        val trackBottom = rect.bottom - GlassTheme.dp(context, 52f)
        trackRect.set(cx - trackW * 0.5f, trackTop, cx + trackW * 0.5f, trackBottom)

        trackPaint.color = if (isDark) 0x6B07080B else 0x22101520
        canvas.drawRoundRect(trackRect, trackR, trackR, trackPaint)

        trackBorderPaint.strokeWidth = GlassTheme.dp(context, 0.75f)
        trackBorderPaint.color = if (isDark) 0x20FFFFFF else 0x1A000000
        trackInnerRect.set(trackRect.left, trackRect.top, trackRect.right, trackRect.bottom)
        canvas.drawRoundRect(trackInnerRect, trackR, trackR, trackBorderPaint)

        val fillH = (trackRect.height() * animatedProgress).coerceAtLeast(0f)
        if (fillH > 1f) {
            val topY = (trackBottom - fillH.coerceAtLeast(trackW)).coerceAtLeast(trackTop)
            fillRect.set(trackRect.left, topY, trackRect.right, trackBottom)

            // Soft platinum luminous aura along the active line
            val gPad = GlassTheme.dp(context, 4.2f)
            glowRect.set(
                fillRect.left - gPad,
                fillRect.top - gPad * 0.6f,
                fillRect.right + gPad,
                fillRect.bottom + gPad * 0.4f
            )
            glowPaint.color = if (isMuted) {
                0x36FF453A
            } else if (isDark) {
                0x2BE8EEF8
            } else {
                0x241E2430
            }
            canvas.drawRoundRect(glowRect, trackR + gPad, trackR + gPad, glowPaint)

            // Luminous platinum-white vertical gradient (or refined crimson if muted)
            fillPaint.shader = if (isMuted) {
                LinearGradient(
                    fillRect.left, trackBottom, fillRect.left, topY,
                    0xFFB52B24.toInt(),
                    0xFFFF453A.toInt(),
                    Shader.TileMode.CLAMP
                )
            } else if (isDark) {
                LinearGradient(
                    fillRect.left, trackBottom, fillRect.left, topY,
                    intArrayOf(0xFF8B94A4.toInt(), 0xFFD5DCE6.toInt(), 0xFFFFFFFF.toInt()),
                    floatArrayOf(0f, 0.58f, 1f),
                    Shader.TileMode.CLAMP
                )
            } else {
                LinearGradient(
                    fillRect.left, trackBottom, fillRect.left, topY,
                    intArrayOf(0xFF475060.toInt(), 0xFF232934.toInt(), 0xFF0E1117.toInt()),
                    floatArrayOf(0f, 0.6f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(fillRect, trackR, trackR, fillPaint)

            // Crisp luminous pearl halo at the active top tip
            if (isDark && !isMuted) {
                val tipR = GlassTheme.dp(context, 10.5f)
                tipGlowPaint.shader = RadialGradient(
                    cx,
                    topY + trackR,
                    tipR,
                    intArrayOf(0x52FFFFFF, 0x16DCE4F2, 0x00FFFFFF),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, topY + trackR, tipR, tipGlowPaint)
            }
        }

        // 6. Bottom crisp Urbanist SemiBold numeric volume readout
        textPaint.textSize = GlassTheme.dp(context, if (isMuted) 13.5f else 15.5f)
        textPaint.color = when {
            isMuted -> 0xFFFF453A.toInt()
            isDark -> 0xFFF2F5FA.toInt()
            else -> 0xFF141820.toInt()
        }
        val labelText = if (isMuted) "—" else "$displayPercent"
        canvas.drawText(labelText, cx, rect.bottom - GlassTheme.dp(context, 21f), textPaint)
    }

    private fun rebuildShaders() {
        if (isDark) {
            // 4-stop smoked anthracite-titanium diagonal gradient (opaque base so native HUD never bleeds)
            bodyPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(
                    0xFA292D36.toInt(),
                    0xFA1D2028.toInt(),
                    0xFC13151B.toInt(),
                    0xFC191D26.toInt()
                ),
                floatArrayOf(0f, 0.34f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            sheenPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left + rect.width() * 0.35f, rect.top + rect.height() * 0.34f,
                intArrayOf(0x28FFFFFF, 0x0DFFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
            borderPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0x66FFFFFF, 0x1EFFFFFF, 0x3DFFFFFF),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            // Brushed platinum-pearl light mode
            bodyPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(
                    0xFCFAFBFE.toInt(),
                    0xFAEDF0F5.toInt(),
                    0xF8DFE4EC.toInt(),
                    0xF8E6EAF2.toInt()
                ),
                floatArrayOf(0f, 0.35f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            sheenPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.top + rect.height() * 0.34f,
                intArrayOf(0x99FFFFFF.toInt(), 0x00FFFFFF),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            borderPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0xFFFFFFFF.toInt(), 0x80B8C2D2.toInt(), 0xE6FFFFFF.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    /**
     * Minimalist SF Symbols / Bang & Olufsen inspired vector acoustic speaker glyph:
     * - Sculpted rounded speaker cone (soft corner geometry, zero sharp edges)
     * - Dynamic 1 / 2 / 3 progressive acoustic wave arcs responding to volume level
     * - Clean diagonal mute slash in crimson when muted
     */
    private fun drawPremiumSpeakerIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val baseColor = when {
            isMuted -> 0xFFFF453A.toInt()
            isDark -> 0xFFF1F4F9.toInt()
            else -> 0xFF171B24.toInt()
        }

        // Shift speaker slightly left when waves are visible so the whole glyph sits optically centered
        val sx = cx - s * 0.16f
        val leftX = sx - s * 0.28f
        val neckX = sx - s * 0.10f
        val frontX = sx + s * 0.11f
        val halfBody = s * 0.145f
        val halfBell = s * 0.31f
        val cr = s * 0.065f

        speakerPath.reset()
        speakerPath.moveTo(leftX + cr, cy - halfBody)
        speakerPath.lineTo(neckX, cy - halfBody)
        speakerPath.lineTo(frontX - cr, cy - halfBell)
        speakerPath.quadTo(frontX, cy - halfBell - s * 0.015f, frontX, cy - halfBell + cr)
        speakerPath.lineTo(frontX, cy + halfBell - cr)
        speakerPath.quadTo(frontX, cy + halfBell + s * 0.015f, frontX - cr, cy + halfBell)
        speakerPath.lineTo(neckX, cy + halfBody)
        speakerPath.lineTo(leftX + cr, cy + halfBody)
        speakerPath.quadTo(leftX, cy + halfBody, leftX, cy + halfBody - cr)
        speakerPath.lineTo(leftX, cy - halfBody + cr)
        speakerPath.quadTo(leftX, cy - halfBody, leftX + cr, cy - halfBody)
        speakerPath.close()

        iconPaint.style = Paint.Style.FILL
        iconPaint.color = baseColor
        canvas.drawPath(speakerPath, iconPaint)

        iconPaint.style = Paint.Style.STROKE
        iconPaint.strokeWidth = (s * 0.085f).coerceAtLeast(1.8f)

        if (isMuted) {
            // Crisp minimalist diagonal mute slash across the speaker
            iconPaint.color = baseColor
            val slashPad = s * 0.34f
            canvas.drawLine(cx - slashPad, cy - slashPad, cx + slashPad, cy + slashPad, iconPaint)
        } else {
            // Wave 1 (low volume: > 1%)
            val w1Alpha = if (animatedProgress > 0.01f) 245 else 55
            iconPaint.color = Color.argb(w1Alpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
            val r1 = s * 0.17f
            arcRect.set(frontX - r1 * 0.42f, cy - r1, frontX + r1 * 1.15f, cy + r1)
            canvas.drawArc(arcRect, -42f, 84f, false, iconPaint)

            // Wave 2 (mid volume: > 34%)
            val w2Alpha = if (animatedProgress > 0.34f) 215 else 42
            iconPaint.color = Color.argb(w2Alpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
            val r2 = s * 0.29f
            arcRect.set(frontX - r2 * 0.40f, cy - r2, frontX + r2 * 1.18f, cy + r2)
            canvas.drawArc(arcRect, -44f, 88f, false, iconPaint)

            // Wave 3 (high volume: > 67%)
            val w3Alpha = if (animatedProgress > 0.67f) 180 else 32
            iconPaint.color = Color.argb(w3Alpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
            val r3 = s * 0.41f
            arcRect.set(frontX - r3 * 0.38f, cy - r3, frontX + r3 * 1.20f, cy + r3)
            canvas.drawArc(arcRect, -45f, 90f, false, iconPaint)
        }
    }

    private fun createMonochromeGrainBitmap(size: Int): Bitmap {
        val pixels = IntArray(size * size)
        var seed = 0x5A17C93B.toInt()
        for (i in pixels.indices) {
            // Fast deterministic xorshift32 PRNG for fine organic analog film grain
            seed = seed xor (seed shl 13)
            seed = seed xor (seed ushr 17)
            seed = seed xor (seed shl 5)
            val v = seed and 0xFF
            // Subtle monochromatic luminance variation (high-frequency fine grain)
            val lum = if (v > 128) 255 else 0
            val a = ((v * 23) ushr 8).coerceIn(4, 24)
            pixels[i] = Color.argb(a, lum, lum, lum)
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }
}
