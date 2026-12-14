package com.kauai.swellcompass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

object CompassBitmapRenderer {

    @Volatile
    private var cachedMapBitmap: Bitmap? = null

    private fun getMapBitmap(context: Context): Bitmap? {
        cachedMapBitmap?.let { if (!it.isRecycled) return it }
        val bmp = BitmapFactory.decodeResource(context.resources, R.drawable.kauai_usgs_centered)
        cachedMapBitmap = bmp
        return bmp
    }

    fun render(context: Context, frame: HourlyFrame, sizePx: Int = 420): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        val ringR = sizePx * 0.42f

        // 1. Deep ocean circular backdrop
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, ringR * 1.15f,
                intArrayOf(Color.parseColor("#08243E"), Color.parseColor("#020B18")),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, ringR * 1.08f, bgPaint)

        // 2. Clipped centered Kauai USGS map inside compass ring
        val mapBmp = getMapBitmap(context)
        if (mapBmp != null) {
            canvas.save()
            val clipPath = Path().apply { addCircle(cx, cy, ringR * 0.96f, Path.Direction.CW) }
            canvas.clipPath(clipPath)
            val mapHalf = ringR * 0.92f
            val dst = RectF(cx - mapHalf, cy - mapHalf, cx + mapHalf, cy + mapHalf)
            val mapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(mapBmp, null, dst, mapPaint)
            canvas.restore()
        }

        // 3. Outer compass ring & degree ticks
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#6094A3B8")
            strokeWidth = 2.5f
        }
        canvas.drawCircle(cx, cy, ringR, ringPaint)

        val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#90CBD5E1")
        }
        for (deg in 0 until 360 step 15) {
            val rad = Math.toRadians((deg - 90).toDouble())
            val isCardinal = deg % 90 == 0
            val inner = ringR - if (isCardinal) 10f else 5f
            tickPaint.strokeWidth = if (isCardinal) 2.6f else 1.3f
            canvas.drawLine(
                cx + (inner * cos(rad)).toFloat(),
                cy + (inner * sin(rad)).toFloat(),
                cx + (ringR * cos(rad)).toFloat(),
                cy + (ringR * sin(rad)).toFloat(),
                tickPaint
            )
        }

        // 4. Swell Wedges
        val innerR = ringR * 0.14f
        for (sw in frame.swells) {
            val isGround = sw.periodS >= 11
            val spreadDeg = if (isGround) 10.5f else 17.5f
            val outerR = min(ringR * 0.97f, max(ringR * 0.34f, ringR * (0.20f + (sw.heightFt.toFloat() / 14f) * 0.75f)))
            val fillHex = swellColorHex(sw.heightFt)
            val baseColor = Color.parseColor(fillHex)

            val wedgePath = buildWedgePath(cx, cy, innerR, outerR, sw.fromDeg.toFloat(), spreadDeg)

            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = baseColor
                alpha = if (isGround) 215 else 145
            }
            canvas.drawPath(wedgePath, fillPaint)

            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = Color.WHITE
                alpha = 220
                strokeWidth = if (isGround) 2.6f else 2.2f
                if (!isGround) {
                    pathEffect = DashPathEffect(floatArrayOf(8f, 5f), 0f)
                }
            }
            canvas.drawPath(wedgePath, strokePaint)

            // Compact size label at outer wedge area
            val labelR = max(ringR * 0.48f, outerR * 0.72f)
            val rad = Math.toRadians((sw.fromDeg - 90).toDouble())
            val lx = cx + (labelR * cos(rad)).toFloat()
            val ly = cy + (labelR * sin(rad)).toFloat()

            val pillRect = RectF(lx - 26f, ly - 14f, lx + 26f, ly + 14f)
            val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.argb(215, 4, 13, 23)
            }
            val pillBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = baseColor
                strokeWidth = 1.8f
            }
            canvas.drawRoundRect(pillRect, 7f, 7f, pillBg)
            canvas.drawRoundRect(pillRect, 7f, 7f, pillBorder)

            val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textSize = 12f
            }
            canvas.drawText("${sw.heightFt}ft", lx, ly - 1f, txtPaint)
            txtPaint.textSize = 10f
            txtPaint.color = baseColor
            canvas.drawText("${sw.periodS}s", lx, ly + 10f, txtPaint)
        }

        // 5. Wind Arrow on Outer Ring
        drawWindArrow(canvas, cx, cy, ringR, frame.windFromDeg.toFloat(), frame.windSpeedMph)

        // 6. Cardinal Letters (N, E, S, W)
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E2E8F0")
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = 16f
        }
        val labelOffset = ringR + 18f
        canvas.drawText("N", cx, cy - labelOffset + 6f, cardPaint)
        canvas.drawText("S", cx, cy + labelOffset + 6f, cardPaint)
        canvas.drawText("E", cx + labelOffset, cy + 6f, cardPaint)
        canvas.drawText("W", cx - labelOffset, cy + 6f, cardPaint)

        return bmp
    }

    private fun buildWedgePath(
        cx: Float,
        cy: Float,
        innerR: Float,
        outerR: Float,
        centerDeg: Float,
        halfSpreadDeg: Float
    ): Path {
        val startAngle = centerDeg - 90f - halfSpreadDeg
        val sweep = halfSpreadDeg * 2f
        val outerOval = RectF(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
        val innerOval = RectF(cx - innerR, cy - innerR, cx + innerR, cy + innerR)

        return Path().apply {
            arcTo(outerOval, startAngle, sweep, true)
            arcTo(innerOval, startAngle + sweep, -sweep, false)
            close()
        }
    }

    private fun drawWindArrow(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        ringR: Float,
        fromDeg: Float,
        speedMph: Int
    ) {
        val arrowColor = when {
            speedMph >= 25 -> Color.parseColor("#EF4444")
            speedMph >= 18 -> Color.parseColor("#F59E0B")
            speedMph >= 12 -> Color.parseColor("#22C55E")
            else -> Color.parseColor("#38BDF8")
        }
        canvas.save()
        canvas.rotate(fromDeg, cx, cy)
        val topY = cy - ringR - 10f
        val tipY = cy - ringR + 22f
        val path = Path().apply {
            moveTo(cx - 5f, topY)
            lineTo(cx + 5f, topY)
            lineTo(cx + 5f, tipY - 12f)
            lineTo(cx + 12f, tipY - 12f)
            lineTo(cx, tipY)
            lineTo(cx - 12f, tipY - 12f)
            lineTo(cx - 5f, tipY - 12f)
            close()
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = arrowColor
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#04101E")
            strokeWidth = 2.5f
        }
        canvas.drawPath(path, fill)
        canvas.drawPath(path, stroke)
        canvas.restore()
    }

    private fun swellColorHex(heightFt: Double): String {
        return when {
            heightFt >= 12.0 -> "#F43F5E"
            heightFt >= 8.0 -> "#F59E0B"
            heightFt >= 5.0 -> "#22C55E"
            heightFt >= 3.0 -> "#06B6D4"
            else -> "#38BDF8"
        }
    }
}
