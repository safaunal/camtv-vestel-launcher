package tr.vestel.glasslauncher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Multi-layer Liquid Glass drawable (v2.1):
 * - Clips ALL internal layers (wash, focus tint, top specular sheen) strictly to the exact
 *   outer rounded-rect path so there is NEVER a double/mismatched corner arc on pills or cards.
 * - Unmistakable high-contrast 10-foot focus ring (crisp thick white rim + bright outer halo)
 *   so TV users always know instantly where focus is from across the room.
 */
class LiquidGlassDrawable(
    private val cornerRadiusPx: Float,
    private val shadowPadPx: Float = 0f,
    private var accentColor: Int = GlassTheme.ACCENT_AZURE,
    private var focused: Boolean = false,
    private var strongGlass: Boolean = false,
    private var darkMode: Boolean = false,
    private var cornerWash: Boolean = false,
    private var opacityScale: Float = 1.0f,
    private val drawFocusRing: Boolean = true
) : Drawable() {

    private val rect = RectF()
    private val innerRect = RectF()
    private val shadowRect = RectF()
    private val sheenRect = RectF()
    private val clipPath = Path()

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val washPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val focusRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private var lastW = -1
    private var lastH = -1
    private var lastFocused = false
    private var lastAccent = 0
    private var lastDark = false
    private var lastOpacityScale = 1.0f

    private fun sa(base: Float): Float = (base * opacityScale).coerceIn(0.10f, 0.98f)

    fun setFocusedState(isFocused: Boolean) {
        if (focused != isFocused) {
            focused = isFocused
            invalidateSelf()
        }
    }

    fun setAccentColor(color: Int) {
        if (accentColor != color) {
            accentColor = color
            invalidateSelf()
        }
    }

    fun setDarkMode(isDark: Boolean) {
        if (darkMode != isDark) {
            darkMode = isDark
            invalidateSelf()
        }
    }

    fun setOpacityScale(scale: Float) {
        if (opacityScale != scale) {
            opacityScale = scale
            invalidateSelf()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return

        val pad = shadowPadPx
        rect.set(b.left + pad, b.top + pad * 0.7f, b.right - pad, b.bottom - pad * 1.1f)
        val w = rect.width().toInt()
        val h = rect.height().toInt()
        if (w <= 0 || h <= 0) return

        val r = cornerRadiusPx.coerceAtMost(minOf(rect.width(), rect.height()) * 0.5f)
        val stateChanged = (
            w != lastW || h != lastH ||
                focused != lastFocused ||
                accentColor != lastAccent ||
                darkMode != lastDark ||
                opacityScale != lastOpacityScale
            )

        // 1. Multi-pass feathered cinema drop shadow (smooth radial corner fade, zero sharp edges)
        if (pad > 0.5f) {
            val baseA = if (focused) (if (darkMode) 0.34f else 0.14f) else (if (darkMode) 0.18f else 0.08f)
            val baseColor = if (darkMode) 0xFF000000.toInt() else 0xFF18304D.toInt()
            val layers = 4
            for (i in layers downTo 1) {
                val frac = i.toFloat() / layers.toFloat()
                val spreadX = pad * (0.12f + 0.45f * frac)
                val spreadBottom = pad * (0.25f + 0.75f * frac)
                val spreadTop = pad * (0.08f + 0.22f * frac)
                val layerAlpha = baseA * (1f - frac * 0.72f) / layers.toFloat() * 1.85f
                shadowPaint.color = GlassTheme.withAlpha(baseColor, layerAlpha)
                shadowRect.set(
                    rect.left - spreadX,
                    rect.top + spreadTop,
                    rect.right + spreadX,
                    rect.bottom + spreadBottom
                )
                val sr = r + spreadX * 0.85f
                canvas.drawRoundRect(shadowRect, sr, sr, shadowPaint)
            }
        }

        val sheenH = rect.height() * 0.36f
        sheenRect.set(rect.left, rect.top, rect.right, rect.top + sheenH)

        if (stateChanged) {
            lastW = w
            lastH = h
            lastFocused = focused
            lastAccent = accentColor
            lastDark = darkMode
            lastOpacityScale = opacityScale

            if (darkMode) {
                // Architectural Obsidian Smoked Glass (calm, deep, non-AI)
                val topA = sa(when {
                    focused -> 0.22f
                    strongGlass -> 0.14f
                    else -> 0.10f
                })
                bodyPaint.shader = LinearGradient(
                    rect.left, rect.top, rect.right * 0.85f, rect.bottom,
                    intArrayOf(
                        GlassTheme.withAlpha(0xFFE6EEFF.toInt(), topA),
                        GlassTheme.withAlpha(0xFF141926.toInt(), sa(if (focused) 0.84f else if (strongGlass) 0.78f else 0.64f)),
                        GlassTheme.withAlpha(0xFF0B0E16.toInt(), sa(if (strongGlass) 0.88f else 0.72f))
                    ),
                    floatArrayOf(0f, 0.40f, 1f),
                    Shader.TileMode.CLAMP
                )
                if (cornerWash) {
                    val washR = maxOf(rect.width(), rect.height()) * 0.92f
                    val coreA = if (focused) 0.42f else 0.26f
                    val midA = if (focused) 0.18f else 0.10f
                    washPaint.shader = RadialGradient(
                        rect.right - rect.width() * 0.10f,
                        rect.bottom - rect.height() * 0.08f,
                        washR,
                        intArrayOf(
                            GlassTheme.withAlpha(accentColor, coreA),
                            GlassTheme.withAlpha(accentColor, midA),
                            GlassTheme.withAlpha(accentColor, 0f)
                        ),
                        floatArrayOf(0f, 0.46f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                tintPaint.shader = LinearGradient(
                    rect.left, rect.bottom, rect.right, rect.top,
                    intArrayOf(
                        GlassTheme.withAlpha(accentColor, if (cornerWash) 0.12f else 0.20f),
                        GlassTheme.withAlpha(accentColor, 0.04f),
                        GlassTheme.withAlpha(Color.WHITE, 0.05f)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                sheenPaint.shader = LinearGradient(
                    sheenRect.left, sheenRect.top, sheenRect.left, sheenRect.bottom,
                    GlassTheme.withAlpha(Color.WHITE, if (focused) 0.14f else 0.07f),
                    GlassTheme.withAlpha(Color.WHITE, 0.0f),
                    Shader.TileMode.CLAMP
                )
                borderPaint.shader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    intArrayOf(
                        0x33FFFFFF,
                        0x14FFFFFF,
                        GlassTheme.withAlpha(accentColor, if (cornerWash) 0.26f else 0.12f)
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
            } else {
                val topAlpha = sa(when {
                    focused -> 0.98f
                    strongGlass -> 0.82f
                    else -> 0.72f
                })
                val botAlpha = sa(when {
                    focused -> 0.84f
                    strongGlass -> 0.62f
                    else -> 0.52f
                })
                bodyPaint.shader = LinearGradient(
                    rect.left, rect.top, rect.right * 0.85f, rect.bottom,
                    intArrayOf(
                        GlassTheme.withAlpha(Color.WHITE, topAlpha),
                        GlassTheme.withAlpha(0xFFF6FAFF.toInt(), (topAlpha + botAlpha) * 0.49f),
                        GlassTheme.withAlpha(0xFFEDF4FC.toInt(), botAlpha)
                    ),
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP
                )
                if (cornerWash) {
                    val washR = maxOf(rect.width(), rect.height()) * 0.96f
                    val coreA = if (focused) 0.36f else 0.22f
                    val midA = if (focused) 0.16f else 0.09f
                    washPaint.shader = RadialGradient(
                        rect.right - rect.width() * 0.08f,
                        rect.bottom - rect.height() * 0.05f,
                        washR,
                        intArrayOf(
                            GlassTheme.withAlpha(accentColor, coreA),
                            GlassTheme.withAlpha(accentColor, midA),
                            GlassTheme.withAlpha(accentColor, 0f)
                        ),
                        floatArrayOf(0f, 0.48f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                tintPaint.shader = LinearGradient(
                    rect.left, rect.bottom, rect.right, rect.top,
                    intArrayOf(
                        GlassTheme.withAlpha(accentColor, if (cornerWash) 0.08f else 0.14f),
                        GlassTheme.withAlpha(accentColor, 0.02f),
                        GlassTheme.withAlpha(Color.WHITE, 0.0f)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                sheenPaint.shader = LinearGradient(
                    sheenRect.left, sheenRect.top, sheenRect.left, sheenRect.bottom,
                    GlassTheme.withAlpha(Color.WHITE, if (focused) 0.48f else 0.32f),
                    GlassTheme.withAlpha(Color.WHITE, 0.0f),
                    Shader.TileMode.CLAMP
                )
                borderPaint.shader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    intArrayOf(
                        0xDDFFFFFF.toInt(),
                        0x55FFFFFF,
                        GlassTheme.withAlpha(accentColor, if (cornerWash) 0.28f else 0.14f)
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        }

        // 2. Draw all interior fills using analytical rounded rect (no clipPath GPU artifacts)
        canvas.drawRoundRect(rect, r, r, bodyPaint)
        if (cornerWash) canvas.drawRoundRect(rect, r, r, washPaint)
        if (focused) canvas.drawRoundRect(rect, r, r, tintPaint)
        canvas.drawRoundRect(rect, r, r, sheenPaint)

        // 3. Hairline outer border (or crisp focus ring if not delegated to ElasticFocusOverlay)
        if (focused && drawFocusRing) {
            val ringW = 3.2f
            focusRingPaint.strokeWidth = ringW
            focusRingPaint.color = if (darkMode) 0xF2FFFFFF.toInt() else GlassTheme.ACCENT_AZURE
            innerRect.set(rect.left + ringW * 0.35f, rect.top + ringW * 0.35f, rect.right - ringW * 0.35f, rect.bottom - ringW * 0.35f)
            canvas.drawRoundRect(innerRect, (r - ringW * 0.35f).coerceAtLeast(1f), (r - ringW * 0.35f).coerceAtLeast(1f), focusRingPaint)
        } else {
            borderPaint.strokeWidth = 1.2f
            canvas.drawRoundRect(rect, r, r, borderPaint)
        }
    }

    override fun getOutline(outline: android.graphics.Outline) {
        val b = bounds
        if (b.isEmpty) return
        val pad = shadowPadPx
        val l = (b.left + pad).toInt()
        val t = (b.top + pad * 0.7f).toInt()
        val ri = (b.right - pad).toInt()
        val bo = (b.bottom - pad * 1.1f).toInt()
        if (ri > l && bo > t) {
            val r = cornerRadiusPx.coerceAtMost(minOf(ri - l, bo - t) * 0.5f)
            outline.setRoundRect(l, t, ri, bo, r)
        }
    }

    override fun setAlpha(alpha: Int) {
        bodyPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        bodyPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
