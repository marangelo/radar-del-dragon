package app.endscom.radar.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Text
import app.endscom.radar.data.Geo
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private val RadarGreen = Color(0xFF2B9A3C)
private val GridLine = Color(0xFF145A22)
private val PulseLine = Color(0xFFC9FFB0)
private val BallCore = Color(0xFFFFFBE0)
private val BallGlow = Color(0xFFFFF27A)
private val Arrow = Color(0xFFE3261B)
private val NearGlow = Color(0xFFFFC83A)
private val ChipBg = Color(0xB3062410)
private val ChipText = Color(0xFFEFFDE4)

/** Fracción del radio donde cae una esfera que está justo en el límite de la escala. */
private const val EDGE_FRACTION = 0.87f

@Composable
fun RadarScreen(
    state: RadarUiState,
    onCycleScale: () -> Unit,
    onStepScale: (Int) -> Unit,
    onSelect: (Int?) -> Unit,
    onRestart: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val rotaryAccum = remember { mutableFloatStateOf(0f) }

    // Las animaciones se leen SOLO dentro del dibujo: así cada cuadro redibuja sin recomponer la pantalla
    val anim = rememberInfiniteTransition(label = "radar")
    val pulse = anim.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)),
        label = "pulse",
    )
    val blink = anim.animateFloat(
        initialValue = 1f, targetValue = 0.55f,
        animationSpec = infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "blink",
    )
    val current = rememberUpdatedState(state)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onRotaryScrollEvent {
                // Bisel táctil del Galaxy Watch: cada "clic" del bisel cambia la escala
                rotaryAccum.floatValue += it.verticalScrollPixels
                if (abs(rotaryAccum.floatValue) > 60f) {
                    onStepScale(if (rotaryAccum.floatValue > 0) 1 else -1)
                    rotaryAccum.floatValue = 0f
                }
                true
            }
            .focusRequester(focus)
            .focusable(),
    ) {
        val tapRadiusPx = with(LocalDensity.current) { 28.dp.toPx() }
        val unit = minOf(maxWidth, maxHeight).value / 225f // 1.0 en el Watch 5 de 44 mm
        fun ts(v: Float): TextUnit = (v * unit).sp

        // Capa fija: verde + cuadrícula + sombra del borde. Se construye una vez y queda en caché.
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .drawWithCache {
                    val step = size.minDimension / 11f
                    val grid = Path().apply {
                        var x = (size.width / 2f) % step
                        while (x <= size.width) { moveTo(x, 0f); lineTo(x, size.height); x += step }
                        var y = (size.height / 2f) % step
                        while (y <= size.height) { moveTo(0f, y); lineTo(size.width, y); y += step }
                    }
                    val gridStroke = Stroke(width = 1.5.dp.toPx())
                    val vignette = Brush.radialGradient(
                        0.8f to Color.Transparent, 1f to Color(0x7300280A),
                        center = Offset(size.width / 2f, size.height / 2f), radius = size.minDimension / 2f,
                    )
                    onDrawBehind {
                        drawRect(RadarGreen)
                        drawPath(grid, GridLine, style = gridStroke)
                        drawRect(vignette)
                    }
                },
        )

        // Capa animada: pulso, esferas, triángulo y brillo de cercanía
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { tap ->
                            val s = current.value
                            val c = Offset(size.width / 2f, size.height / 2f)
                            val hit = s.visible
                                .map { it to blipOffset(it, s.scale, c, size.width / 2f) }
                                .minByOrNull { (_, p) -> hypot(p.x - tap.x, p.y - tap.y) }
                                ?.takeIf { (_, p) -> hypot(p.x - tap.x, p.y - tap.y) <= tapRadiusPx }
                            onSelect(hit?.first?.stars)
                        },
                        onLongPress = { if (current.value.allFound) onRestart() },
                    )
                }
                .drawWithCache {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val r = size.minDimension / 2f
                    val arrow = Path().apply {
                        val half = 11.dp.toPx()
                        moveTo(c.x, c.y - half * 1.1f)
                        lineTo(c.x + half, c.y + half * 0.9f)
                        lineTo(c.x - half, c.y + half * 0.9f)
                        close()
                    }
                    // Flecha del borde apuntando hacia arriba; se gira hacia la esfera más cercana
                    val pointer = Path().apply {
                        val half = 7.dp.toPx()
                        moveTo(c.x, c.y - r + 6.dp.toPx())
                        lineTo(c.x + half, c.y - r + 18.dp.toPx())
                        lineTo(c.x - half, c.y - r + 18.dp.toPx())
                        close()
                    }
                    val pulseStroke = Stroke(width = 2.dp.toPx())
                    val nearStroke = Stroke(width = 6.dp.toPx())
                    val glowOuter = 13.dp.toPx()
                    val glowInner = 8.dp.toPx()
                    val core = 4.5.dp.toPx()
                    onDrawBehind {
                        val s = current.value
                        val b = blink.value
                        // Cerca de una esfera el pulso va al doble de velocidad
                        val p = if (s.isNear) (pulse.value * 2f) % 1f else pulse.value
                        drawCircle(PulseLine.copy(alpha = 0.55f * (1f - p)), radius = r * p, center = c, style = pulseStroke)

                        for (blip in s.visible) {
                            val pos = blipOffset(blip, s.scale, c, r)
                            val glow = if (blip.stars == s.selected) Color.White else BallGlow
                            drawCircle(glow.copy(alpha = 0.22f * b), radius = glowOuter, center = pos)
                            drawCircle(glow.copy(alpha = 0.45f * b), radius = glowInner, center = pos)
                            drawCircle(BallCore.copy(alpha = b), radius = core, center = pos)
                        }

                        // Ninguna cabe en la escala: la flecha del borde señala hacia la más cercana
                        s.offRadar?.let { target ->
                            rotate(target.relativeDeg.toFloat(), pivot = c) {
                                drawPath(pointer, BallGlow.copy(alpha = b))
                            }
                        }

                        drawPath(arrow, Arrow)

                        if (s.isNear) {
                            drawCircle(
                                NearGlow.copy(alpha = 0.35f + 0.65f * b),
                                radius = r - 3.dp.toPx(), center = c, style = nearStroke,
                            )
                        }
                    }
                },
        )
        // Solo lo esencial: estado del GPS arriba (mientras no hay posición)…
        statusText(state)?.let {
            MiniLabel(it, ts(9f), Modifier.align(Alignment.TopCenter).padding(top = (22 * unit).dp))
        }

        // …la distancia de la esfera tocada o muy cercana…
        infoText(state)?.let {
            MiniLabel(it, ts(10f), Modifier.align(Alignment.BottomCenter).padding(bottom = (44 * unit).dp))
        }

        // …y la escala, que se toca para cambiarla (área táctil grande, texto pequeño)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = (4 * unit).dp)
                .height(44.dp)
                .widthIn(min = 64.dp)
                .clip(RoundedCornerShape(50))
                .clickable(onClick = onCycleScale)
                .semantics {
                    role = Role.Button
                    contentDescription = "Cambiar escala, ahora ${state.scale.label}"
                },
        ) {
            MiniLabel(state.scale.label, ts(9f))
        }
    }
}

private fun statusText(s: RadarUiState): String? = when {
    !s.hasFix -> if (s.satellitesSeen > 0) "GPS · ${s.satellitesSeen} sat." else "GPS…"
    s.allFound -> "7/7"
    else -> null
}

private fun infoText(s: RadarUiState): String? {
    if (s.allFound) return "Mantén pulsado para reiniciar"
    val t = s.blips.firstOrNull { it.stars == s.selected }
        ?: s.nearest?.takeIf { it.distanceM < RadarUiState.NEAR_ALERT_M }
        ?: s.offRadar
        ?: return null
    return "${Geo.formatDistance(t.distanceM)} · ${Geo.cardinal(t.bearingDeg)}"
}

@Composable
private fun MiniLabel(text: String, fontSize: TextUnit, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = ChipText,
        fontSize = fontSize,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(ChipBg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

/** Posición en pantalla de una esfera: arriba es hacia donde mira el reloj. */
private fun blipOffset(b: Blip, scale: RadarScale, c: Offset, radius: Float): Offset {
    val dist = (b.distanceM / scale.meters).toFloat().coerceAtMost(1f) * radius * EDGE_FRACTION
    val a = Math.toRadians(b.relativeDeg)
    return Offset(c.x + dist * sin(a).toFloat(), c.y - dist * cos(a).toFloat())
}
