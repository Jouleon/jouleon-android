package org.jouleon.android.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.SiFormat
import org.jouleon.android.layout.GridPoint
import org.jouleon.android.layout.Orientation
import org.jouleon.android.layout.PlacedComponent
import org.jouleon.android.layout.SchematicLayout
import org.jouleon.android.ui.theme.CyberPalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Futuristic holographic schematic viewer.
 *
 * Features neon vector symbols, animated photon flow along live nets, pinch/pan navigation,
 * live voltage telemetry tags from `jouleon-core`, and tap-to-probe selection.
 */
@Composable
fun SchematicCanvas(
    circuit: CircuitSpec,
    probedTarget: String?,
    nodeTelemetryVolts: Map<String, Double>,
    onProbeSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scene = remember(circuit) { SchematicLayout.layout(circuit) }

    var userScale by remember(circuit.name) { mutableFloatStateOf(1f) }
    var userPan by remember(circuit.name) { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(Size.Zero) }

    val infiniteTransition = rememberInfiniteTransition(label = "photonFlow")
    val flowPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "flowPhase",
    )
    val pulsePhase by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulsePhase",
    )

    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CyberPalette.TextPrimary.toArgb()
            textSize = 26f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
    }
    val valuePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CyberPalette.NeonCyan.toArgb()
            textSize = 21f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
    }
    val badgePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CyberPalette.PlasmaAmber.toArgb()
            textSize = 20f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
    }

    Box(
        modifier = modifier
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF0A1629), CyberPalette.VoidBg),
                ),
            ),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(scene) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        userScale = (userScale * zoom).coerceIn(0.6f, 3.0f)
                        userPan += pan
                    }
                }
                .pointerInput(scene, userScale, userPan, canvasSize) {
                    detectTapGestures { tap ->
                        if (canvasSize.width <= 0f || canvasSize.height <= 0f) return@detectTapGestures
                        val fit = computeFitTransform(canvasSize, scene.width, scene.height, userScale, userPan)
                        // Check net badges first, then components.
                        val hitNet = scene.badges
                            .filterNot { it.isGround }
                            .minByOrNull { badge ->
                                val screenPt = fit.toScreen(badge.position)
                                hypot(screenPt.x - tap.x, screenPt.y - tap.y)
                            }
                        if (hitNet != null) {
                            val d = hypot(
                                fit.toScreen(hitNet.position).x - tap.x,
                                fit.toScreen(hitNet.position).y - tap.y,
                            )
                            if (d < 56f) {
                                onProbeSelected(hitNet.net)
                                return@detectTapGestures
                            }
                        }
                        val hitComp = scene.components.minByOrNull { comp ->
                            val cPt = fit.toScreen(comp.center)
                            hypot(cPt.x - tap.x, cPt.y - tap.y)
                        }
                        if (hitComp != null) {
                            val d = hypot(
                                fit.toScreen(hitComp.center).x - tap.x,
                                fit.toScreen(hitComp.center).y - tap.y,
                            )
                            if (d < 70f) {
                                onProbeSelected(hitComp.spec.id)
                            }
                        }
                    }
                },
        ) {
            canvasSize = size
            drawTelemetryGrid()

            if (scene.components.isEmpty()) return@Canvas

            val fit = computeFitTransform(size, scene.width, scene.height, userScale, userPan)

            // 1. Draw glowing Manhattan wires + animated photon particles
            for (wire in scene.wires) {
                val p1 = fit.toScreen(wire.start)
                val p2 = fit.toScreen(wire.end)
                val isProbed = probedTarget != null && probedTarget.equals(wire.net, ignoreCase = true)
                val wireColor = when {
                    wire.net == "GND" -> CyberPalette.TextMuted
                    isProbed -> CyberPalette.NeonCyan
                    else -> Color(0xFF2874A6)
                }

                // Outer neon halo
                drawLine(
                    color = wireColor.copy(alpha = if (isProbed) 0.38f else 0.18f),
                    start = p1,
                    end = p2,
                    strokeWidth = if (isProbed) 10f else 6f,
                    cap = StrokeCap.Round,
                )
                // Core trace
                drawLine(
                    color = wireColor,
                    start = p1,
                    end = p2,
                    strokeWidth = if (isProbed) 3.2f else 2.2f,
                    cap = StrokeCap.Round,
                )

                // Animated signal photon along active (non-GND) wires
                if (wire.net != "GND") {
                    val px = p1.x + (p2.x - p1.x) * flowPhase
                    val py = p1.y + (p2.y - p1.y) * flowPhase
                    drawCircle(
                        color = CyberPalette.NeonCyan.copy(alpha = 0.75f),
                        radius = if (isProbed) 4.2f else 2.6f,
                        center = Offset(px, py),
                    )
                }
            }

            // 2. Junction dots
            for (j in scene.junctions) {
                val pt = fit.toScreen(j)
                drawCircle(CyberPalette.NeonCyan.copy(alpha = 0.3f), radius = 8f, center = pt)
                drawCircle(CyberPalette.NeonCyan, radius = 4f, center = pt)
            }

            // 3. Components with crisp glowing vector symbols
            for (comp in scene.components) {
                val isProbed = probedTarget != null && probedTarget.equals(comp.spec.id, ignoreCase = true)
                drawPlacedComponent(
                    comp = comp,
                    fit = fit,
                    isProbed = isProbed,
                    pulsePhase = pulsePhase,
                    labelPaint = labelPaint,
                    valuePaint = valuePaint,
                )
            }

            // 4. Net badges & live telemetry voltage pills + GND symbol
            for (badge in scene.badges) {
                val pt = fit.toScreen(badge.position)
                if (badge.isGround) {
                    drawGroundSymbol(pt, fit.scale)
                } else {
                    val isProbed = probedTarget != null && probedTarget.equals(badge.net, ignoreCase = true)
                    if (isProbed) {
                        drawCircle(
                            color = CyberPalette.NeonCyan.copy(alpha = 0.25f * pulsePhase),
                            radius = 18f,
                            center = pt,
                            style = Stroke(width = 2f),
                        )
                    }
                    drawCircle(
                        color = if (isProbed) CyberPalette.NeonCyan else CyberPalette.PlasmaAmber,
                        radius = 4.5f,
                        center = pt,
                    )
                    val voltage = nodeTelemetryVolts[badge.net]
                    val text = if (voltage != null) {
                        "${badge.net} · ${SiFormat.format(voltage, "V", 2)}"
                    } else {
                        badge.net
                    }
                    badgePaint.color = if (isProbed) CyberPalette.NeonCyan.toArgb() else CyberPalette.PlasmaAmber.toArgb()
                    badgePaint.textSize = (18f * fit.scale).coerceIn(16f, 26f)
                    drawContext.canvas.nativeCanvas.drawText(
                        text,
                        pt.x,
                        pt.y - (14f * fit.scale).coerceIn(12f, 24f),
                        badgePaint,
                    )
                }
            }
        }

        // Top-left futuristic HUD tag
        Text(
            text = "SCHEMATIC // ${circuit.name.uppercase()} [${circuit.components.size} PARTS]",
            color = CyberPalette.NeonCyan.copy(alpha = 0.85f),
            fontSize = 11.sp,
            style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )

        if (circuit.components.isEmpty()) {
            Text(
                text = "VOICE READY — SAY \"BAUE EINEN TIEFPASS\" OR \"BUCK 24V AUF 12V\"",
                color = CyberPalette.TextSecondary,
                fontSize = 12.sp,
                style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

private data class FitTransform(
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
) {
    fun toScreen(p: GridPoint): Offset = Offset(p.x * scale + offsetX, p.y * scale + offsetY)
}

private fun computeFitTransform(
    canvas: Size,
    sceneW: Float,
    sceneH: Float,
    userScale: Float,
    userPan: Offset,
): FitTransform {
    val pad = 32f
    val baseScale = min(
        (canvas.width - pad * 2f).coerceAtLeast(100f) / sceneW,
        (canvas.height - pad * 2f).coerceAtLeast(100f) / sceneH,
    )
    val s = baseScale * userScale
    val ox = (canvas.width - sceneW * s) * 0.5f + userPan.x
    val oy = (canvas.height - sceneH * s) * 0.5f + userPan.y
    return FitTransform(s, ox, oy)
}

private fun DrawScope.drawTelemetryGrid() {
    val step = 36f
    var x = 0f
    while (x < size.width) {
        drawLine(CyberPalette.GridLine, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
        x += step
    }
    var y = 0f
    while (y < size.height) {
        drawLine(CyberPalette.GridLine, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        y += step
    }
    // Corner HUD reticles
    val corner = 16f
    val bracketColor = CyberPalette.NeonCyan.copy(alpha = 0.45f)
    drawLine(bracketColor, Offset(8f, 8f), Offset(8f + corner, 8f), 2f)
    drawLine(bracketColor, Offset(8f, 8f), Offset(8f, 8f + corner), 2f)
    drawLine(bracketColor, Offset(size.width - 8f, 8f), Offset(size.width - 8f - corner, 8f), 2f)
    drawLine(bracketColor, Offset(size.width - 8f, 8f), Offset(size.width - 8f, 8f + corner), 2f)
}

private fun DrawScope.drawPlacedComponent(
    comp: PlacedComponent,
    fit: FitTransform,
    isProbed: Boolean,
    pulsePhase: Float,
    labelPaint: Paint,
    valuePaint: Paint,
) {
    val pA = fit.toScreen(comp.pinA)
    val pB = fit.toScreen(comp.pinB)
    val center = Offset((pA.x + pB.x) * 0.5f, (pA.y + pB.y) * 0.5f)
    val dx = pB.x - pA.x
    val dy = pB.y - pA.y
    val len = hypot(dx, dy).coerceAtLeast(1f)
    val ux = dx / len
    val uy = dy / len
    val nx = -uy
    val ny = ux

    val accent = when {
        isProbed -> CyberPalette.NeonCyan
        comp.spec.kind is ComponentKind.VoltageSource || comp.spec.kind is ComponentKind.CurrentSource -> CyberPalette.PlasmaAmber
        comp.spec.kind is ComponentKind.Switch || comp.spec.kind is ComponentKind.Mosfet -> CyberPalette.NeonMagenta
        comp.spec.kind is ComponentKind.Diode -> CyberPalette.MatrixEmerald
        comp.spec.kind is ComponentKind.OpAmp -> CyberPalette.Ultraviolet
        else -> CyberPalette.NeonCyan
    }

    val bodyHalf = (34f * fit.scale).coerceIn(22f, 52f)
    val bodyStart = Offset(center.x - ux * bodyHalf, center.y - uy * bodyHalf)
    val bodyEnd = Offset(center.x + ux * bodyHalf, center.y + uy * bodyHalf)

    // Leads from pins to body
    drawLine(accent.copy(alpha = 0.25f), pA, bodyStart, strokeWidth = 6f)
    drawLine(accent, pA, bodyStart, strokeWidth = 2.4f)
    drawLine(accent.copy(alpha = 0.25f), bodyEnd, pB, strokeWidth = 6f)
    drawLine(accent, bodyEnd, pB, strokeWidth = 2.4f)

    if (isProbed) {
        drawCircle(
            color = CyberPalette.NeonCyan.copy(alpha = 0.22f * pulsePhase),
            radius = bodyHalf * 1.15f,
            center = center,
            style = Stroke(width = 2f),
        )
    }

    val w = (13f * fit.scale).coerceIn(9f, 20f)
    when (comp.spec.kind) {
        is ComponentKind.Resistor -> {
            // Sleek glowing IEC box + subtle inner zigzag highlight
            val path = Path().apply {
                moveTo(bodyStart.x + nx * w, bodyStart.y + ny * w)
                lineTo(bodyEnd.x + nx * w, bodyEnd.y + ny * w)
                lineTo(bodyEnd.x - nx * w, bodyEnd.y - ny * w)
                lineTo(bodyStart.x - nx * w, bodyStart.y - ny * w)
                close()
            }
            drawPath(path, color = accent.copy(alpha = 0.14f))
            drawPath(path, color = accent.copy(alpha = 0.35f), style = Stroke(width = 6f, join = StrokeJoin.Round))
            drawPath(path, color = accent, style = Stroke(width = 2.6f, join = StrokeJoin.Round))
        }

        is ComponentKind.Capacitor -> {
            val gap = (6f * fit.scale).coerceIn(4f, 10f)
            val plateW = w * 1.45f
            val c1 = Offset(center.x - ux * gap, center.y - uy * gap)
            val c2 = Offset(center.x + ux * gap, center.y + uy * gap)
            drawLine(accent, bodyStart, c1, 2.4f)
            drawLine(accent, c2, bodyEnd, 2.4f)
            for (c in listOf(c1, c2)) {
                val a = Offset(c.x - nx * plateW, c.y - ny * plateW)
                val b = Offset(c.x + nx * plateW, c.y + ny * plateW)
                drawLine(accent.copy(alpha = 0.35f), a, b, 7f, StrokeCap.Round)
                drawLine(accent, a, b, 3.2f, StrokeCap.Round)
            }
        }

        is ComponentKind.Inductor -> {
            val coils = 4
            val path = Path()
            val step = (bodyHalf * 2f) / coils
            for (i in 0 until coils) {
                val s0 = -bodyHalf + i * step
                val segPts = 12
                for (k in 0..segPts) {
                    val theta = PI * k / segPts
                    val along = s0 + step * (0.5 - 0.5 * cos(theta)).toFloat()
                    val perp = (sin(theta) * w * 1.15).toFloat()
                    val px = center.x + ux * along + nx * perp
                    val py = center.y + uy * along + ny * perp
                    if (i == 0 && k == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
            }
            drawPath(path, color = accent.copy(alpha = 0.32f), style = Stroke(width = 7f, cap = StrokeCap.Round))
            drawPath(path, color = accent, style = Stroke(width = 2.8f, cap = StrokeCap.Round))
        }

        is ComponentKind.VoltageSource, is ComponentKind.CurrentSource -> {
            val r = (24f * fit.scale).coerceIn(18f, 34f)
            drawCircle(accent.copy(alpha = 0.12f), radius = r, center = center)
            drawCircle(accent.copy(alpha = 0.32f), radius = r, center = center, style = Stroke(width = 6f))
            drawCircle(accent, radius = r, center = center, style = Stroke(width = 2.6f))
            // Plus / minus polarity hint
            val plusPt = Offset(center.x - ux * (r * 0.45f), center.y - uy * (r * 0.45f))
            val minusPt = Offset(center.x + ux * (r * 0.45f), center.y + uy * (r * 0.45f))
            val tick = r * 0.22f
            drawLine(accent, Offset(plusPt.x - tick, plusPt.y), Offset(plusPt.x + tick, plusPt.y), 2.2f)
            drawLine(accent, Offset(plusPt.x, plusPt.y - tick), Offset(plusPt.x, plusPt.y + tick), 2.2f)
            drawLine(accent, Offset(minusPt.x - tick, minusPt.y), Offset(minusPt.x + tick, minusPt.y), 2.2f)
        }

        is ComponentKind.Diode -> {
            val tri = Path().apply {
                moveTo(bodyStart.x + nx * w, bodyStart.y + ny * w)
                lineTo(bodyStart.x - nx * w, bodyStart.y - ny * w)
                lineTo(bodyEnd.x, bodyEnd.y)
                close()
            }
            drawPath(tri, color = accent.copy(alpha = 0.22f))
            drawPath(tri, color = accent, style = Stroke(width = 2.6f, join = StrokeJoin.Round))
            // Cathode bar
            val barA = Offset(bodyEnd.x - nx * w * 1.1f, bodyEnd.y - ny * w * 1.1f)
            val barB = Offset(bodyEnd.x + nx * w * 1.1f, bodyEnd.y + ny * w * 1.1f)
            drawLine(accent, barA, barB, 3.2f, StrokeCap.Round)
        }

        is ComponentKind.Switch, is ComponentKind.Mosfet -> {
            drawCircle(accent, radius = 4f, center = bodyStart)
            drawCircle(accent, radius = 4f, center = bodyEnd)
            // Angled glowing gate lever
            val openTip = Offset(bodyEnd.x - nx * w * 1.2f, bodyEnd.y - ny * w * 1.2f)
            drawLine(accent.copy(alpha = 0.35f), bodyStart, openTip, 7f, StrokeCap.Round)
            drawLine(accent, bodyStart, openTip, 3f, StrokeCap.Round)
        }

        is ComponentKind.OpAmp -> {
            val tri = Path().apply {
                moveTo(bodyStart.x - nx * w * 1.6f, bodyStart.y - ny * w * 1.6f)
                lineTo(bodyStart.x + nx * w * 1.6f, bodyStart.y + ny * w * 1.6f)
                lineTo(bodyEnd.x, bodyEnd.y)
                close()
            }
            drawPath(tri, color = accent.copy(alpha = 0.16f))
            drawPath(tri, color = accent, style = Stroke(width = 2.6f, join = StrokeJoin.Round))
        }
    }

    // Component ID & formatted SI value label
    val labelOffset = if (comp.orientation == Orientation.VERTICAL) {
        Offset(center.x + (48f * fit.scale).coerceIn(36f, 66f), center.y - 4f)
    } else {
        Offset(center.x, center.y - (26f * fit.scale).coerceIn(22f, 40f))
    }
    labelPaint.textSize = (20f * fit.scale).coerceIn(18f, 28f)
    valuePaint.textSize = (16f * fit.scale).coerceIn(14f, 22f)
    valuePaint.color = accent.toArgb()

    drawContext.canvas.nativeCanvas.drawText(comp.spec.id, labelOffset.x, labelOffset.y, labelPaint)
    drawContext.canvas.nativeCanvas.drawText(
        SiFormat.formatComponentValue(comp.spec.kind),
        labelOffset.x,
        labelOffset.y + (19f * fit.scale).coerceIn(16f, 26f),
        valuePaint,
    )
}

private fun DrawScope.drawGroundSymbol(pt: Offset, scale: Float) {
    val drop = (14f * scale).coerceIn(10f, 22f)
    val base = Offset(pt.x, pt.y + drop)
    val color = CyberPalette.MatrixEmerald
    drawLine(color, pt, base, 2.4f)
    val w1 = (16f * scale).coerceIn(11f, 24f)
    val w2 = w1 * 0.62f
    val w3 = w1 * 0.28f
    val gap = (5f * scale).coerceIn(4f, 8f)
    drawLine(color, Offset(base.x - w1, base.y), Offset(base.x + w1, base.y), 2.6f, StrokeCap.Round)
    drawLine(color, Offset(base.x - w2, base.y + gap), Offset(base.x + w2, base.y + gap), 2.4f, StrokeCap.Round)
    drawLine(color, Offset(base.x - w3, base.y + gap * 2f), Offset(base.x + w3, base.y + gap * 2f), 2.2f, StrokeCap.Round)
}
