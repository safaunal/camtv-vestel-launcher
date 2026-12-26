package tr.vestel.glasslauncher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Multi-layer Liquid Glass drawable supporting Light Frosted & Dark Smoked modes
 * plus Option C enhanced corner color-wash (accent color bleeding softly from bottom-right
 * into the frosted glass body) at 60fps on Android 11 (API 30).
 */
class LiquidGlassDrawable(
    private val cornerRadiusPx: Float,
    private val shadowPadPx: Float = 0f,
    private var accentColor: Int = GlassTheme.ACCENT_AZURE,
    private var focused: Boolean = false,
    private var strongGlass: Boolean = false,
    private var darkMode: Boolean = false,
    private var cornerWash: Boolean = false
) : Drawable() {

    private val rect = RectF()
    private val innerRect = RectF()
    private val shadowRect = RectF()
    private val sheenRect = RectF()

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val washPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private var lastW = -1
    private var lastH = -1
    private var lastFocused = false
    private var lastAccent = 0
    private var lastDark = false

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
                darkMode != lastDark
            )

        // 1. Ambient shadow + focus halo
        if (pad > 0.5f) {
            if (focused) {
                shadowPaint.color = GlassTheme.withAlpha(accentColor, if (darkMode) 0.36f else 0.24f)
                shadowRect.set(rect.left - pad * 0.45f, rect.top + pad * 0.1f, rect.right + pad * 0.45f, rect.bottom + pad * 0.72f)
                canvas.drawRoundRect(shadowRect, r + pad * 0.35f, r + pad * 0.35f, shadowPaint)

                shadowPaint.color = if (darkMode) 0x55000000 else 0x1F18304D
                shadowRect.set(rect.left - pad * 0.12f, rect.top + pad * 0.35f, rect.right + pad * 0.12f, rect.bottom + pad * 0.65f)
                canvas.drawRoundRect(shadowRect, r + pad * 0.15f, r + pad * 0.15f, shadowPaint)
            } else {
                shadowPaint.color = if (darkMode) 0x42000000 else 0x1418304D
                shadowRect.set(rect.left, rect.top + pad * 0.28f, rect.right, rect.bottom + pad * 0.45f)
                canvas.drawRoundRect(shadowRect, r + pad * 0.1f, r + pad * 0.1f, shadowPaint)
            }
        }

        val sheenH = rect.height() * 0.42f
        sheenRect.set(rect.left + 2f, rect.top + 2f, rect.right - 2f, rect.top + sheenH)
        val inset = 2.0f
        innerRect.set(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)

        if (stateChanged) {
            lastW = w
            lastH = h
            lastFocused = focused
            lastAccent = accentColor
            lastDark = darkMode

            if (darkMode) {
                val topA = when {
                    focused -> 0.24f
                    strongGlass -> 0.22f
                    else -> 0.15f
                }
                val botA = when {
                    focused -> 0.14f
                    strongGlass -> 0.12f
                    else -> 0.08f
                }
                bodyPaint.shader = LinearGradient(
                    rect.left, rect.top, rect.right * 0.85f, rect.bottom,
                    intArrayOf(
                        GlassTheme.withAlpha(0xFFE6F0FF.toInt(), topA),
                        GlassTheme.withAlpha(0xFF1A2438.toInt(), if (focused) 0.72f else if (strongGlass) 0.78f else 0.58f),
                        GlassTheme.withAlpha(0xFF0E1524.toInt(), if (strongGlass) 0.84f else 0.64f - (botA * 0.2f))
                    ),
                    floatArrayOf(0f, 0.44f, 1f),
                    Shader.TileMode.CLAMP
                )
                if (cornerWash) {
                    val washR = maxOf(rect.width(), rect.height()) * 0.96f
                    val coreA = if (focused) 0.74f else 0.56f
                    val midA = if (focused) 0.34f else 0.22f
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
                        GlassTheme.withAlpha(accentColor, if (cornerWash) 0.14f else 0.28f),
                        GlassTheme.withAlpha(accentColor, 0.04f),
                        GlassTheme.withAlpha(Color.WHITE, 0.02f)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                sheenPaint.shader = LinearGradient(
                    sheenRect.left, sheenRect.top, sheenRect.left, sheenRect.bottom,
                    GlassTheme.withAlpha(Color.WHITE, if (focused) 0.22f else 0.13f),
                    GlassTheme.withAlpha(Color.WHITE, 0.0f),
                    Shader.TileMode.CLAMP
                )
                innerRimPaint.shader = LinearGradient(
                    innerRect.left, innerRect.top, innerRect.right, innerRect.bottom,
                    intArrayOf(
                        GlassTheme.withAlpha(Color.WHITE, if (focused) 0.42f else 0.22f),
                        GlassTheme.withAlpha(Color.WHITE, 0.04f),
                        GlassTheme.withAlpha(accentColor, if (focused) 0.45f else 0.22f)
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
                borderPaint.shader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    if (focused) {
                        intArrayOf(
                            0xEEFFFFFF.toInt(),
                            GlassTheme.withAlpha(accentColor, 0.85f),
                            0xBBFFFFFF.toInt()
                        )
                    } else {
                        intArrayOf(
                            0x52FFFFFF,
                            0x1EFFFFFF,
                            GlassTheme.withAlpha(accentColor, if (cornerWash) 0.42f else 0.18f)
                        )
                    },
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
            } else {
                val topAlpha = when {
                    focused -> 0.92f
                    strongGlass -> 0.82f
                    else -> 0.72f
                }
                val botAlpha = when {
                    focused -> 0.72f
                    strongGlass -> 0.62f
                    else -> 0.52f
                }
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
                    val coreA = if (focused) 0.48f else 0.36f
                    val midA = if (focused) 0.22f else 0.14f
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
                        GlassTheme.withAlpha(accentColor, if (cornerWash) 0.08f else 0.15f),
                        GlassTheme.withAlpha(accentColor, 0.02f),
                        GlassTheme.withAlpha(Color.WHITE, 0.0f)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                sheenPaint.shader = LinearGradient(
                    sheenRect.left, sheenRect.top, sheenRect.left, sheenRect.bottom,
                    GlassTheme.withAlpha(Color.WHITE, if (focused) 0.58f else 0.40f),
                    GlassTheme.withAlpha(Color.WHITE, 0.0f),
                    Shader.TileMode.CLAMP
                )
                innerRimPaint.shader = LinearGradient(
                    innerRect.left, innerRect.top, innerRect.right, innerRect.bottom,
                    intArrayOf(
                        GlassTheme.withAlpha(Color.WHITE, if (focused) 0.92f else 0.58f),
                        GlassTheme.withAlpha(Color.WHITE, 0.08f),
                        GlassTheme.withAlpha(accentColor, if (focused) 0.32f else 0.16f)
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
                borderPaint.shader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    if (focused) {
                        intArrayOf(
                            Color.WHITE,
                            GlassTheme.withAlpha(accentColor, 0.72f),
                            Color.WHITE
                        )
                    } else {
                        intArrayOf(
                            0xEEFFFFFF.toInt(),
                            0x66FFFFFF,
                            GlassTheme.withAlpha(accentColor, if (cornerWash) 0.35f else 0.18f)
                        )
                    },
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        }

        canvas.drawRoundRect(rect, r, r, bodyPaint)
        if (cornerWash) canvas.drawRoundRect(rect, r, r, washPaint)
        if (focused) canvas.drawRoundRect(rect, r, r, tintPaint)
        canvas.drawRoundRect(sheenRect, (r - 2f).coerceAtLeast(1f), (r - 2f).coerceAtLeast(1f), sheenPaint)
        innerRimPaint.strokeWidth = 1.2f
        canvas.drawRoundRect(innerRect, (r - inset).coerceAtLeast(1f), (r - inset).coerceAtLeast(1f), innerRimPaint)
        borderPaint.strokeWidth = if (focused) 2.8f else 1.5f
        canvas.drawRoundRect(rect, r, r, borderPaint)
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
