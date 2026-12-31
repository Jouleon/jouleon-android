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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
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
import org.jouleon.android.layout.WireSegment
import org.jouleon.android.ui.FuturisticSymbols.drawComponentSymbol
import org.jouleon.android.ui.FuturisticSymbols.drawRoundedGround
import org.jouleon.android.ui.theme.CyberPalette
import kotlin.math.hypot
import kotlin.math.min

/**
 * Futuristic holographic schematic viewer.
 *
 * Features rounded-corner neon vector symbols ([FuturisticSymbols]), smooth filleted wire bends,
 * animated photon flow along live nets, glassmorphic rounded voltage telemetry pills, pinch/pan
 * navigation, and tap-to-probe selection.
 */
@Composable
fun SchematicCanvas(
    circuit: CircuitSpec,
    probedTarget: String?,
    nodeTelemetryVolts: Map<String, Double>,
    deviceLossWatts: Map<String, Double> = emptyMap(),
    deviceJunctionTempsC: Map<String, Double> = emptyMap(),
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
                    colors = listOf(CyberPalette.PanelElevated.copy(alpha = 0.72f), CyberPalette.VoidBg),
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

            // 1. Draw glowing rounded-corner wire paths + animated photon particles
            drawRoundedNetWires(
                wires = scene.wires,
                fit = fit,
                probedTarget = probedTarget,
                flowPhase = flowPhase,
            )

            // 2. Futuristic concentric junction vias
            for (j in scene.junctions) {
                val pt = fit.toScreen(j)
                drawCircle(CyberPalette.NeonCyan.copy(alpha = 0.28f), radius = 9f, center = pt)
                drawCircle(CyberPalette.VoidBg, radius = 5.2f, center = pt)
                drawCircle(CyberPalette.NeonCyan, radius = 3.6f, center = pt)
            }

            // 3. Components with rounded futuristic neon symbols
            for (comp in scene.components) {
                val isProbed = probedTarget != null && probedTarget.equals(comp.spec.id, ignoreCase = true)
                drawPlacedComponent(
                    comp = comp,
                    fit = fit,
                    isProbed = isProbed,
                    pulsePhase = pulsePhase,
                    lossWatts = deviceLossWatts[comp.spec.id],
                    junctionTempC = deviceJunctionTempsC[comp.spec.id],
                    labelPaint = labelPaint,
                    valuePaint = valuePaint,
                )
            }

            // 4. Rounded glassmorphic net telemetry badges + rounded GND symbol
            for (badge in scene.badges) {
                val pt = fit.toScreen(badge.position)
                if (badge.isGround) {
                    drawRoundedGround(pt, fit.scale)
                } else {
                    val isThermalBadge = badge.net.startsWith("TH:")
                    val isControlBadge = badge.net.startsWith("CTRL:")
                    val displayNet = badge.net.removePrefix("TH:").removePrefix("CTRL:")
                    val isProbed = probedTarget != null && probedTarget.equals(displayNet, ignoreCase = true)
                    val accent = when {
                        isProbed -> CyberPalette.NeonCyan
                        isControlBadge -> CyberPalette.MatrixEmerald
                        isThermalBadge -> CyberPalette.NeonMagenta
                        else -> CyberPalette.PlasmaAmber
                    }
                    if (isProbed) {
                        drawCircle(
                            color = CyberPalette.NeonCyan.copy(alpha = 0.28f * pulsePhase),
                            radius = 15f,
                            center = pt,
                            style = Stroke(width = 1.8f),
                        )
                    }
                    drawCircle(CyberPalette.VoidBg, radius = 5f, center = pt)
                    drawCircle(accent, radius = 3.5f, center = pt)

                    val text = when {
                        isThermalBadge -> {
                            val tNode = deviceJunctionTempsC[displayNet]
                            if (tNode != null) "$displayNet · ${SiFormat.formatTempC(tNode)}" else displayNet
                        }
                        isControlBadge -> displayNet
                        else -> {
                            val voltage = nodeTelemetryVolts[displayNet]
                            if (voltage != null) {
                                "$displayNet · ${SiFormat.format(voltage, "V", 2)}"
                            } else {
                                displayNet
                            }
                        }
                    }
                    badgePaint.color = accent.toArgb()
                    badgePaint.textSize = (16f * fit.scale).coerceIn(11f, 22f)

                    val textW = badgePaint.measureText(text)
                    val pillH = badgePaint.textSize + 8f
                    val pillW = textW + 14f
                    val pillCenterY = pt.y - (20f * fit.scale).coerceIn(14f, 30f)
                    val pillTl = Offset(pt.x - pillW * 0.5f, pillCenterY - pillH * 0.5f)
                    val pillR = CornerRadius(pillH * 0.5f, pillH * 0.5f)

                    drawRoundRect(
                        color = CyberPalette.PanelElevated.copy(alpha = 0.88f),
                        topLeft = pillTl,
                        size = Size(pillW, pillH),
                        cornerRadius = pillR,
                    )
                    drawRoundRect(
                        color = accent.copy(alpha = if (isProbed) 0.85f else 0.48f),
                        topLeft = pillTl,
                        size = Size(pillW, pillH),
                        cornerRadius = pillR,
                        style = Stroke(width = 1.3f),
                    )

                    drawContext.canvas.nativeCanvas.drawText(
                        text,
                        pt.x,
                        pillCenterY + badgePaint.textSize * 0.34f,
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

/**
 * Joins connected wire segments per net into polylines and renders them with smooth rounded
 * corner fillets (`cornerPathEffect`) plus glowing energy photons.
 */
private fun DrawScope.drawRoundedNetWires(
    wires: List<WireSegment>,
    fit: FitTransform,
    probedTarget: String?,
    flowPhase: Float,
) {
    val cornerRadius = (14f * fit.scale).coerceIn(8f, 22f)
    val roundedEffect = PathEffect.cornerPathEffect(cornerRadius)

    val byNet = wires.groupBy { it.net }
    for ((net, segments) in byNet) {
        val isThermal = net.startsWith("TH:")
        val isControl = net.startsWith("CTRL:")
        val cleanNet = net.removePrefix("TH:").removePrefix("CTRL:")
        val isProbed = probedTarget != null && probedTarget.equals(cleanNet, ignoreCase = true)
        val wireColor = when {
            net == "GND" -> CyberPalette.TextMuted
            isControl -> CyberPalette.MatrixEmerald.copy(alpha = 0.85f)
            isThermal -> CyberPalette.NeonMagenta.copy(alpha = 0.75f)
            isProbed -> CyberPalette.NeonCyan
            else -> CyberPalette.WireBlue
        }

        val chains = chainSegments(segments)
        for (chain in chains) {
            val path = Path()
            chain.forEachIndexed { idx, gp ->
                val pt = fit.toScreen(gp)
                if (idx == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
            }
            // Outer neon halo with rounded corners
            drawPath(
                path = path,
                color = wireColor.copy(alpha = if (isProbed) 0.36f else 0.18f),
                style = Stroke(
                    width = if (isProbed) 10f else 6f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = roundedEffect,
                ),
            )
            // Crisp core trace with rounded corners
            drawPath(
                path = path,
                color = wireColor,
                style = Stroke(
                    width = if (isProbed) 3.2f else 2.2f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = roundedEffect,
                ),
            )
        }

        // Animated signal photons along active electrical (non-GND, non-thermal, non-control) segments
        if (net != "GND" && !isThermal && !isControl) {
            for (wire in segments) {
                val p1 = fit.toScreen(wire.start)
                val p2 = fit.toScreen(wire.end)
                val px = p1.x + (p2.x - p1.x) * flowPhase
                val py = p1.y + (p2.y - p1.y) * flowPhase
                drawCircle(
                    color = CyberPalette.NeonCyan.copy(alpha = 0.25f),
                    radius = if (isProbed) 8.5f else 5.5f,
                    center = Offset(px, py),
                )
                drawCircle(
                    color = CyberPalette.NeonCyan.copy(alpha = 0.85f),
                    radius = if (isProbed) 4.0f else 2.5f,
                    center = Offset(px, py),
                )
            }
        }
    }
}

private fun chainSegments(segments: List<WireSegment>): List<List<GridPoint>> {
    val remaining = segments.toMutableList()
    val chains = mutableListOf<List<GridPoint>>()
    fun same(a: GridPoint, b: GridPoint) = hypot(a.x - b.x, a.y - b.y) < 1.5f

    while (remaining.isNotEmpty()) {
        val first = remaining.removeAt(0)
        val chain = mutableListOf(first.start, first.end)
        var extended = true
        while (extended) {
            extended = false
            val iter = remaining.iterator()
            while (iter.hasNext()) {
                val seg = iter.next()
                when {
                    same(chain.last(), seg.start) -> {
                        chain.add(seg.end)
                        iter.remove()
                        extended = true
                    }
                    same(chain.last(), seg.end) -> {
                        chain.add(seg.start)
                        iter.remove()
                        extended = true
                    }
                    same(chain.first(), seg.end) -> {
                        chain.add(0, seg.start)
                        iter.remove()
                        extended = true
                    }
                    same(chain.first(), seg.start) -> {
                        chain.add(0, seg.end)
                        iter.remove()
                        extended = true
                    }
                }
            }
        }
        chains += chain
    }
    return chains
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
    val padX = 16f
    val padTop = 28f
    val padBottom = 14f
    val availW = (canvas.width - padX * 2f).coerceAtLeast(80f)
    val availH = (canvas.height - padTop - padBottom).coerceAtLeast(80f)
    val baseScale = min(availW / sceneW, availH / sceneH)
    val s = baseScale * userScale
    val ox = padX + (availW - sceneW * s) * 0.5f + userPan.x
    val oy = padTop + (availH - sceneH * s) * 0.5f + userPan.y
    return FitTransform(s, ox, oy)
}

private fun DrawScope.drawTelemetryGrid() {
    val step = 36f
    var x = 0f
    while (x < size.width) {
        drawLine(CyberPalette.GridLine.copy(alpha = 0.7f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
        x += step
    }
    var y = 0f
    while (y < size.height) {
        drawLine(CyberPalette.GridLine.copy(alpha = 0.7f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        y += step
    }

    // Subtle glowing rounded HUD viewport frame
    val inset = 8f
    drawRoundRect(
        color = CyberPalette.NeonCyan.copy(alpha = 0.22f),
        topLeft = Offset(inset, inset),
        size = Size((size.width - inset * 2f).coerceAtLeast(1f), (size.height - inset * 2f).coerceAtLeast(1f)),
        cornerRadius = CornerRadius(14f, 14f),
        style = Stroke(width = 1.4f),
    )
}

private fun DrawScope.drawPlacedComponent(
    comp: PlacedComponent,
    fit: FitTransform,
    isProbed: Boolean,
    pulsePhase: Float,
    lossWatts: Double?,
    junctionTempC: Double?,
    labelPaint: Paint,
    valuePaint: Paint,
) {
    val pA = fit.toScreen(comp.pinA)
    val pB = fit.toScreen(comp.pinB)
    val center = Offset((pA.x + pB.x) * 0.5f, (pA.y + pB.y) * 0.5f)

    val accent = when {
        isProbed -> CyberPalette.NeonCyan
        comp.spec.kind.isControl() -> CyberPalette.MatrixEmerald
        comp.spec.kind.isThermal() -> CyberPalette.NeonMagenta
        comp.spec.kind is ComponentKind.VoltageSource || comp.spec.kind is ComponentKind.CurrentSource -> CyberPalette.PlasmaAmber
        comp.spec.kind is ComponentKind.Switch || comp.spec.kind is ComponentKind.Mosfet -> CyberPalette.NeonMagenta
        comp.spec.kind is ComponentKind.Diode -> CyberPalette.MatrixEmerald
        comp.spec.kind is ComponentKind.OpAmp -> CyberPalette.Ultraviolet
        else -> CyberPalette.NeonCyan
    }

    drawComponentSymbol(
        kind = comp.spec.kind,
        pinA = pA,
        pinB = pB,
        scale = fit.scale,
        accent = accent,
        isProbed = isProbed,
        pulsePhase = pulsePhase,
    )

    // Component ID & formatted SI value label scaled cleanly for narrow portrait viewports.
    val isVert = comp.orientation == Orientation.VERTICAL
    labelPaint.textAlign = if (isVert) Paint.Align.LEFT else Paint.Align.CENTER
    valuePaint.textAlign = if (isVert) Paint.Align.LEFT else Paint.Align.CENTER
    val labelOffset = if (isVert) {
        Offset(center.x + (26f * fit.scale).coerceIn(16f, 38f), center.y - 4f)
    } else {
        Offset(center.x, center.y - (30f * fit.scale).coerceIn(22f, 44f))
    }
    labelPaint.textSize = (18f * fit.scale).coerceIn(12f, 24f)
    valuePaint.textSize = (14.5f * fit.scale).coerceIn(10.5f, 19f)
    valuePaint.color = accent.toArgb()

    drawContext.canvas.nativeCanvas.drawText(comp.spec.id, labelOffset.x, labelOffset.y, labelPaint)
    val lineStep = (17f * fit.scale).coerceIn(12f, 23f)
    drawContext.canvas.nativeCanvas.drawText(
        SiFormat.formatComponentValue(comp.spec.kind),
        labelOffset.x,
        labelOffset.y + lineStep,
        valuePaint,
    )
    if (lossWatts != null && lossWatts > 0.0) {
        valuePaint.color = CyberPalette.NeonMagenta.toArgb()
        val thermalText = if (junctionTempC != null) {
            "${SiFormat.format(lossWatts, "W", 1)}·${SiFormat.formatTempC(junctionTempC)}"
        } else {
            "P ${SiFormat.format(lossWatts, "W", 2)}"
        }
        drawContext.canvas.nativeCanvas.drawText(
            thermalText,
            labelOffset.x,
            labelOffset.y + lineStep * 2f,
            valuePaint,
        )
    }
    labelPaint.textAlign = Paint.Align.CENTER
    valuePaint.textAlign = Paint.Align.CENTER
}
