package cn.suiji.ledger

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlin.random.Random

@Composable
fun Brand(large: Boolean = false) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s8),
    ) {
        Image(painterResource(R.drawable.mark), null, Modifier.size(if (large) 40.dp else 32.dp))
        Text(
            "随记",
            style = if (large) fonts.headlineMedium else fonts.headlineSmall,
            color = palette.onBackground,
        )
    }
}

object Hero {
    val base = Color(0xff054d41)
    val sky = Color(0xff19816b)
    val ink = Color.White
    val soft = Color(0xffccede2)
    val accent = Color(0xffedffa9)
}

// The scene is decorative. Coordinates below are in a 400 × 220 illustration viewBox.
@Composable
fun Landscape(modifier: Modifier, onCard: Boolean = false, wideText: Boolean = false) {
    val paper = palette.background
    val night = paper.luminance() < .5f
    val dim = night || onCard
    Canvas(modifier) {
        val sky =
            when {
                onCard -> Hero.sky
                dim -> Color(0xff17483f)
                else -> Color(0xffc4e8dd)
            }
        val mist =
            when {
                onCard -> Color(0xff69b295)
                dim -> Color(0xff326b5c)
                else -> Color(0xfffff9dc)
            }
        val bottom = if (onCard) Hero.base else paper
        drawRect(Brush.verticalGradient(listOf(sky, mist, bottom)))
        scale(size.width / 400f, size.height / 220f, Offset.Zero) {
            val sun = Offset(if (onCard) 324f else 288f, if (onCard) 68f else 92f)
            val gold = if (dim) Color(0xfff8e7a5) else Color(0xffffd487)
            scale(1f, (size.width / 400f) / (size.height / 220f), pivot = sun) {
                drawCircle(gold.copy(.12f), 48f, sun)
                drawCircle(gold.copy(.22f), 36f, sun)
                drawCircle(
                    Brush.verticalGradient(listOf(gold, Color(0xfffff2c4)), sun.y - 24, sun.y + 24),
                    24f,
                    sun,
                )
            }
            val bird = if (dim) Hero.soft else Color(0xff26635a)
            listOf(0f to 0f, -22f to 8f, 14f to 14f).forEachIndexed { index, (dx, dy) ->
                val x = sun.x - 56 + dx
                val y = sun.y - 24 + dy
                val w = if (index == 0) 7f else 4f
                drawPath(
                    Path().apply {
                        moveTo(x - w, y)
                        quadraticTo(x - 1, y, x, y + 3)
                        quadraticTo(x + 1, y - 1, x + w, y - 2)
                    },
                    bird,
                    style = Stroke(1.4f, cap = StrokeCap.Round),
                )
            }
            val distant = if (dim) Color(0xff72ac92) else Color(0xffa7d8c4)
            val middle = if (dim) Color(0xff378c77) else Color(0xff64b199)
            val near = if (dim) Color(0xff156554) else Color(0xff258375)
            val pine = if (dim) Color(0xff074a41) else Color(0xff0a6054)
            drawPath(
                Path().apply {
                    moveTo(0f, 103f)
                    cubicTo(80f, 66f, 98f, 144f, 188f, 106f)
                    cubicTo(243f, 82f, 264f, 146f, 339f, 103f)
                    quadraticTo(378f, 82f, 400f, 84f)
                    lineTo(400f, 168f)
                    lineTo(0f, 168f)
                    close()
                },
                Brush.verticalGradient(listOf(distant, mist), 96f, 160f),
            )
            drawPath(
                Path().apply {
                    moveTo(0f, 85f)
                    cubicTo(56f, 80f, 106f, 150f, 211f, 144f)
                    cubicTo(261f, 142f, 263f, 117f, 329f, 112f)
                    quadraticTo(358f, 110f, 400f, 92f)
                    lineTo(400f, 158f)
                    lineTo(0f, 158f)
                    close()
                },
                Brush.verticalGradient(listOf(middle, distant), 96f, 160f),
            )
            drawPath(
                Path().apply {
                    moveTo(0f, 113f)
                    cubicTo(84f, 122f, 106f, 150f, 210f, 158f)
                    lineTo(0f, 158f)
                    close()
                    moveTo(400f, 106f)
                    cubicTo(349f, 141f, 320f, 126f, 250f, 154f)
                    lineTo(400f, 154f)
                    close()
                },
                near,
            )
            drawRect(
                Brush.verticalGradient(listOf(distant, bottom), 158f, 218f),
                Offset(0f, 158f),
                androidx.compose.ui.geometry.Size(400f, 62f),
            )
            val random = Random(12)
            repeat(48) {
                val x = 12f + random.nextFloat() * 380f
                val y = 160f + random.nextFloat() * 44f
                drawLine(
                    mist.copy(.55f),
                    Offset(x, y),
                    Offset(x + random.nextFloat() * 28f, y),
                    1f,
                    StrokeCap.Round,
                )
            }
            // Two wooded shores, leaving the centre open for the lake.
            for (side in 0..1) {
                val end = if (side == 0) 156 else 120
                fun shore(x: Int) = if (side == 0) x.toFloat() else 400f - x
                fun level(x: Int) = 174f - (end - x) * (end - x) * .0016f - side * 10
                val colour = if (side == 0) pine else near
                drawPath(
                    Path().apply {
                        moveTo(shore(0), level(end))
                        for (x in 0..end) lineTo(shore(x), level(x))
                        close()
                    },
                    colour,
                )
                for (x in 0 until end step 3) {
                    val h = (end - x) * (.04f + random.nextFloat() * .23f)
                    tree(shore(x), level(x) + 1, h, colour)
                }
            }
            drawRect(
                Brush.verticalGradient(listOf(bottom.copy(0f), bottom), 168f, 220f),
                size = androidx.compose.ui.geometry.Size(400f, 220f),
            )
        }
        if (onCard) {
            drawRect(
                Brush.horizontalGradient(
                    0f to bottom,
                    .72f to bottom.copy(.82f),
                    .84f to bottom.copy(if (wideText) .82f else .04f),
                )
            )
            drawRect(
                Brush.verticalGradient(
                    0f to bottom.copy(.04f),
                    .52f to bottom.copy(.2f),
                    1f to bottom,
                )
            )
        }
    }
}

private fun DrawScope.tree(x: Float, base: Float, h: Float, color: Color) {
    drawPath(
        Path().apply {
            moveTo(x, base - h)
            for (step in 1..3) {
                lineTo(x + h * .056f * step, base - h * (3 - step) * .28f)
                lineTo(x + h * .022f * step, base - h * (3 - step) * .28f)
            }
            for (step in 3 downTo 1) {
                lineTo(x - h * .056f * step, base - h * (3 - step) * .28f)
                lineTo(x - h * .022f * (step - 1), base - h * (4 - step) * .28f)
            }
            close()
        },
        color,
    )
}
