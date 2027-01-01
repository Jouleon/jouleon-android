package org.jouleon.android.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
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
import org.jouleon.android.bridge.AcOutput
import org.jouleon.android.bridge.DcOutput
import org.jouleon.android.bridge.SiFormat
import org.jouleon.android.bridge.SignalSeries
import org.jouleon.android.bridge.SimulationResponse
import org.jouleon.android.bridge.TransientOutput
import org.jouleon.android.encyclopedia.calculationArticles
import org.jouleon.android.ui.theme.CyberPalette
import kotlin.math.abs
import kotlin.math.log10

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Icon
import org.jouleon.android.bridge.SemiconductorLossOutput

/**
 * Futuristic oscilloscope, Bode plotter, and semiconductor loss breakdown backed by `jouleon-core`.
 */
@Composable
fun SignalPlotter(
    simulation: SimulationResponse?,
    enabledTraces: Set<String>,
    onToggleTrace: (String) -> Unit,
    isPlotFullscreen: Boolean = false,
    onTogglePlotFullscreen: (() -> Unit)? = null,
    showLossesPanel: Boolean = false,
    onToggleLossesPanel: (() -> Unit)? = null,
    junctionTempC: Double = 25.0,
    onSelectJunctionTemp: ((Double) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val s = LocalAppStrings.current
    val losses = simulation?.transient?.semiconductorLosses
    val articles = calculationArticles(simulation, showLossesPanel)
    var showArticles by rememberSaveable { mutableStateOf(false) }

    if (showArticles) {
        EncyclopediaDialog(steps = articles, onDismiss = { showArticles = false })
    }

    Column(
        modifier = modifier
            .background(CyberPalette.PanelSurface)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        if (onTogglePlotFullscreen != null || losses != null || articles.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = when {
                        showLossesPanel && losses != null -> s.plotHeaderLosses
                        simulation?.transient?.thermalTraces?.isNotEmpty() == true &&
                            simulation.transient.nodeVoltages.isEmpty() -> s.plotHeaderThermal
                        simulation?.transient?.controlActive == true -> s.plotHeaderPiActive
                        isPlotFullscreen -> s.plotHeaderFullscreen
                        else -> s.plotHeaderSignal
                    },
                    color = when {
                        simulation?.transient?.thermalTraces?.isNotEmpty() == true &&
                            simulation.transient.nodeVoltages.isEmpty() -> CyberPalette.PlasmaAmber
                        simulation?.transient?.controlActive == true && !showLossesPanel -> CyberPalette.MatrixEmerald
                        else -> CyberPalette.NeonCyan
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (losses != null && onToggleLossesPanel != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(
                                    if (showLossesPanel) CyberPalette.NeonMagenta else CyberPalette.PanelElevated,
                                )
                                .border(
                                    1.dp,
                                    CyberPalette.NeonMagenta.copy(alpha = 0.75f),
                                    RoundedCornerShape(7.dp),
                                )
                                .clickable(onClick = onToggleLossesPanel)
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = s.plotHeaderLosses,
                                tint = if (showLossesPanel) CyberPalette.VoidBg else CyberPalette.NeonMagenta,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = SiFormat.format(losses.totalW, "W", 2),
                                color = if (showLossesPanel) CyberPalette.VoidBg else CyberPalette.NeonMagenta,
                                style = MaterialTheme.typography.labelMedium,
                                fontSize = 10.sp,
                                maxLines = 1,
                            )
                        }
                    }

                    if (articles.isNotEmpty()) {
                        // Explains the calculation behind what is shown.
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                            contentDescription = s.encyclopediaOpen,
                            tint = CyberPalette.NeonCyan,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(CyberPalette.PanelElevated)
                                .border(1.dp, CyberPalette.NeonCyan.copy(alpha = 0.7f), RoundedCornerShape(7.dp))
                                .clickable { showArticles = true }
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                                .size(15.dp),
                        )
                    }

                    if (onTogglePlotFullscreen != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(
                                    if (isPlotFullscreen) CyberPalette.NeonCyan else CyberPalette.PanelElevated,
                                )
                                .border(1.dp, CyberPalette.NeonCyan.copy(alpha = 0.7f), RoundedCornerShape(7.dp))
                                .clickable(onClick = onTogglePlotFullscreen)
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = if (isPlotFullscreen) Icons.Rounded.CloseFullscreen else Icons.Rounded.OpenInFull,
                                contentDescription = if (isPlotFullscreen) s.btnSplit else s.btnPlotOnly,
                                tint = if (isPlotFullscreen) CyberPalette.VoidBg else CyberPalette.NeonCyan,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = if (isPlotFullscreen) s.btnSplit else s.btnPlotOnly,
                                color = if (isPlotFullscreen) CyberPalette.VoidBg else CyberPalette.NeonCyan,
                                style = MaterialTheme.typography.labelMedium,
                                fontSize = 10.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        when {
            simulation == null -> EmptyPlotPlaceholder(s.awaitingSim)
            !simulation.ok -> EmptyPlotPlaceholder(
                message = "${s.solverErrorPrefix} ${simulation.error ?: "unknown"}",
                isError = true,
            )
            showLossesPanel -> {
                if (losses != null) {
                    SemiconductorLossBoard(
                        losses = losses,
                        selectedTj = junctionTempC,
                        onSelectTj = onSelectJunctionTemp,
                    )
                } else {
                    EmptyPlotPlaceholder(s.noSemiconductorsMsg)
                }
            }
            simulation.transient != null -> TransientOscilloscope(
                output = simulation.transient,
                enabledTraces = enabledTraces,
                onToggleTrace = onToggleTrace,
                diagnosticsTag = simulation.diagnostics?.let {
                    "${it.steps} STEPS · ${it.events} EV"
                }.orEmpty(),
            )
            simulation.ac != null -> AcBodePlotter(
                output = simulation.ac,
                enabledTraces = enabledTraces,
                onToggleTrace = onToggleTrace,
            )
            simulation.dc != null -> DcTelemetryBoard(output = simulation.dc)
            else -> EmptyPlotPlaceholder(s.noWaveformData)
        }
    }
}

@Composable
private fun SemiconductorLossBoard(
    losses: SemiconductorLossOutput,
    selectedTj: Double,
    onSelectTj: ((Double) -> Unit)?,
) {
    val s = LocalAppStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(10.dp))
            .background(CyberPalette.VoidBg)
            .border(1.dp, CyberPalette.BorderGlow, RoundedCornerShape(10.dp))
            .verticalScroll(rememberScrollState())
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        // Thermal warning banner (e.g. thermal runaway or elevated T_j)
        losses.warning?.let { warn ->
            Text(
                text = "⚠ $warn",
                color = CyberPalette.ErrorRed,
                style = MaterialTheme.typography.labelMedium,
                fontSize = 10.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(CyberPalette.ErrorRed.copy(alpha = 0.14f))
                    .border(1.dp, CyberPalette.ErrorRed.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        // Summary strip + T_j quick selector (or coupled T_amb badge when thermal network is active)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TelemetryMini("P_SEMI", SiFormat.format(losses.totalW, "W", 2))
                TelemetryMini("P_IN", SiFormat.format(losses.pSourcesW, "W", 2))
                if (losses.coupled) {
                    TelemetryMini("T_AMB", SiFormat.formatTempC(losses.tAmbientC ?: 25.0))
                } else {
                    TelemetryMini("T_J", "${losses.tJC.toInt()} °C")
                }
            }
            if (losses.coupled) {
                Text(
                    text = s.badgeCoupled,
                    color = CyberPalette.VoidBg,
                    style = MaterialTheme.typography.labelMedium,
                    fontSize = 9.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(CyberPalette.NeonMagenta)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            } else if (onSelectTj != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf(25.0, 75.0, 100.0, 125.0).forEach { tj ->
                        val active = abs(selectedTj - tj) < 1.0
                        Text(
                            text = "${tj.toInt()}°",
                            color = if (active) CyberPalette.VoidBg else CyberPalette.TextSecondary,
                            style = MaterialTheme.typography.labelMedium,
                            fontSize = 9.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (active) CyberPalette.NeonCyan else CyberPalette.PanelElevated)
                                .border(
                                    1.dp,
                                    if (active) CyberPalette.NeonCyan else CyberPalette.BorderGlow,
                                    RoundedCornerShape(6.dp),
                                )
                                .clickable { onSelectTj(tj) }
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }

        // All solved thermal node temperatures (e.g. T(HS), T(CP), T(Q1), T(D1)) from jouleon-core
        if (losses.thermalNodes.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                losses.thermalNodes.forEach { node ->
                    Text(
                        text = "T(${node.name}) ${SiFormat.formatTempC(node.value)}",
                        color = CyberPalette.NeonMagenta,
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 10.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(CyberPalette.PanelElevated)
                            .border(1.dp, CyberPalette.NeonMagenta.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }
        }

        // Legend
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LossLegendDot("Leitung (P_cond)", CyberPalette.NeonCyan)
            LossLegendDot("Schalt / Recovery (P_sw)", CyberPalette.NeonMagenta)
        }

        val maxDev = (losses.devices.maxOfOrNull { it.totalW } ?: 1.0).coerceAtLeast(1e-6)
        losses.devices.forEach { dev ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(CyberPalette.PanelElevated)
                    .border(1.dp, CyberPalette.BorderGlow, RoundedCornerShape(8.dp))
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${dev.id} · ${dev.kind}",
                        color = CyberPalette.TextPrimary,
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 11.sp,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        dev.tJC.let { tj ->
                            val tempColor = when {
                                tj >= 125.0 -> CyberPalette.ErrorRed
                                tj >= 90.0 -> CyberPalette.NeonMagenta
                                else -> CyberPalette.MatrixEmerald
                            }
                            Text(
                                text = "T_j ${SiFormat.formatTempC(tj)}",
                                color = tempColor,
                                style = MaterialTheme.typography.labelMedium,
                                fontSize = 10.sp,
                            )
                        }
                        Text(
                            text = "Σ ${SiFormat.format(dev.totalW, "W", 2)}",
                            color = CyberPalette.NeonCyan,
                            style = MaterialTheme.typography.labelMedium,
                            fontSize = 11.sp,
                        )
                    }
                }

                // Stacked proportional bar (conduction + switching)
                val condFrac = (dev.conductionW / maxDev).toFloat().coerceIn(0f, 1f)
                val swFrac = (dev.switchingW / maxDev).toFloat().coerceIn(0f, 1f - condFrac)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(CyberPalette.VoidBg),
                ) {
                    if (condFrac > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight(condFrac)
                                .height(7.dp)
                                .background(CyberPalette.NeonCyan),
                        )
                    }
                    if (swFrac > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight(swFrac)
                                .height(7.dp)
                                .background(CyberPalette.NeonMagenta),
                        )
                    }
                    val rem = (1f - condFrac - swFrac).coerceAtLeast(0f)
                    if (rem > 0.005f) {
                        Spacer(Modifier.weight(rem))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${s.labelConduction} ${SiFormat.format(dev.conductionW, "W", 2)}",
                        color = CyberPalette.TextSecondary,
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 10.sp,
                    )
                    Text(
                        text = "${s.labelSwitching} ${SiFormat.format(dev.switchingW, "W", 2)}",
                        color = CyberPalette.TextSecondary,
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 10.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun LossLegendDot(label: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            color = CyberPalette.TextSecondary,
            style = MaterialTheme.typography.labelMedium,
            fontSize = 10.sp,
        )
    }
}

@Composable
private fun EmptyPlotPlaceholder(message: String, isError: Boolean = false) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CyberPalette.VoidBg, RoundedCornerShape(10.dp))
            .border(
                1.dp,
                if (isError) CyberPalette.ErrorRed.copy(alpha = 0.6f) else CyberPalette.BorderGlow,
                RoundedCornerShape(10.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            color = if (isError) CyberPalette.ErrorRed else CyberPalette.TextSecondary,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun ColumnScope.TransientOscilloscope(
    output: TransientOutput,
    enabledTraces: Set<String>,
    onToggleTrace: (String) -> Unit,
    diagnosticsTag: String,
) {
    val allSeries = remember(output) {
        output.nodeVoltages + output.elementCurrents + output.controlSignals + output.thermalTraces
    }
    val activeSeries = remember(allSeries, enabledTraces) {
        val selected = allSeries.filter { it.label in enabledTraces || it.target in enabledTraces }
        selected.ifEmpty {
            output.nodeVoltages.take(2)
                .ifEmpty { output.thermalTraces.take(3) }
                .ifEmpty { allSeries.take(2) }
        }
    }

    var cursorFrac by remember(output) { mutableStateOf<Float?>(null) }

    // Header bar: trace selector pills + solver badge
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "SCOPE",
            color = CyberPalette.NeonCyan,
            style = MaterialTheme.typography.labelMedium,
            fontSize = 10.sp,
        )
        allSeries.forEachIndexed { idx, s ->
            val color = CyberPalette.TraceColors[idx % CyberPalette.TraceColors.size]
            val active = activeSeries.any { it.label == s.label }
            TracePill(
                label = s.label,
                color = color,
                active = active,
                onClick = { onToggleTrace(s.label) },
            )
        }
        if (diagnosticsTag.isNotEmpty()) {
            Spacer(Modifier.size(4.dp))
            Text(
                text = diagnosticsTag,
                color = CyberPalette.TextMuted,
                style = MaterialTheme.typography.labelMedium,
                fontSize = 10.sp,
            )
        }
    }

    Spacer(Modifier.height(6.dp))

    // Oscilloscope Canvas with touch crosshair
    val axisPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CyberPalette.TextSecondary.toArgb()
            textSize = 24f
            typeface = Typeface.MONOSPACE
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(CyberPalette.VoidBg)
            .border(1.dp, CyberPalette.BorderGlow, RoundedCornerShape(10.dp)),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(output) {
                    detectTapGestures { offset ->
                        cursorFrac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    }
                }
                .pointerInput(output) {
                    detectDragGestures(
                        onDragEnd = {},
                        onDrag = { change, _ ->
                            cursorFrac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        },
                    )
                },
        ) {
            val leftPad = 68f
            val rightPad = 14f
            val topPad = 18f
            val bottomPad = 32f
            val plotW = (size.width - leftPad - rightPad).coerceAtLeast(10f)
            val plotH = (size.height - topPad - bottomPad).coerceAtLeast(10f)

            drawScopeGrid(leftPad, topPad, plotW, plotH)

            val tMax = output.tStop.coerceAtLeast(1e-12)
            var yMin = activeSeries.minOfOrNull { it.min } ?: -1.0
            var yMax = activeSeries.maxOfOrNull { it.max } ?: 1.0
            val span = yMax - yMin
            if (span < 1e-9) {
                yMin -= 1.0
                yMax += 1.0
            } else {
                yMin -= span * 0.1
                yMax += span * 0.1
            }

            // Y axis labels
            val unit = activeSeries.firstOrNull()?.unit ?: "V"
            axisPaint.textAlign = Paint.Align.RIGHT
            for (i in 0..4) {
                val frac = i / 4f
                val v = yMax - frac * (yMax - yMin)
                val y = topPad + frac * plotH
                drawContext.canvas.nativeCanvas.drawText(
                    SiFormat.format(v, unit, 1),
                    leftPad - 8f,
                    y + 7f,
                    axisPaint,
                )
            }
            // X axis time ticks
            axisPaint.textAlign = Paint.Align.CENTER
            for (i in 0..4) {
                val frac = i / 4f
                val t = frac * tMax
                val x = leftPad + frac * plotW
                drawContext.canvas.nativeCanvas.drawText(
                    SiFormat.format(t, "s", 1),
                    x,
                    topPad + plotH + 24f,
                    axisPaint,
                )
            }

            // Zero reference line if visible
            if (yMin < 0.0 && yMax > 0.0) {
                val y0 = topPad + ((yMax - 0.0) / (yMax - yMin)).toFloat() * plotH
                drawLine(
                    color = CyberPalette.GridMajor,
                    start = Offset(leftPad, y0),
                    end = Offset(leftPad + plotW, y0),
                    strokeWidth = 1.6f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                )
            }

            // Draw glowing traces
            activeSeries.forEach { series ->
                val colorIdx = allSeries.indexOfFirst { it.label == series.label }.coerceAtLeast(0)
                val color = CyberPalette.TraceColors[colorIdx % CyberPalette.TraceColors.size]
                drawWaveformSeries(series, color, tMax, yMin, yMax, leftPad, topPad, plotW, plotH)
            }

            // Interactive touch crosshair
            cursorFrac?.let { cf ->
                val cx = leftPad + ((cf * size.width - leftPad) / plotW).coerceIn(0f, 1f) * plotW
                drawLine(
                    color = Color.White.copy(alpha = 0.6f),
                    start = Offset(cx, topPad),
                    end = Offset(cx, topPad + plotH),
                    strokeWidth = 1.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
                )
                val tCursor = ((cx - leftPad) / plotW).toDouble() * tMax
                activeSeries.forEach { series ->
                    val colorIdx = allSeries.indexOfFirst { it.label == series.label }.coerceAtLeast(0)
                    val color = CyberPalette.TraceColors[colorIdx % CyberPalette.TraceColors.size]
                    val v = sampleAt(series, tCursor)
                    val cy = topPad + ((yMax - v) / (yMax - yMin)).toFloat().coerceIn(0f, 1f) * plotH
                    drawCircle(color.copy(alpha = 0.35f), radius = 10f, center = Offset(cx, cy))
                    drawCircle(color, radius = 4.5f, center = Offset(cx, cy))
                }
            }
        }

        // Cursor HUD readout pill
        val tCursor = cursorFrac?.let { it.toDouble() * output.tStop }
        if (tCursor != null && activeSeries.isNotEmpty()) {
            val readout = buildString {
                append("t=")
                append(SiFormat.format(tCursor, "s", 2))
                activeSeries.take(2).forEach { s ->
                    append(" · ")
                    append(s.label)
                    append("=")
                    append(SiFormat.format(sampleAt(s, tCursor), s.unit, 2))
                }
            }
            Text(
                text = readout,
                color = CyberPalette.NeonCyan,
                style = MaterialTheme.typography.labelMedium,
                fontSize = 10.sp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .background(CyberPalette.PanelElevated.copy(alpha = 0.9f), RoundedCornerShape(6.dp))
                    .border(1.dp, CyberPalette.NeonCyan.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }

    // Compact live telemetry footer for primary trace (RMS / Min / Max from jouleon-core)
    activeSeries.firstOrNull()?.let { primary ->
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TelemetryMini("MIN", SiFormat.format(primary.min, primary.unit, 2))
            TelemetryMini("MAX", SiFormat.format(primary.max, primary.unit, 2))
            TelemetryMini("MEAN", SiFormat.format(primary.mean, primary.unit, 2))
            TelemetryMini("RMS", SiFormat.format(primary.rms, primary.unit, 2))
        }
    }
}

@Composable
private fun ColumnScope.AcBodePlotter(
    output: AcOutput,
    enabledTraces: Set<String>,
    onToggleTrace: (String) -> Unit,
) {
    val active = remember(output, enabledTraces) {
        val sel = output.nodeBode.filter { it.label in enabledTraces || it.target in enabledTraces }
        sel.ifEmpty {
            output.nodeBode.filter { it.target == "OUT" }.ifEmpty { output.nodeBode.take(2) }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("BODE", color = CyberPalette.PlasmaAmber, style = MaterialTheme.typography.labelMedium, fontSize = 10.sp)
        output.nodeBode.forEachIndexed { idx, b ->
            val color = CyberPalette.TraceColors[idx % CyberPalette.TraceColors.size]
            TracePill(
                label = b.label,
                color = color,
                active = active.any { it.label == b.label },
                onClick = { onToggleTrace(b.label) },
            )
        }
        active.firstOrNull()?.fMinus3DbHz?.let { fc ->
            Text(
                text = "f-3dB ≈ ${SiFormat.format(fc, "Hz", 1)}",
                color = CyberPalette.MatrixEmerald,
                style = MaterialTheme.typography.labelMedium,
                fontSize = 10.sp,
            )
        }
    }

    Spacer(Modifier.height(6.dp))

    val axisPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CyberPalette.TextSecondary.toArgb()
            textSize = 22f
            typeface = Typeface.MONOSPACE
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(CyberPalette.VoidBg)
            .border(1.dp, CyberPalette.BorderGlow, RoundedCornerShape(10.dp)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val freqs = output.frequencies
            if (freqs.size < 2) return@Canvas
            val logMin = log10(freqs.first().coerceAtLeast(1e-6))
            val logMax = log10(freqs.last().coerceAtLeast(freqs.first() * 1.1))
            val logSpan = (logMax - logMin).coerceAtLeast(1e-6)

            val leftPad = 68f
            val rightPad = 14f
            val topPad = 16f
            val bottomPad = 28f
            val plotW = (size.width - leftPad - rightPad).coerceAtLeast(10f)
            val totalH = (size.height - topPad - bottomPad).coerceAtLeast(20f)
            val magH = totalH * 0.56f
            val gap = 14f
            val phaseTop = topPad + magH + gap
            val phaseH = (totalH - magH - gap).coerceAtLeast(10f)

            drawScopeGrid(leftPad, topPad, plotW, magH)
            drawScopeGrid(leftPad, phaseTop, plotW, phaseH)

            val dbMax = (active.flatMap { it.magDb }.maxOrNull() ?: 0.0).coerceAtLeast(0.0) + 6.0
            val dbMin = (active.flatMap { it.magDb }.minOrNull() ?: -40.0).coerceAtLeast(-80.0) - 6.0
            val dbSpan = (dbMax - dbMin).coerceAtLeast(10.0)

            axisPaint.textAlign = Paint.Align.RIGHT
            drawContext.canvas.nativeCanvas.drawText("${dbMax.toInt()}dB", leftPad - 6f, topPad + 12f, axisPaint)
            drawContext.canvas.nativeCanvas.drawText("${dbMin.toInt()}dB", leftPad - 6f, topPad + magH, axisPaint)
            drawContext.canvas.nativeCanvas.drawText("+90°", leftPad - 6f, phaseTop + 12f, axisPaint)
            drawContext.canvas.nativeCanvas.drawText("-180°", leftPad - 6f, phaseTop + phaseH, axisPaint)

            // Frequency tick labels
            axisPaint.textAlign = Paint.Align.CENTER
            for (i in 0..4) {
                val frac = i / 4.0
                val f = Math.pow(10.0, logMin + frac * logSpan)
                val x = leftPad + (frac * plotW).toFloat()
                drawContext.canvas.nativeCanvas.drawText(
                    SiFormat.format(f, "Hz", 0),
                    x,
                    size.height - 6f,
                    axisPaint,
                )
            }

            active.forEach { bode ->
                val idx = output.nodeBode.indexOfFirst { it.label == bode.label }.coerceAtLeast(0)
                val color = CyberPalette.TraceColors[idx % CyberPalette.TraceColors.size]
                val magPath = Path()
                val phasePath = Path()
                freqs.forEachIndexed { k, f ->
                    val x = leftPad + (((log10(f.coerceAtLeast(1e-6)) - logMin) / logSpan).toFloat()) * plotW
                    val yMag = topPad + ((dbMax - bode.magDb[k].coerceIn(dbMin, dbMax)) / dbSpan).toFloat() * magH
                    val yPhase = phaseTop + ((180.0 - bode.phaseDeg[k].coerceIn(-180.0, 180.0)) / 360.0).toFloat() * phaseH
                    if (k == 0) {
                        magPath.moveTo(x, yMag)
                        phasePath.moveTo(x, yPhase)
                    } else {
                        magPath.lineTo(x, yMag)
                        phasePath.lineTo(x, yPhase)
                    }
                }
                drawPath(magPath, color.copy(alpha = 0.28f), style = Stroke(width = 7f, cap = StrokeCap.Round))
                drawPath(magPath, color, style = Stroke(width = 2.6f, cap = StrokeCap.Round))
                drawPath(phasePath, color.copy(alpha = 0.75f), style = Stroke(width = 2.0f, cap = StrokeCap.Round))
            }
        }
    }
}

@Composable
private fun DcTelemetryBoard(output: DcOutput) {
    val s = LocalAppStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CyberPalette.VoidBg, RoundedCornerShape(10.dp))
            .border(1.dp, CyberPalette.BorderGlow, RoundedCornerShape(10.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = s.dcBoardTitle,
            color = CyberPalette.MatrixEmerald,
            style = MaterialTheme.typography.labelMedium,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            output.nodeVoltages.forEach { n ->
                DcMetricCard(title = "V(${n.name})", value = SiFormat.format(n.value, n.unit, 3), accent = CyberPalette.NeonCyan)
            }
            output.branchCurrents.forEach { b ->
                DcMetricCard(title = "I(${b.name})", value = SiFormat.format(b.value, b.unit, 3), accent = CyberPalette.PlasmaAmber)
            }
            output.thermalNodes.forEach { t ->
                DcMetricCard(title = "T(${t.name})", value = SiFormat.formatTempC(t.value), accent = CyberPalette.NeonMagenta)
            }
        }
    }
}

@Composable
private fun DcMetricCard(title: String, value: String, accent: Color) {
    Column(
        modifier = Modifier
            .background(CyberPalette.PanelElevated, RoundedCornerShape(8.dp))
            .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(title, color = CyberPalette.TextSecondary, style = MaterialTheme.typography.labelMedium, fontSize = 10.sp)
        Text(value, color = accent, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun TracePill(
    label: String,
    color: Color,
    active: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) color.copy(alpha = 0.16f) else CyberPalette.PanelElevated)
            .border(1.dp, if (active) color else CyberPalette.BorderGlow, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (active) color else CyberPalette.TextMuted),
        )
        Text(
            text = label,
            color = if (active) color else CyberPalette.TextSecondary,
            style = MaterialTheme.typography.labelMedium,
            fontSize = 10.sp,
        )
    }
}

@Composable
private fun TelemetryMini(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = CyberPalette.TextMuted, style = MaterialTheme.typography.labelMedium, fontSize = 10.sp)
        Text(value, color = CyberPalette.TextPrimary, style = MaterialTheme.typography.labelMedium, fontSize = 10.sp)
    }
}

private fun DrawScope.drawScopeGrid(left: Float, top: Float, w: Float, h: Float) {
    for (i in 0..8) {
        val x = left + w * (i / 8f)
        drawLine(CyberPalette.GridLine, Offset(x, top), Offset(x, top + h), strokeWidth = 1f)
    }
    for (i in 0..4) {
        val y = top + h * (i / 4f)
        drawLine(CyberPalette.GridLine, Offset(left, y), Offset(left + w, y), strokeWidth = 1f)
    }
}

private fun DrawScope.drawWaveformSeries(
    series: SignalSeries,
    color: Color,
    tMax: Double,
    yMin: Double,
    yMax: Double,
    leftPad: Float,
    topPad: Float,
    plotW: Float,
    plotH: Float,
) {
    val n = minOf(series.times.size, series.values.size)
    if (n < 2) return
    val ySpan = (yMax - yMin).coerceAtLeast(1e-12)

    val linePath = Path()
    val fillPath = Path()
    for (i in 0 until n) {
        val x = leftPad + (series.times[i] / tMax).toFloat().coerceIn(0f, 1f) * plotW
        val y = topPad + ((yMax - series.values[i]) / ySpan).toFloat().coerceIn(0f, 1f) * plotH
        if (i == 0) {
            linePath.moveTo(x, y)
            fillPath.moveTo(x, topPad + plotH)
            fillPath.lineTo(x, y)
        } else {
            linePath.lineTo(x, y)
            fillPath.lineTo(x, y)
        }
    }
    val lastX = leftPad + (series.times[n - 1] / tMax).toFloat().coerceIn(0f, 1f) * plotW
    fillPath.lineTo(lastX, topPad + plotH)
    fillPath.close()

    drawPath(
        path = fillPath,
        brush = Brush.verticalGradient(
            colors = listOf(color.copy(alpha = 0.16f), Color.Transparent),
            startY = topPad,
            endY = topPad + plotH,
        ),
    )
    // Neon outer glow
    drawPath(
        path = linePath,
        color = color.copy(alpha = 0.28f),
        style = Stroke(width = 7f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    // Sharp core trace
    drawPath(
        path = linePath,
        color = color,
        style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

private fun sampleAt(series: SignalSeries, t: Double): Double {
    val n = minOf(series.times.size, series.values.size)
    if (n == 0) return 0.0
    var bestIdx = 0
    var bestDist = abs(series.times[0] - t)
    for (i in 1 until n) {
        val d = abs(series.times[i] - t)
        if (d < bestDist) {
            bestDist = d
            bestIdx = i
        }
    }
    return series.values[bestIdx]
}
