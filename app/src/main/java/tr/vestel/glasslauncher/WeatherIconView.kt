package tr.vestel.glasslauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/**
 * Crisp custom Canvas weather glyph view matching Open-Meteo WMO weather codes.
 */
class WeatherIconView(context: Context) : View(context) {

    private var weatherCode: Int = 2
    private var isDay: Boolean = true
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    fun setCondition(code: Int, day: Boolean) {
        weatherCode = code
        isDay = day
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = minOf(w, h)
        val cx = w * 0.5f
        val cy = h * 0.5f

        when (weatherCode) {
            0 -> if (isDay) drawSun(canvas, cx, cy, s * 0.24f, s * 0.40f) else drawMoon(canvas, cx, cy, s * 0.28f)
            1, 2 -> {
                if (isDay) drawSun(canvas, cx + s * 0.14f, cy - s * 0.12f, s * 0.16f, s * 0.28f)
                else drawMoon(canvas, cx + s * 0.15f, cy - s * 0.14f, s * 0.18f)
                drawCloud(canvas, cx - s * 0.04f, cy + s * 0.10f, s * 0.62f, false)
            }
            3 -> drawCloud(canvas, cx, cy + s * 0.05f, s * 0.72f, true)
            45, 48 -> {
                drawCloud(canvas, cx, cy - s * 0.04f, s * 0.64f, false)
                paint.style = Paint.Style.STROKE
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeWidth = s * 0.06f
                paint.color = 0xFF7B93B0.toInt()
                canvas.drawLine(cx - s * 0.28f, cy + s * 0.25f, cx + s * 0.28f, cy + s * 0.25f, paint)
                canvas.drawLine(cx - s * 0.20f, cy + s * 0.36f, cx + s * 0.22f, cy + s * 0.36f, paint)
                paint.style = Paint.Style.FILL
            }
            in 51..67, in 80..82 -> {
                drawCloud(canvas, cx, cy - s * 0.07f, s * 0.68f, true)
                drawRain(canvas, cx, cy + s * 0.18f, s)
            }
            in 71..77, 85, 86 -> {
                drawCloud(canvas, cx, cy - s * 0.07f, s * 0.68f, false)
                drawSnow(canvas, cx, cy + s * 0.22f, s)
            }
            in 95..99 -> {
                drawCloud(canvas, cx, cy - s * 0.08f, s * 0.70f, true)
                drawLightning(canvas, cx, cy + s * 0.10f, s)
            }
            else -> {
                drawSun(canvas, cx + s * 0.12f, cy - s * 0.12f, s * 0.15f, s * 0.26f)
                drawCloud(canvas, cx - s * 0.04f, cy + s * 0.10f, s * 0.62f, false)
            }
        }
    }

    private fun drawSun(canvas: Canvas, cx: Float, cy: Float, r: Float, rayOuter: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = r * 0.24f
        paint.color = 0xFFFFB020.toInt()
        for (i in 0 until 8) {
            val angle = i * Math.PI / 4.0
            val x1 = cx + (r * 1.28f * cos(angle)).toFloat()
            val y1 = cy + (r * 1.28f * sin(angle)).toFloat()
            val x2 = cx + (rayOuter * cos(angle)).toFloat()
            val y2 = cy + (rayOuter * sin(angle)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, paint)
        }
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            cx - r, cy - r, cx + r, cy + r,
            0xFFFFD84D.toInt(), 0xFFFF981A.toInt(), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, paint)
        paint.shader = null
    }

    private fun drawMoon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            cx - r, cy - r, cx + r, cy + r,
            0xFF7B9CFF.toInt(), 0xFF4F6BDB.toInt(), Shader.TileMode.CLAMP
        )
        val moonPath = Path()
        moonPath.addCircle(cx, cy, r, Path.Direction.CW)
        val cut = Path()
        cut.addCircle(cx + r * 0.42f, cy - r * 0.30f, r * 0.82f, Path.Direction.CW)
        moonPath.op(cut, Path.Op.DIFFERENCE)
        canvas.drawPath(moonPath, paint)
        paint.shader = null
    }

    private fun drawCloud(canvas: Canvas, cx: Float, cy: Float, widthPx: Float, darker: Boolean) {
        val h = widthPx * 0.44f
        val left = cx - widthPx * 0.5f
        val top = cy - h * 0.5f
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            cx, top - h * 0.4f, cx, top + h,
            if (darker) 0xFFE6EEF8.toInt() else Color.WHITE,
            if (darker) 0xFFAABCCF.toInt() else 0xFFD9E6F4.toInt(),
            Shader.TileMode.CLAMP
        )
        rect.set(left, top + h * 0.25f, left + widthPx, top + h)
        canvas.drawRoundRect(rect, h * 0.38f, h * 0.38f, paint)
        canvas.drawCircle(cx - widthPx * 0.14f, top + h * 0.28f, h * 0.44f, paint)
        canvas.drawCircle(cx + widthPx * 0.14f, top + h * 0.36f, h * 0.34f, paint)
        paint.shader = null
    }

    private fun drawRain(canvas: Canvas, cx: Float, yStart: Float, s: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = s * 0.055f
        paint.color = 0xFF0A84FF.toInt()
        val offsets = floatArrayOf(-0.20f, 0f, 0.20f)
        for (i in offsets.indices) {
            val ox = cx + s * offsets[i]
            val oy = yStart + if (i == 1) s * 0.05f else 0f
            canvas.drawLine(ox, oy, ox - s * 0.06f, oy + s * 0.17f, paint)
        }
        paint.style = Paint.Style.FILL
    }

    private fun drawSnow(canvas: Canvas, cx: Float, yStart: Float, s: Float) {
        paint.style = Paint.Style.FILL
        paint.color = 0xFF5FA8FF.toInt()
        canvas.drawCircle(cx - s * 0.18f, yStart + s * 0.04f, s * 0.048f, paint)
        canvas.drawCircle(cx, yStart + s * 0.12f, s * 0.052f, paint)
        canvas.drawCircle(cx + s * 0.18f, yStart + s * 0.04f, s * 0.048f, paint)
    }

    private fun drawLightning(canvas: Canvas, cx: Float, yStart: Float, s: Float) {
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFB020.toInt()
        path.reset()
        path.moveTo(cx + s * 0.04f, yStart)
        path.lineTo(cx - s * 0.10f, yStart + s * 0.18f)
        path.lineTo(cx + s * 0.01f, yStart + s * 0.18f)
        path.lineTo(cx - s * 0.05f, yStart + s * 0.34f)
        path.lineTo(cx + s * 0.12f, yStart + s * 0.13f)
        path.lineTo(cx + s * 0.01f, yStart + s * 0.13f)
        path.close()
        canvas.drawPath(path, paint)
    }
}
