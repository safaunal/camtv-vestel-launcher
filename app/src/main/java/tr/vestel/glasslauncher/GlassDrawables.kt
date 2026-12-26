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
    private var opacityScale: Float = 1.0f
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

        // 1. Ambient shadow + unmistakable bright focus glow halo
        if (pad > 0.5f) {
            if (focused) {
                shadowPaint.color = GlassTheme.withAlpha(accentColor, if (darkMode) 0.52f else 0.34f)
                shadowRect.set(rect.left - pad * 0.65f, rect.top - pad * 0.25f, rect.right + pad * 0.65f, rect.bottom + pad * 0.80f)
                canvas.drawRoundRect(shadowRect, r + pad * 0.45f, r + pad * 0.45f, shadowPaint)

                shadowPaint.color = if (darkMode) 0x66FFFFFF else 0x330A84FF
                shadowRect.set(rect.left - pad * 0.22f, rect.top - pad * 0.12f, rect.right + pad * 0.22f, rect.bottom + pad * 0.22f)
                canvas.drawRoundRect(shadowRect, r + pad * 0.2f, r + pad * 0.2f, shadowPaint)
            } else {
                shadowPaint.color = if (darkMode) 0x42000000 else 0x1418304D
                shadowRect.set(rect.left, rect.top + pad * 0.28f, rect.right, rect.bottom + pad * 0.45f)
                canvas.drawRoundRect(shadowRect, r + pad * 0.1f, r + pad * 0.1f, shadowPaint)
            }
        }

        val sheenH = rect.height() * 0.42f
        sheenRect.set(rect.left, rect.top, rect.right, rect.top + sheenH)

        if (stateChanged) {
            lastW = w
            lastH = h
            lastFocused = focused
            lastAccent = accentColor
            lastDark = darkMode
            lastOpacityScale = opacityScale

            if (darkMode) {
                val topA = sa(when {
                    focused -> 0.34f
                    strongGlass -> 0.22f
                    else -> 0.15f
                })
                bodyPaint.shader = LinearGradient(
                    rect.left, rect.top, rect.right * 0.85f, rect.bottom,
                    intArrayOf(
                        GlassTheme.withAlpha(0xFFEAF2FF.toInt(), topA),
                        GlassTheme.withAlpha(0xFF1D2A42.toInt(), sa(if (focused) 0.80f else if (strongGlass) 0.78f else 0.58f)),
                        GlassTheme.withAlpha(0xFF0E1626.toInt(), sa(if (strongGlass) 0.86f else 0.64f))
                    ),
                    floatArrayOf(0f, 0.44f, 1f),
                    Shader.TileMode.CLAMP
                )
                if (cornerWash) {
                    val washR = maxOf(rect.width(), rect.height()) * 0.96f
                    val coreA = if (focused) 0.78f else 0.56f
                    val midA = if (focused) 0.36f else 0.22f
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
                        GlassTheme.withAlpha(accentColor, if (cornerWash) 0.18f else 0.32f),
                        GlassTheme.withAlpha(accentColor, 0.06f),
                        GlassTheme.withAlpha(Color.WHITE, 0.06f)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                sheenPaint.shader = LinearGradient(
                    sheenRect.left, sheenRect.top, sheenRect.left, sheenRect.bottom,
                    GlassTheme.withAlpha(Color.WHITE, if (focused) 0.24f else 0.12f),
                    GlassTheme.withAlpha(Color.WHITE, 0.0f),
                    Shader.TileMode.CLAMP
                )
                borderPaint.shader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    intArrayOf(
                        0x55FFFFFF,
                        0x1EFFFFFF,
                        GlassTheme.withAlpha(accentColor, if (cornerWash) 0.42f else 0.18f)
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
                    val coreA = if (focused) 0.52f else 0.36f
                    val midA = if (focused) 0.24f else 0.14f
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
                        GlassTheme.withAlpha(accentColor, if (cornerWash) 0.10f else 0.18f),
                        GlassTheme.withAlpha(accentColor, 0.03f),
                        GlassTheme.withAlpha(Color.WHITE, 0.0f)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                sheenPaint.shader = LinearGradient(
                    sheenRect.left, sheenRect.top, sheenRect.left, sheenRect.bottom,
                    GlassTheme.withAlpha(Color.WHITE, if (focused) 0.52f else 0.36f),
                    GlassTheme.withAlpha(Color.WHITE, 0.0f),
                    Shader.TileMode.CLAMP
                )
                borderPaint.shader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    intArrayOf(
                        0xEEFFFFFF.toInt(),
                        0x66FFFFFF,
                        GlassTheme.withAlpha(accentColor, if (cornerWash) 0.35f else 0.18f)
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        }

        // 2. Clip ALL interior fills strictly to outer rounded rect (ZERO radius mismatch!)
        val save = canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW)
        canvas.clipPath(clipPath)

        canvas.drawRect(rect, bodyPaint)
        if (cornerWash) canvas.drawRect(rect, washPaint)
        if (focused) canvas.drawRect(rect, tintPaint)
        canvas.drawRect(sheenRect, sheenPaint)

        canvas.restoreToCount(save)

        // 3. Outer border — unmistakable crisp thick focus ring when focused!
        if (focused) {
            // Subtle accent inner ring + bold bright white outer ring
            val ringW = 4.2f
            focusRingPaint.strokeWidth = ringW
            focusRingPaint.color = if (darkMode) Color.WHITE else GlassTheme.ACCENT_AZURE
            innerRect.set(rect.left + ringW * 0.35f, rect.top + ringW * 0.35f, rect.right - ringW * 0.35f, rect.bottom - ringW * 0.35f)
            canvas.drawRoundRect(innerRect, (r - ringW * 0.35f).coerceAtLeast(1f), (r - ringW * 0.35f).coerceAtLeast(1f), focusRingPaint)
        } else {
            borderPaint.strokeWidth = 1.5f
            canvas.drawRoundRect(rect, r, r, borderPaint)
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
