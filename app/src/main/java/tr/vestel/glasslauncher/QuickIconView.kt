package tr.vestel.glasslauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/**
 * Crisp geometric Canvas icons for Quick Control Center, TV/HDMI inputs, and menus.
 * Zero dependency on missing font glyphs or external icon packs.
 */
class QuickIconView(
    context: Context,
    private var iconType: IconType = IconType.WIFI
) : View(context) {

    enum class IconType {
        WIFI,
        BLUETOOTH,
        VOLUME,
        MUTE,
        GRID,
        SETTINGS,
        TV,
        HDMI,
        STAR,
        LEFT,
        RIGHT,
        INFO,
        TRASH,
        REFRESH,
        PLUS,
        MINUS,
        SUN,
        MOON,
        HOME,
        MIC,
        EYE_OFF,
        CLOCK,
        SERIES
    }

    private var iconColor: Int = GlassTheme.INK_PRIMARY
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val rect = RectF()

    fun setIcon(type: IconType, color: Int = iconColor) {
        iconType = type
        iconColor = color
        invalidate()
    }

    fun setIconColor(color: Int) {
        iconColor = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = minOf(w, h)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val sw = (s * 0.085f).coerceAtLeast(2f)

        paint.color = iconColor
        paint.strokeWidth = sw
        paint.style = Paint.Style.STROKE

        when (iconType) {
            IconType.WIFI -> {
                val baseY = cy + s * 0.25f
                rect.set(cx - s * 0.36f, baseY - s * 0.52f, cx + s * 0.36f, baseY + s * 0.20f)
                canvas.drawArc(rect, 222f, 96f, false, paint)
                rect.set(cx - s * 0.22f, baseY - s * 0.34f, cx + s * 0.22f, baseY + s * 0.10f)
                canvas.drawArc(rect, 220f, 100f, false, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx, baseY - s * 0.02f, s * 0.068f, paint)
            }
            IconType.BLUETOOTH -> {
                path.reset()
                path.moveTo(cx - s * 0.18f, cy - s * 0.16f)
                path.lineTo(cx + s * 0.18f, cy + s * 0.17f)
                path.lineTo(cx, cy + s * 0.34f)
                path.lineTo(cx, cy - s * 0.34f)
                path.lineTo(cx + s * 0.18f, cy - s * 0.17f)
                path.lineTo(cx - s * 0.18f, cy + s * 0.16f)
                canvas.drawPath(path, paint)
            }
            IconType.VOLUME -> {
                drawSpeakerBody(canvas, cx - s * 0.08f, cy, s)
                rect.set(cx - s * 0.02f, cy - s * 0.18f, cx + s * 0.22f, cy + s * 0.18f)
                canvas.drawArc(rect, -48f, 96f, false, paint)
                rect.set(cx - s * 0.06f, cy - s * 0.30f, cx + s * 0.34f, cy + s * 0.30f)
                canvas.drawArc(rect, -46f, 92f, false, paint)
            }
            IconType.MUTE -> {
                drawSpeakerBody(canvas, cx - s * 0.10f, cy, s)
                canvas.drawLine(cx + s * 0.12f, cy - s * 0.12f, cx + s * 0.32f, cy + s * 0.12f, paint)
                canvas.drawLine(cx + s * 0.32f, cy - s * 0.12f, cx + s * 0.12f, cy + s * 0.12f, paint)
            }
            IconType.GRID -> {
                paint.style = Paint.Style.FILL
                val box = s * 0.24f
                val gap = s * 0.10f
                val cr = s * 0.06f
                val startX = cx - box - gap * 0.5f
                val startY = cy - box - gap * 0.5f
                for (r in 0..1) {
                    for (c in 0..1) {
                        val x = startX + c * (box + gap)
                        val y = startY + r * (box + gap)
                        rect.set(x, y, x + box, y + box)
                        canvas.drawRoundRect(rect, cr, cr, paint)
                    }
                }
            }
            IconType.SETTINGS -> {
                canvas.drawCircle(cx, cy, s * 0.17f, paint)
                paint.strokeWidth = sw * 1.15f
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4.0
                    val r1 = s * 0.22f
                    val r2 = s * 0.33f
                    canvas.drawLine(
                        cx + (r1 * kotlin.math.cos(a)).toFloat(),
                        cy + (r1 * kotlin.math.sin(a)).toFloat(),
                        cx + (r2 * kotlin.math.cos(a)).toFloat(),
                        cy + (r2 * kotlin.math.sin(a)).toFloat(),
                        paint
                    )
                }
            }
            IconType.TV -> {
                rect.set(cx - s * 0.34f, cy - s * 0.24f, cx + s * 0.34f, cy + s * 0.18f)
                canvas.drawRoundRect(rect, s * 0.08f, s * 0.08f, paint)
                canvas.drawLine(cx - s * 0.18f, cy + s * 0.29f, cx + s * 0.18f, cy + s * 0.29f, paint)
                canvas.drawLine(cx, cy + s * 0.18f, cx, cy + s * 0.29f, paint)
            }
            IconType.HDMI -> {
                path.reset()
                path.moveTo(cx - s * 0.32f, cy - s * 0.16f)
                path.lineTo(cx + s * 0.32f, cy - s * 0.16f)
                path.lineTo(cx + s * 0.32f, cy + s * 0.06f)
                path.lineTo(cx + s * 0.20f, cy + s * 0.18f)
                path.lineTo(cx - s * 0.20f, cy + s * 0.18f)
                path.lineTo(cx - s * 0.32f, cy + s * 0.06f)
                path.close()
                canvas.drawPath(path, paint)
                canvas.drawLine(cx - s * 0.15f, cy, cx + s * 0.15f, cy, paint)
            }
            IconType.STAR -> {
                paint.style = Paint.Style.FILL
                path.reset()
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) s * 0.33f else s * 0.15f
                    val a = -Math.PI / 2.0 + i * Math.PI / 5.0
                    val x = cx + (r * kotlin.math.cos(a)).toFloat()
                    val y = cy + (r * kotlin.math.sin(a)).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                canvas.drawPath(path, paint)
            }
            IconType.LEFT -> {
                path.reset()
                path.moveTo(cx + s * 0.12f, cy - s * 0.24f)
                path.lineTo(cx - s * 0.14f, cy)
                path.lineTo(cx + s * 0.12f, cy + s * 0.24f)
                canvas.drawPath(path, paint)
            }
            IconType.RIGHT -> {
                path.reset()
                path.moveTo(cx - s * 0.12f, cy - s * 0.24f)
                path.lineTo(cx + s * 0.14f, cy)
                path.lineTo(cx - s * 0.12f, cy + s * 0.24f)
                canvas.drawPath(path, paint)
            }
            IconType.INFO -> {
                canvas.drawCircle(cx, cy, s * 0.32f, paint)
                canvas.drawLine(cx, cy - s * 0.03f, cx, cy + s * 0.18f, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy - s * 0.16f, s * 0.045f, paint)
            }
            IconType.TRASH -> {
                canvas.drawLine(cx - s * 0.26f, cy - s * 0.16f, cx + s * 0.26f, cy - s * 0.16f, paint)
                canvas.drawLine(cx - s * 0.10f, cy - s * 0.27f, cx + s * 0.10f, cy - s * 0.27f, paint)
                rect.set(cx - s * 0.20f, cy - s * 0.16f, cx + s * 0.20f, cy + s * 0.28f)
                canvas.drawRoundRect(rect, s * 0.05f, s * 0.05f, paint)
            }
            IconType.REFRESH -> {
                rect.set(cx - s * 0.26f, cy - s * 0.26f, cx + s * 0.26f, cy + s * 0.26f)
                canvas.drawArc(rect, 25f, 290f, false, paint)
                path.reset()
                path.moveTo(cx + s * 0.10f, cy - s * 0.28f)
                path.lineTo(cx + s * 0.26f, cy - s * 0.20f)
                path.lineTo(cx + s * 0.18f, cy - s * 0.04f)
                canvas.drawPath(path, paint)
            }
            IconType.PLUS -> {
                canvas.drawLine(cx - s * 0.24f, cy, cx + s * 0.24f, cy, paint)
                canvas.drawLine(cx, cy - s * 0.24f, cx, cy + s * 0.24f, paint)
            }
            IconType.MINUS -> {
                canvas.drawLine(cx - s * 0.24f, cy, cx + s * 0.24f, cy, paint)
            }
            IconType.SUN -> {
                canvas.drawCircle(cx, cy, s * 0.16f, paint)
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4.0
                    val r1 = s * 0.25f
                    val r2 = s * 0.35f
                    canvas.drawLine(
                        cx + (r1 * kotlin.math.cos(a)).toFloat(),
                        cy + (r1 * kotlin.math.sin(a)).toFloat(),
                        cx + (r2 * kotlin.math.cos(a)).toFloat(),
                        cy + (r2 * kotlin.math.sin(a)).toFloat(),
                        paint
                    )
                }
            }
            IconType.MOON -> {
                paint.style = Paint.Style.FILL
                val moon = Path()
                moon.addCircle(cx - s * 0.02f, cy + s * 0.02f, s * 0.29f, Path.Direction.CW)
                val cut = Path()
                cut.addCircle(cx + s * 0.14f, cy - s * 0.10f, s * 0.24f, Path.Direction.CW)
                moon.op(cut, Path.Op.DIFFERENCE)
                canvas.drawPath(moon, paint)
                paint.style = Paint.Style.STROKE
            }
            IconType.HOME -> {
                paint.style = Paint.Style.FILL
                path.reset()
                path.moveTo(cx, cy - s * 0.32f)
                path.lineTo(cx + s * 0.34f, cy - s * 0.02f)
                path.lineTo(cx + s * 0.24f, cy - s * 0.02f)
                path.lineTo(cx + s * 0.24f, cy + s * 0.30f)
                path.lineTo(cx + s * 0.07f, cy + s * 0.30f)
                path.lineTo(cx + s * 0.07f, cy + s * 0.10f)
                path.lineTo(cx - s * 0.07f, cy + s * 0.10f)
                path.lineTo(cx - s * 0.07f, cy + s * 0.30f)
                path.lineTo(cx - s * 0.24f, cy + s * 0.30f)
                path.lineTo(cx - s * 0.24f, cy - s * 0.02f)
                path.lineTo(cx - s * 0.34f, cy - s * 0.02f)
                path.close()
                canvas.drawPath(path, paint)
                paint.style = Paint.Style.STROKE
            }
            IconType.MIC -> {
                // Microphone capsule
                rect.set(cx - s * 0.14f, cy - s * 0.34f, cx + s * 0.14f, cy + s * 0.06f)
                canvas.drawRoundRect(rect, s * 0.14f, s * 0.14f, paint)
                // Pickup U-arc
                rect.set(cx - s * 0.25f, cy - s * 0.14f, cx + s * 0.25f, cy + s * 0.18f)
                canvas.drawArc(rect, 0f, 180f, false, paint)
                // Stand + base
                canvas.drawLine(cx, cy + s * 0.18f, cx, cy + s * 0.32f, paint)
                canvas.drawLine(cx - s * 0.14f, cy + s * 0.32f, cx + s * 0.14f, cy + s * 0.32f, paint)
            }
            IconType.EYE_OFF -> {
                // Eye arc top & bottom
                rect.set(cx - s * 0.34f, cy - s * 0.20f, cx + s * 0.34f, cy + s * 0.20f)
                canvas.drawOval(rect, paint)
                canvas.drawCircle(cx, cy, s * 0.09f, paint)
                // Diagonal slash
                canvas.drawLine(cx - s * 0.30f, cy + s * 0.26f, cx + s * 0.30f, cy - s * 0.26f, paint)
            }
            IconType.CLOCK -> {
                canvas.drawCircle(cx, cy, s * 0.32f, paint)
                canvas.drawLine(cx, cy, cx, cy - s * 0.18f, paint)
                canvas.drawLine(cx, cy, cx + s * 0.15f, cy + s * 0.07f, paint)
            }
            IconType.SERIES -> {
                // Minimal architectural bookmark / series ribbon
                path.reset()
                path.moveTo(cx - s * 0.22f, cy - s * 0.32f)
                path.lineTo(cx + s * 0.22f, cy - s * 0.32f)
                path.lineTo(cx + s * 0.22f, cy + s * 0.32f)
                path.lineTo(cx, cy + s * 0.16f)
                path.lineTo(cx - s * 0.22f, cy + s * 0.32f)
                path.close()
                canvas.drawPath(path, paint)
            }
        }
    }

    private fun drawSpeakerBody(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        paint.style = Paint.Style.FILL
        path.reset()
        path.moveTo(cx - s * 0.22f, cy - s * 0.11f)
        path.lineTo(cx - s * 0.08f, cy - s * 0.11f)
        path.lineTo(cx + s * 0.08f, cy - s * 0.26f)
        path.lineTo(cx + s * 0.08f, cy + s * 0.26f)
        path.lineTo(cx - s * 0.08f, cy + s * 0.11f)
        path.lineTo(cx - s * 0.22f, cy + s * 0.11f)
        path.close()
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.STROKE
    }
}
