package com.panzane.iptv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

enum class Hair { SHORT, QUIFF, CURLS, NONE, SHAVED, CAP, LONG, BOB, BUN, AFRO, PONYTAIL, BRAIDS }

class Avatar(
    val description: String, val feminine: Boolean, val hair: Hair,
    val background: Color, val skin: Color, val hairColor: Color, val clothes: Color,
    val beard: Boolean = false, val moustache: Boolean = false, val glasses: Boolean = false, val earrings: Boolean = false,
)

private val PALE = Color(0xFFFFDCC2)
private val LIGHT = Color(0xFFF2C09B)
private val TAN = Color(0xFFD99A6C)
private val BROWN = Color(0xFFA66A43)
private val DARK = Color(0xFF6F4329)
private val INK = Color(0xFF2B211E)

/** Profiles keep the position of theirs: new ones go at the end. */
val AVATARS = listOf(
    Avatar("Homme brun aux cheveux courts", false, Hair.SHORT, Color(0xFF4FC3F7), LIGHT, Color(0xFF4A2E20), Color(0xFF1E4E79)),
    Avatar("Femme brune aux cheveux longs", true, Hair.LONG, Color(0xFFFFB74D), LIGHT, Color(0xFF3B2219), Color(0xFFB3364B)),
    Avatar("Homme blond à la mèche relevée", false, Hair.QUIFF, Color(0xFF81C784), PALE, Color(0xFFE0B04A), Color(0xFF7A4B2A)),
    Avatar("Femme rousse au carré", true, Hair.BOB, Color(0xFF4DB6AC), PALE, Color(0xFFC4532A), Color(0xFFF5F0E6)),
    Avatar("Homme aux cheveux bouclés et à lunettes", false, Hair.CURLS, Color(0xFFFFD54F), BROWN, Color(0xFF241815), Color(0xFF3F7D58), glasses = true),
    Avatar("Femme à la coupe afro", true, Hair.AFRO, Color(0xFFF48FB1), DARK, Color(0xFF1F1412), Color(0xFFFFC94D), earrings = true),
    Avatar("Homme chauve à la barbe rousse", false, Hair.NONE, Color(0xFF9FA8DA), LIGHT, Color(0xFFB5562B), Color(0xFF37474F), beard = true),
    Avatar("Femme au chignon et à lunettes", true, Hair.BUN, Color(0xFFCE93D8), TAN, Color(0xFF2A1B18), Color(0xFF2F6F73), glasses = true),
    Avatar("Homme moustachu aux cheveux ras", false, Hair.SHAVED, Color(0xFFFF8A65), DARK, Color(0xFF1C1311), Color(0xFFF5F0E6), moustache = true),
    Avatar("Femme blonde à la queue-de-cheval", true, Hair.PONYTAIL, Color(0xFF7986CB), PALE, Color(0xFFEBC25E), Color(0xFFE5677D)),
    Avatar("Homme barbu à casquette", false, Hair.CAP, Color(0xFFA1887F), TAN, Color(0xFF2E1D17), Color(0xFF455A64), beard = true),
    Avatar("Femme aux tresses", true, Hair.BRAIDS, Color(0xFFAED581), BROWN, Color(0xFF2B1A15), Color(0xFF6A4C93), earrings = true),
)

fun avatar(position: Int): Avatar = AVATARS.getOrElse(position) { AVATARS.first() }

/** Round picture, drawn in a square of 100 by 100. */
@Composable
fun AvatarImage(avatar: Avatar, modifier: Modifier = Modifier) {
    Canvas(modifier.aspectRatio(1f).clip(CircleShape).semantics { contentDescription = avatar.description }) {
        scale(size.width / 100f, Offset.Zero) { draw(avatar) }
    }
}

private fun DrawScope.disc(color: Color, x: Float, y: Float, radius: Float) = drawCircle(color, radius, Offset(x, y))
private fun DrawScope.box(color: Color, left: Float, top: Float, right: Float, bottom: Float, corner: Float) =
    drawRoundRect(color, Offset(left, top), Size(right - left, bottom - top), CornerRadius(corner))
private fun DrawScope.shape(color: Color, build: Path.() -> Unit) = drawPath(Path().apply(build), color)
private fun DrawScope.line(color: Color, width: Float, build: Path.() -> Unit) =
    drawPath(Path().apply(build), color, style = Stroke(width, cap = StrokeCap.Round))
private fun Color.darker(by: Float) = Color(red * (1 - by), green * (1 - by), blue * (1 - by), alpha)

private fun DrawScope.draw(a: Avatar) {
    drawRect(a.background, size = Size(100f, 100f))
    hairBehind(a)
    // Neck, with the shadow of the head, and shoulders
    shape(a.clothes) {
        moveTo(14f, 101f); cubicTo(15f, 84f, 28f, 78f, 41f, 76f); lineTo(59f, 76f); cubicTo(72f, 78f, 85f, 84f, 86f, 101f); close()
    }
    shape(a.skin.darker(0.14f)) {
        moveTo(42.5f, 60f); lineTo(57.5f, 60f); lineTo(57.5f, 75f); cubicTo(57f, 84f, 43f, 84f, 42.5f, 75f); close()
    }
    // Head
    disc(a.skin.darker(0.08f), 32.5f, 49f, 4f)
    disc(a.skin.darker(0.08f), 67.5f, 49f, 4f)
    shape(a.skin) {
        moveTo(33f, 42f)
        cubicTo(33f, 20f, 67f, 20f, 67f, 42f)
        cubicTo(67f, 58f, 61f, 69f, 50f, 69f)
        cubicTo(39f, 69f, 33f, 58f, 33f, 42f)
        close()
    }
    if (a.earrings) { disc(Color(0xFFFFD54F), 32f, 55.5f, 2.2f); disc(Color(0xFFFFD54F), 68f, 55.5f, 2.2f) }
    if (a.beard) shape(a.hairColor) {
        moveTo(33f, 47f)
        cubicTo(36f, 54f, 40f, 54.5f, 44f, 53.5f)
        cubicTo(48f, 52.5f, 52f, 52.5f, 56f, 53.5f)
        cubicTo(60f, 54.5f, 64f, 54f, 67f, 47f)
        cubicTo(68f, 62f, 61f, 73f, 50f, 73f)
        cubicTo(39f, 73f, 32f, 62f, 33f, 47f)
        close()
    }
    face(a)
    hairInFront(a)
    if (a.glasses) {
        val frame = Stroke(1.6f)
        drawCircle(INK, 6f, Offset(42.5f, 46.5f), style = frame)
        drawCircle(INK, 6f, Offset(57.5f, 46.5f), style = frame)
        line(INK, 1.6f) { moveTo(48.5f, 46f); quadraticTo(50f, 45f, 51.5f, 46f) }
        line(INK, 1.6f) { moveTo(36.5f, 46f); lineTo(33.5f, 45f) }
        line(INK, 1.6f) { moveTo(63.5f, 46f); lineTo(66.5f, 45f) }
    }
}

private fun DrawScope.face(a: Avatar) {
    disc(INK, 42.5f, 46.5f, 2.1f)
    disc(INK, 57.5f, 46.5f, 2.1f)
    disc(Color.White, 43.2f, 45.8f, 0.7f)
    disc(Color.White, 58.2f, 45.8f, 0.7f)
    val brow = if (a.feminine) 1.2f else 1.9f
    line(a.hairColor.darker(0.2f), brow) { moveTo(38.5f, 40.5f); quadraticTo(42.5f, 37.8f, 46f, 40f) }
    line(a.hairColor.darker(0.2f), brow) { moveTo(54f, 40f); quadraticTo(57.5f, 37.8f, 61.5f, 40.5f) }
    if (a.feminine) { // eyelashes, cheeks
        line(INK, 1.1f) { moveTo(40.8f, 45.4f); lineTo(38.6f, 43.9f) }
        line(INK, 1.1f) { moveTo(59.2f, 45.4f); lineTo(61.4f, 43.9f) }
        disc(Color(0xFFE5574F).copy(alpha = 0.22f), 38.5f, 53f, 3.2f)
        disc(Color(0xFFE5574F).copy(alpha = 0.22f), 61.5f, 53f, 3.2f)
    }
    line(a.skin.darker(0.25f), 1.4f) { moveTo(50f, 48f); quadraticTo(52.4f, 52.3f, 49.4f, 52.4f) }
    if (a.moustache) shape(a.hairColor) {
        moveTo(50f, 54.5f); cubicTo(54f, 52.5f, 59f, 55f, 60f, 59f); cubicTo(56f, 59.5f, 53f, 58.5f, 50f, 57.5f)
        cubicTo(47f, 58.5f, 44f, 59.5f, 40f, 59f); cubicTo(41f, 55f, 46f, 52.5f, 50f, 54.5f); close()
    }
    val y = if (a.moustache) 60.5f else 57.5f
    if (a.beard) shape(Color.White) { moveTo(44f, y); quadraticTo(50f, y + 0.8f, 56f, y); quadraticTo(50f, y + 9f, 44f, y); close() }
    else line(if (a.feminine) Color(0xFFB8323F) else a.skin.darker(0.5f), if (a.feminine) 2f else 1.6f) {
        moveTo(44.5f, y); quadraticTo(50f, y + 5f, 55.5f, y)
    }
}

private fun DrawScope.hairBehind(a: Avatar) {
    val c = a.hairColor
    val shade = c.darker(0.18f)
    when (a.hair) {
        Hair.LONG -> shape(shade) {
            moveTo(50f, 17f); cubicTo(24f, 17f, 26f, 42f, 26f, 56f); cubicTo(26f, 70f, 22f, 78f, 21f, 88f)
            lineTo(79f, 88f); cubicTo(78f, 78f, 74f, 70f, 74f, 56f); cubicTo(74f, 42f, 76f, 17f, 50f, 17f); close()
        }
        Hair.BOB -> shape(shade) {
            moveTo(50f, 17f); cubicTo(24f, 17f, 26f, 40f, 24.5f, 64f); quadraticTo(33f, 70f, 40f, 66f)
            lineTo(60f, 66f); quadraticTo(67f, 70f, 75.5f, 64f); cubicTo(74f, 40f, 76f, 17f, 50f, 17f); close()
        }
        Hair.BUN -> { disc(shade, 50f, 14.5f, 9.5f); disc(c, 50f, 13.5f, 7.5f) }
        Hair.AFRO -> {
            disc(shade, 50f, 38f, 28f)
            for ((x, y) in listOf(27f to 27f, 38f to 15f, 53f to 11f, 67f to 18f, 75f to 32f, 76f to 47f, 24f to 42f, 28f to 55f, 72f to 57f)) disc(shade, x, y, 9f)
        }
        Hair.PONYTAIL -> shape(shade) {
            moveTo(62f, 22f); cubicTo(82f, 14f, 90f, 34f, 82f, 50f); cubicTo(78f, 60f, 80f, 66f, 85f, 71f)
            cubicTo(70f, 72f, 66f, 58f, 70f, 46f); cubicTo(73f, 37f, 70f, 31f, 62f, 32f); close()
        }
        else -> Unit
    }
}

private fun DrawScope.hairInFront(a: Avatar) {
    val c = a.hairColor
    when (a.hair) {
        Hair.SHORT -> shape(c) {
            moveTo(31.5f, 45f); cubicTo(28f, 26f, 36f, 17f, 52f, 17.5f); cubicTo(68f, 18f, 72f, 28f, 68.5f, 45f)
            quadraticTo(66.5f, 40f, 66f, 35f); cubicTo(58f, 36f, 46f, 34f, 41f, 29f); quadraticTo(36f, 34f, 34f, 37f); quadraticTo(33.5f, 41f, 31.5f, 45f); close()
        }
        Hair.QUIFF -> shape(c) {
            moveTo(32f, 44f); cubicTo(29f, 34f, 30f, 28f, 34f, 24f); cubicTo(33f, 14f, 46f, 9f, 58f, 11f)
            cubicTo(70f, 12f, 73f, 22f, 69f, 27f); quadraticTo(71f, 35f, 68f, 44f); quadraticTo(66.5f, 38f, 65f, 33f)
            cubicTo(56f, 30f, 44f, 34f, 36f, 32f); quadraticTo(34f, 38f, 32f, 44f); close()
        }
        Hair.CURLS -> for ((x, y) in listOf(33f to 36f, 34f to 28f, 40f to 22f, 48f to 19f, 56f to 20f, 63f to 24f, 67f to 30f, 67f to 37f, 43f to 28f, 51f to 27f, 59f to 29f))
            disc(c, x, y, 6f)
        Hair.NONE -> line(Color.White.copy(alpha = 0.45f), 2.2f) { moveTo(40f, 31f); quadraticTo(44f, 27.5f, 49f, 27.5f) }
        Hair.SHAVED -> shape(c) {
            moveTo(32.5f, 43f); cubicTo(30f, 26f, 38f, 21f, 50f, 21f); cubicTo(62f, 21f, 70f, 26f, 67.5f, 43f)
            lineTo(65f, 34f); cubicTo(58f, 30.5f, 42f, 30.5f, 35f, 34f); close()
        }
        Hair.CAP -> {
            shape(c) { moveTo(32f, 46f); lineTo(32f, 34f); lineTo(36f, 34f); quadraticTo(35.5f, 41f, 32f, 46f); close() }
            shape(c) { moveTo(68f, 46f); lineTo(68f, 34f); lineTo(64f, 34f); quadraticTo(64.5f, 41f, 68f, 46f); close() }
            val cap = Color(0xFFD84343)
            shape(cap) { moveTo(30.5f, 35f); cubicTo(29f, 11f, 71f, 11f, 69.5f, 35f); close() }
            shape(cap.darker(0.25f)) { moveTo(30f, 35f); cubicTo(40f, 28.5f, 60f, 28.5f, 70f, 35f); cubicTo(74f, 38.5f, 70f, 39.5f, 66f, 38.5f); cubicTo(56f, 35f, 44f, 35f, 34f, 38.5f); cubicTo(30f, 39.5f, 26f, 38.5f, 30f, 35f); close() }
            disc(Color.White, 50f, 24.5f, 4f)
        }
        Hair.LONG -> { // parted in the middle
            shape(c) { moveTo(50f, 19f); cubicTo(28f, 17f, 26f, 36f, 27f, 60f); cubicTo(33f, 56f, 33f, 48f, 34.5f, 42f); cubicTo(40f, 40f, 48f, 32f, 50f, 25f); close() }
            shape(c) { moveTo(50f, 19f); cubicTo(72f, 17f, 74f, 36f, 73f, 60f); cubicTo(67f, 56f, 67f, 48f, 65.5f, 42f); cubicTo(60f, 40f, 52f, 32f, 50f, 25f); close() }
        }
        Hair.BOB -> shape(c) { // fringe
            moveTo(27f, 60f); cubicTo(25f, 34f, 28f, 18f, 50f, 18f); cubicTo(72f, 18f, 75f, 34f, 73f, 60f)
            cubicTo(67f, 56f, 67f, 46f, 66f, 37f); quadraticTo(50f, 33.5f, 34f, 37f); cubicTo(33f, 46f, 33f, 56f, 27f, 60f); close()
        }
        Hair.BUN -> shape(c) {
            moveTo(32f, 45f); cubicTo(28f, 27f, 38f, 19f, 50f, 19f); cubicTo(62f, 19f, 72f, 27f, 68f, 45f)
            cubicTo(67f, 35f, 60f, 29f, 50f, 28.5f); cubicTo(40f, 29f, 33f, 35f, 32f, 45f); close()
        }
        Hair.AFRO -> shape(a.hairColor.darker(0.18f)) {
            moveTo(31f, 44f); cubicTo(27f, 24f, 38f, 17f, 50f, 17f); cubicTo(62f, 17f, 73f, 24f, 69f, 44f)
            cubicTo(66f, 35f, 60f, 30f, 50f, 30f); cubicTo(40f, 30f, 34f, 35f, 31f, 44f); close()
        }
        Hair.PONYTAIL -> {
            shape(c) { // swept to the side
                moveTo(32f, 46f); cubicTo(27f, 26f, 38f, 18f, 51f, 18f); cubicTo(66f, 18f, 72f, 29f, 68f, 44f)
                cubicTo(66f, 37f, 62f, 32f, 57f, 28f); cubicTo(52f, 35f, 40f, 38f, 34.5f, 38f); quadraticTo(33.5f, 42f, 32f, 46f); close()
            }
            box(Color(0xFFE5677D), 66.5f, 21f, 71.5f, 31f, 2.4f)
        }
        Hair.BRAIDS -> {
            shape(c) { moveTo(50f, 18f); cubicTo(30f, 18f, 27f, 32f, 31.5f, 50f); cubicTo(33f, 40f, 42f, 34f, 50f, 25f); close() }
            shape(c) { moveTo(50f, 18f); cubicTo(70f, 18f, 73f, 32f, 68.5f, 50f); cubicTo(67f, 40f, 58f, 34f, 50f, 25f); close() }
            for (x in listOf(28f, 72f)) {
                for (i in 0..4) drawOval(if (i % 2 == 0) c else c.darker(0.3f), Offset(x - 4.6f, 48f + i * 7f), Size(9.2f, 9.5f))
                box(Color(0xFFFFC94D), x - 3.6f, 83f, x + 3.6f, 86.5f, 1.5f)
                drawOval(c, Offset(x - 3f, 86f), Size(6f, 8f))
            }
        }
    }
}
