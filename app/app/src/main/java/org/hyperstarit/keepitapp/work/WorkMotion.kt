package org.hyperstarit.keepitapp.work

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp

/** Small procedural illustration: a connected plan, with a still version for reduced motion. */
@Composable
fun PlanIllustration(modifier: Modifier = Modifier, working: Boolean = false) {
    val reduced = LocalReducedMotion.current
    val phase = if (reduced) 0.5f else {
        val transition = rememberInfiniteTransition(label = "plan illustration")
        val position by transition.animateFloat(
            0f, 1f, infiniteRepeatable(tween(if (working) 1600 else 5500, easing = LinearEasing), RepeatMode.Reverse), label = "connection flow",
        )
        position
    }
    val ink = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.outlineVariant
    val fill = MaterialTheme.colorScheme.primaryContainer
    Canvas(modifier) {
        val points = listOf(Offset(size.width * .2f, size.height * .24f), Offset(size.width * .62f, size.height * .42f), Offset(size.width * .3f, size.height * .76f), Offset(size.width * .86f, size.height * .78f))
        listOf(0 to 1, 1 to 2, 1 to 3).forEach { (a, b) ->
            drawLine(muted, points[a], points[b], 2.dp.toPx(), StrokeCap.Round)
            val moving = points[a] + (points[b] - points[a]) * phase
            drawCircle(ink.copy(alpha = .5f), 2.5.dp.toPx(), moving)
        }
        points.forEachIndexed { index, point ->
            val radius = (if (index == 1) 15 else 10).dp.toPx()
            drawCircle(fill, radius, point)
            drawCircle(ink.copy(alpha = .5f), radius, point, style = Stroke(1.5.dp.toPx()))
            drawCircle(ink, 2.5.dp.toPx(), point)
        }
    }
}
