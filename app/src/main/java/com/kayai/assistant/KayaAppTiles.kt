package com.kayai.assistant

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader

/**
 * Ported from the fun.inc Joyride AppTiles (MIT/Apache-2.0, Copyright 2026
 * Thomas Dimson and contributors / Fun Limited Liability Company):
 * print for both sides of the orbiting tiles, one transparent 4x2 texture.
 */
internal class KayaAppTiles private constructor() {
    private val print = Bitmap.createBitmap(SIZE * 4, SIZE * 2, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(print)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun ink(color: Int): Paint {
        paint.setColor(color)
        return paint
    }

    private fun polygon(color: Int, vararg points: Float) {
        val path = Path()
        path.moveTo(points[0], points[1])
        var i = 2
        while (i < points.size) {
            path.lineTo(points[i], points[i + 1])
            i += 2
        }
        path.close()
        canvas.drawPath(path, ink(color))
    }

    private fun draw(index: Int) {
        when (index) {
            0 -> { // Instagram
                paint.setShader(
                    RadialGradient(
                        30f, 94f, 87f,
                        intArrayOf(0xffffdf64.toInt(), 0xfffe6a20.toInt(), 0xffed0055.toInt(), 0xffbb19ae.toInt(), 0xff5c4cdb.toInt()),
                        floatArrayOf(0f, .29f, .54f, .8f, 1f), Shader.TileMode.CLAMP
                    )
                )
                canvas.drawRoundRect(14f, 14f, 86f, 86f, 19f, 19f, paint)
                paint.setShader(null)
                paint.setStyle(Paint.Style.STROKE)
                paint.setStrokeWidth(5f)
                canvas.drawRoundRect(25f, 25f, 75f, 75f, 15f, 15f, ink(WHITE))
                canvas.drawCircle(50f, 50f, 12f, paint)
                paint.setStyle(Paint.Style.FILL)
                canvas.drawCircle(65f, 35f, 3.4f, paint)
            }
            1 -> { // Chrome
                canvas.drawCircle(50f, 50f, 36f, ink(RED))
                canvas.drawArc(14f, 14f, 86f, 86f, -30f, 120f, true, ink(YELLOW))
                canvas.drawArc(14f, 14f, 86f, 86f, 90f, 120f, true, ink(GREEN))
                polygon(YELLOW, 50f, 31f, 80f, 31f, 66f, 60f, 50f, 50f)
                polygon(GREEN, 33f, 59f, 50f, 69f, 50f, 86f)
                canvas.drawCircle(50f, 50f, 18f, ink(WHITE))
                canvas.drawCircle(50f, 50f, 15f, ink(0xff1a73e8.toInt()))
            }
            2 -> { // Google Docs
                val page = Path()
                page.moveTo(28f, 13f)
                page.lineTo(57f, 13f)
                page.lineTo(78f, 34f)
                page.lineTo(78f, 81f)
                page.quadTo(78f, 87f, 72f, 87f)
                page.lineTo(28f, 87f)
                page.quadTo(22f, 87f, 22f, 81f)
                page.lineTo(22f, 19f)
                page.quadTo(22f, 13f, 28f, 13f)
                page.close()
                canvas.drawPath(page, ink(BLUE))
                polygon(0xff1967d2.toInt(), 57f, 13f, 78f, 34f, 57f, 34f)
                canvas.drawRect(34f, 45f, 66f, 49f, ink(WHITE))
                canvas.drawRect(34f, 55f, 66f, 59f, paint)
                canvas.drawRect(34f, 65f, 57f, 69f, paint)
            }
            3 -> { // WhatsApp
                canvas.drawCircle(50f, 49f, 35f, ink(0xff20c968.toInt()))
                polygon(0xff20c968.toInt(), 21f, 64f, 14f, 86f, 38f, 80f)
                val phone = Path()
                phone.moveTo(32f, 31f)
                phone.quadTo(36f, 27f, 41f, 31f)
                phone.lineTo(46f, 42f)
                phone.quadTo(46f, 44f, 41f, 48f)
                phone.quadTo(44f, 55f, 54f, 59f)
                phone.lineTo(59f, 53f)
                phone.quadTo(61f, 52f, 71f, 58f)
                phone.cubicTo(72f, 65f, 65f, 70f, 58f, 68f)
                phone.cubicTo(42f, 65f, 20f, 43f, 32f, 31f)
                canvas.drawPath(phone, ink(WHITE))
            }
            4 -> { // Gmail
                canvas.drawRoundRect(11f, 22f, 28f, 78f, 4f, 4f, ink(BLUE))
                canvas.drawRoundRect(72f, 22f, 89f, 78f, 4f, 4f, ink(GREEN))
                polygon(RED, 11f, 27f, 23f, 23f, 50f, 43f, 77f, 23f, 89f, 27f, 89f, 36f, 50f, 65f, 11f, 36f)
                polygon(0xffc5221f.toInt(), 11f, 36f, 11f, 26f, 15f, 22f, 22f, 22f, 28f, 27f, 28f, 49f)
                polygon(YELLOW, 72f, 49f, 72f, 27f, 78f, 22f, 85f, 22f, 89f, 26f, 89f, 36f)
            }
            5 -> { // Maps
                val pin = Path()
                pin.moveTo(50f, 89f)
                pin.cubicTo(48f, 89f, 43f, 76f, 39f, 71f)
                pin.cubicTo(31f, 60f, 21f, 51f, 21f, 39f)
                pin.cubicTo(21f, 1f, 79f, 1f, 79f, 39f)
                pin.cubicTo(79f, 51f, 69f, 60f, 61f, 71f)
                pin.cubicTo(57f, 76f, 52f, 89f, 50f, 89f)
                pin.addCircle(50f, 39f, 10f, Path.Direction.CW)
                pin.setFillType(Path.FillType.EVEN_ODD)
                canvas.clipPath(pin)
                canvas.drawColor(GREEN)
                polygon(BLUE, 10f, 45f, 43f, 4f, 67f, 4f, 20f, 68f)
                polygon(YELLOW, 15f, 78f, 75f, 0f, 90f, 0f, 28f, 80f)
                polygon(RED, 11f, 1f, 69f, 1f, 49f, 27f, 10f, 62f)
                polygon(0xff1a73e8.toInt(), 12f, 1f, 28f, 1f, 50f, 27f, 29f, 55f, 12f, 48f)
            }
            6 -> { // Tinder
                val flame = Path()
                flame.moveTo(43f, 12f)
                flame.cubicTo(65f, 19f, 82f, 39f, 82f, 56f)
                flame.cubicTo(82f, 75f, 68f, 87f, 50f, 87f)
                flame.cubicTo(31f, 87f, 18f, 74f, 18f, 57f)
                flame.cubicTo(18f, 47f, 22f, 37f, 30f, 31f)
                flame.quadTo(30f, 39f, 34f, 44f)
                flame.cubicTo(44f, 37f, 46f, 23f, 43f, 12f)
                flame.close()
                paint.setShader(LinearGradient(31f, 83f, 71f, 23f, 0xfffd267a.toInt(), 0xffff7854.toInt(), Shader.TileMode.CLAMP))
                canvas.drawPath(flame, paint)
                paint.setShader(null)
            }
            else -> { // YouTube
                canvas.drawRoundRect(13f, 24f, 87f, 76f, 13f, 13f, ink(0xffff0025.toInt()))
                polygon(WHITE, 43f, 38f, 64f, 50f, 43f, 62f)
            }
        }
    }

    companion object {
        private const val SIZE = 192
        private const val RED = 0xffea4335.toInt()
        private const val YELLOW = 0xfffbbc04.toInt()
        private const val GREEN = 0xff34a853.toInt()
        private const val BLUE = 0xff4285f4.toInt()
        private const val WHITE = 0xffffffff.toInt()

        fun atlas(): Bitmap {
            val tiles = KayaAppTiles()
            for (i in 0 until KayaAppOrbit.COUNT) {
                tiles.canvas.save()
                tiles.canvas.translate((i % 4 * SIZE).toFloat(), (i / 4 * SIZE).toFloat())
                tiles.canvas.scale(SIZE / 100f, SIZE / 100f)
                tiles.draw(i)
                tiles.canvas.restore()
            }
            return tiles.print
        }
    }
}
