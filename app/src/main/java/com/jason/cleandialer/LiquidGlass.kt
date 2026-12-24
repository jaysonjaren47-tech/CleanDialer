package com.jason.cleandialer

import androidx.compose.foundation.background
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/** Clear glass: bright bending edges, a light that travels around the rim, and a springy squish on press. */
fun Modifier.liquidGlass(shape: Shape, press: MutableInteractionSource? = null, tint: Color = Color.White): Modifier = composed {
    val source = press ?: remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.88f else 1f, spring(0.35f, 500f), label = "squish")
    if (!AppSettings.liquidGlass) {
        return@composed graphicsLayer { scaleX = scale; scaleY = scale }.clip(shape).background(tint.copy(alpha = 0.18f))
    }
    val angle = rememberInfiniteTransition(label = "glass").animateFloat(
        0f, 6.2832f, infiniteRepeatable(tween(7000, easing = LinearEasing)), label = "light"
    )
    graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(shape)
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            onDrawWithContent {
                val light = Offset(cos(angle.value + Tilt.angle), sin(angle.value + Tilt.angle)) * (size.minDimension / 2f)
                // Almost clear in the middle, brighter at the edge, like a thick lens.
                drawRect(Brush.radialGradient(
                    0f to tint.copy(alpha = 0.02f), 0.7f to tint.copy(alpha = 0.07f),
                    1f to tint.copy(alpha = 0.26f), radius = size.maxDimension * 0.55f))
                drawRect(Brush.radialGradient(
                    listOf(tint.copy(alpha = 0.34f), Color.Transparent),
                    center = center + light, radius = size.minDimension * 0.55f))
                drawContent()
                drawOutline(outline, Brush.linearGradient(
                    listOf(tint, tint.copy(alpha = 0.08f), tint.copy(alpha = 0.7f)),
                    start = center - light, end = center + light), style = Stroke(3.dp.toPx()))
            }
        }
}
