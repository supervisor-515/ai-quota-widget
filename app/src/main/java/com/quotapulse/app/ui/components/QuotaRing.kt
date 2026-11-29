package com.quotapulse.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.quotapulse.app.ui.theme.TrackColor
import com.quotapulse.app.ui.theme.deepPartnerFor

/**
 * Circular gauge with a sweep-gradient arc and an optional thinner inner ring
 * (used for the weekly window). [progress] / [innerProgress] are 0f..1f; null hides the arc.
 */
@Composable
fun QuotaRing(
    progress: Float?,
    color: Color,
    modifier: Modifier = Modifier,
    strokeWidth: Dp = 10.dp,
    innerProgress: Float? = null,
    innerColor: Color = color,
    trackColor: Color = TrackColor,
    content: @Composable () -> Unit = {}
) {
    val animOuter by animateFloatAsState(
        targetValue = (progress ?: 0f).coerceIn(0f, 1f),
        animationSpec = tween(900),
        label = "ring_outer"
    )
    val animInner by animateFloatAsState(
        targetValue = (innerProgress ?: 0f).coerceIn(0f, 1f),
        animationSpec = tween(900),
        label = "ring_inner"
    )
    val deep = deepPartnerFor(color)
    val innerDeep = deepPartnerFor(innerColor)

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val outerStroke = strokeWidth.toPx()
            val innerStroke = outerStroke * 0.55f
            val gap = outerStroke * 0.7f

            fun arc(inset: Float, stroke: Float, sweepFraction: Float, c1: Color, c2: Color, show: Boolean) {
                val d = size.minDimension - inset * 2
                if (d <= 0f) return
                val topLeft = Offset((size.width - d) / 2f, (size.height - d) / 2f)
                val arcSize = Size(d, d)
                drawArc(
                    color = trackColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke)
                )
                if (!show || sweepFraction <= 0.001f) return
                rotate(-90f) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            0f to c2,
                            sweepFraction.coerceAtLeast(0.02f) to c1,
                            1f to c2
                        ),
                        startAngle = 0f,
                        sweepAngle = 360f * sweepFraction,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                }
            }

            arc(outerStroke / 2f, outerStroke, animOuter, color, deep, progress != null)
            if (innerProgress != null) {
                arc(outerStroke + gap + innerStroke / 2f, innerStroke, animInner, innerColor, innerDeep, true)
            }
        }
        content()
    }
}
