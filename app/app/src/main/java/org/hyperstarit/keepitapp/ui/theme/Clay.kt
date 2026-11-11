package org.hyperstarit.keepitapp.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Claymorphism for the people who work with you.
 *
 * Soft, extruded shapes: a warm body colour, a lit edge on the upper left, a shadow under it.
 * The little characters are drawn rather than imported, so a person's colour and shape come from
 * the service and look the same on every device.
 */
private val ClayTones = listOf(
    Color(0xFFE8C3A4), // dune
    Color(0xFFC9E0C8), // moss
    Color(0xFFBFD9E8), // tide
    Color(0xFFD9C9E8), // lilac
    Color(0xFFEFC6B6), // ember
    Color(0xFFE9DCBF), // sand
    Color(0xFFC9E4DC), // mint
    Color(0xFFE6CBDC), // plum
    Color(0xFFD8DFC4), // olive
    Color(0xFFD6D2E8), // slate lilac
)

/** The colour a person is identified by, everywhere in the app. */
fun clayTone(index: Int): Color = ClayTones[((index % ClayTones.size) + ClayTones.size) % ClayTones.size]

fun Color.shaded(factor: Float): Color = lerp(this, Color(0xFF3B2F2A), factor)
fun Color.lightened(factor: Float): Color = lerp(this, Color(0xFFFFFFFF), factor)

/**
 * The soft shadow under a clay block.
 */
@Composable
fun Modifier.clayShadow(
    shape: Shape = RoundedCornerShape(26.dp),
    depth: Dp = 14.dp,
    body: Color = clayTone(0),
): Modifier {
    val shadow = body.shaded(0.42f)
    return this.shadow(depth, shape, clip = false, ambientColor = shadow, spotColor = shadow)
}

/**
 * The lit edge on the upper left and the shaded edge on the lower right. Drawn on top of the
 * body, so it reads as the light falling on soft clay.
 */
fun Modifier.clayEdges(
    radius: Dp = 26.dp,
    depth: Dp = 14.dp,
    body: Color = clayTone(0),
): Modifier = this.drawBehind {
    val width = size.width
    val height = size.height
    val edge = (depth.value * 0.55f).dp.toPx()
    val corner = (radius.toPx() - edge / 2).coerceAtLeast(0f)
    drawRoundRect(
        brush = Brush.linearGradient(
            colors = listOf(Color.White.copy(alpha = 0.5f), Color.Transparent),
            start = Offset(0f, 0f),
            end = Offset(width, height),
        ),
        topLeft = Offset(edge / 2, edge / 2),
        size = Size(width - edge, height - edge),
        cornerRadius = CornerRadius(corner, corner),
        style = Stroke(width = edge),
    )
    drawRoundRect(
        brush = Brush.linearGradient(
            colors = listOf(Color.Transparent, body.shaded(0.3f).copy(alpha = 0.55f)),
            start = Offset(0f, 0f),
            end = Offset(width, height),
        ),
        topLeft = Offset(edge / 2, edge / 2),
        size = Size(width - edge, height - edge),
        cornerRadius = CornerRadius(corner, corner),
        style = Stroke(width = edge),
    )
}

/** A clay surface with its own body colour, ready for content. */
@Composable
fun ClaySurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(26.dp),
    depth: Dp = 14.dp,
    radius: Dp = 26.dp,
    body: Color = clayTone(0),
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .clayShadow(shape = shape, depth = depth, body = body)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(body.lightened(0.14f), body.shaded(0.05f)),
                    start = Offset.Zero,
                    end = Offset(400f, 600f),
                ),
            )
            .clayEdges(radius = radius, depth = depth, body = body)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        content = content,
    )
}

/**
 * The little character a person is drawn as. The shape comes from their character name and the
 * colour from their identifier, so the same person always looks the same.
 */
@Composable
fun ClayCharacter(
    character: String,
    color: Int,
    modifier: Modifier = Modifier,
) {
    val body = clayTone(color)
    Canvas(modifier.fillMaxSize()) {
        drawCharacter(character, body)
    }
}

private fun DrawScope.drawCharacter(character: String, body: Color) {
    val width = size.width
    val height = size.height
    val light = body.lightened(0.26f)
    val dark = body.shaded(0.22f)
    val left = width * 0.16f
    val top = height * 0.14f
    val blobWidth = width * 0.68f
    val blobHeight = height * 0.74f
    val blob = Path().apply {
        addRoundRect(
            androidx.compose.ui.geometry.RoundRect(
                left = left,
                top = top,
                right = left + blobWidth,
                bottom = top + blobHeight,
                cornerRadius = CornerRadius(blobWidth * 0.46f, blobWidth * 0.46f),
            ),
        )
    }
    // Ears and crests, one shape per character.
    when (character) {
        "ember", "ember2" -> {
            val horn = Path().apply {
                moveTo(left + blobWidth * 0.12f, top + blobHeight * 0.08f)
                lineTo(left + blobWidth * 0.22f, top - blobHeight * 0.18f)
                lineTo(left + blobWidth * 0.32f, top + blobHeight * 0.12f)
                close()
            }
            drawPath(horn, dark)
            val horn2 = Path().apply {
                moveTo(left + blobWidth * 0.68f, top + blobHeight * 0.12f)
                lineTo(left + blobWidth * 0.78f, top - blobHeight * 0.18f)
                lineTo(left + blobWidth * 0.88f, top + blobHeight * 0.08f)
                close()
            }
            drawPath(horn2, dark)
        }
        "moss", "mint" -> {
            drawOval(
                color = light,
                topLeft = Offset(left + blobWidth * 0.34f, top - blobHeight * 0.2f),
                size = Size(blobWidth * 0.32f, blobHeight * 0.24f),
            )
        }
        "tide", "sky" -> {
            drawCircle(light, blobWidth * 0.2f, Offset(left + blobWidth * 0.28f, top + blobHeight * 0.02f))
            drawCircle(light, blobWidth * 0.16f, Offset(left + blobWidth * 0.62f, top + blobHeight * 0.0f))
        }
        "plum", "lilac" -> {
            val ear = Path().apply {
                moveTo(left + blobWidth * 0.06f, top + blobHeight * 0.22f)
                lineTo(left + blobWidth * 0.16f, top - blobHeight * 0.16f)
                lineTo(left + blobWidth * 0.3f, top + blobHeight * 0.16f)
                close()
            }
            drawPath(ear, dark)
            val ear2 = Path().apply {
                moveTo(left + blobWidth * 0.7f, top + blobHeight * 0.16f)
                lineTo(left + blobWidth * 0.84f, top - blobHeight * 0.16f)
                lineTo(left + blobWidth * 0.94f, top + blobHeight * 0.22f)
                close()
            }
            drawPath(ear2, dark)
        }
        else -> Unit
    }
    drawPath(blob, Brush.verticalGradient(listOf(light, body, dark)))
    // Face.
    val eyeY = top + blobHeight * 0.44f
    val eye = body.shaded(0.72f)
    drawCircle(eye, blobWidth * 0.055f, Offset(left + blobWidth * 0.32f, eyeY))
    drawCircle(eye, blobWidth * 0.055f, Offset(left + blobWidth * 0.68f, eyeY))
    drawArc(
        color = eye,
        startAngle = 20f,
        sweepAngle = 140f,
        useCenter = false,
        topLeft = Offset(left + blobWidth * 0.4f, eyeY + blobHeight * 0.02f),
        size = Size(blobWidth * 0.2f, blobHeight * 0.14f),
        style = Stroke(width = blobWidth * 0.03f),
    )
}

/** The coloured marker that says who owns a piece of work. */
@Composable
fun ClayDot(color: Int, modifier: Modifier = Modifier, diameter: Dp = 14.dp) {
    val tone = clayTone(color)
    Canvas(modifier.size(diameter)) {
        drawCircle(tone.shaded(0.35f), size.minDimension / 2)
        drawCircle(tone, size.minDimension / 2 - size.minDimension * 0.12f)
    }
}

/** Content placed inside a clay surface. */
@Composable
fun ClayColumn(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(26.dp),
    depth: Dp = 14.dp,
    radius: Dp = 26.dp,
    body: Color = clayTone(0),
    content: @Composable ColumnScope.() -> Unit,
) {
    androidx.compose.foundation.layout.Column(
        modifier = modifier
            .clayShadow(shape = shape, depth = depth, body = body)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(body.lightened(0.14f), body.shaded(0.05f)),
                    start = Offset.Zero,
                    end = Offset(400f, 600f),
                ),
            )
            .clayEdges(radius = radius, depth = depth, body = body),
        content = content,
    )
}