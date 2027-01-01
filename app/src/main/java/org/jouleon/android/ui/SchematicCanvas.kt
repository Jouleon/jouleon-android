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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.SiFormat
import org.jouleon.android.bridge.SourceWaveform
import org.jouleon.android.layout.CustomPinPlacement
import org.jouleon.android.layout.CustomWire
import org.jouleon.android.layout.DrawTool
import org.jouleon.android.layout.GridPoint
import org.jouleon.android.layout.Orientation
import org.jouleon.android.layout.PlacedComponent
import org.jouleon.android.layout.SchematicLayout
import org.jouleon.android.layout.SchematicScene
import org.jouleon.android.layout.TouchSchematicEngine
import org.jouleon.android.layout.WireSegment
import org.jouleon.android.ui.FuturisticSymbols.drawComponentSymbol
import org.jouleon.android.ui.FuturisticSymbols.drawRoundedGround
import org.jouleon.android.ui.theme.CyberPalette
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Interactive holographic schematic viewer & finger-touch CAD editor.
 *
 * - **View mode**: 2-finger pinch-zoom & 1/2-finger pan, live photon flow, telemetry voltage/temperature
 *   badges, and tap-to-probe selection.
 * - **Draw mode (`ZEICHNEN`)**: 2-finger pinch-zoom & pan ALWAYS active in every tool; in `WERT`/`MOVE`,
 *   1-finger drag on a component moves it on the snap grid with live wire rubber-banding (and magnetic
 *   pin auto-connect), drag on empty space pans, and tap edits values & nets; 1-finger drag/tap places
 *   components or draws `DRAHT` wires.
 */
@Composable
fun SchematicCanvas(
    circuit: CircuitSpec,
    probedTarget: String?,
    nodeTelemetryVolts: Map<String, Double>,
    deviceLossWatts: Map<String, Double> = emptyMap(),
    deviceJunctionTempsC: Map<String, Double> = emptyMap(),
    isDrawMode: Boolean = false,
    selectedTool: DrawTool = DrawTool.RESISTOR,
    customPlacements: Map<String, CustomPinPlacement> = emptyMap(),
    customWires: List<CustomWire> = emptyList(),
    onProbeSelected: (String) -> Unit,
    onToggleDrawMode: () -> Unit = {},
    onNewEmptySchematic: () -> Unit = {},
    onSelectDrawTool: (DrawTool) -> Unit = {},
    onDrawGestureFinished: (GridPoint, GridPoint) -> Unit = { _, _ -> },
    onDrawTap: (GridPoint, String?) -> Unit = { _, _ -> },
    onMoveComponent: (String, GridPoint) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val scene = remember(circuit, customPlacements, customWires) {
        SchematicLayout.layout(circuit, customPlacements, customWires)
    }

    // Preserve zoom & pan across draw-mode toggles; only reset when switching to another schematic.
    var userScale by remember(circuit.name) { mutableFloatStateOf(1f) }
    var userPan by remember(circuit.name) { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(Size.Zero) }

    // Live finger drag preview points in scene coordinates while drawing or moving a component.
    var dragStartScene by remember(isDrawMode, selectedTool) { mutableStateOf<GridPoint?>(null) }
    var dragCurrentScene by remember(isDrawMode, selectedTool) { mutableStateOf<GridPoint?>(null) }
    var movingCompId by remember(isDrawMode, selectedTool) { mutableStateOf<String?>(null) }
    var moveDeltaScene by remember(isDrawMode, selectedTool) { mutableStateOf<GridPoint?>(null) }

    val currentOnProbeSelected by rememberUpdatedState(onProbeSelected)
    val currentOnDrawGestureFinished by rememberUpdatedState(onDrawGestureFinished)
    val currentOnDrawTap by rememberUpdatedState(onDrawTap)
    val currentOnMoveComponent by rememberUpdatedState(onMoveComponent)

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

    val topReserve = if (isDrawMode) 68f else 28f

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
                .pointerInput(scene, isDrawMode, selectedTool, canvasSize) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (canvasSize.width <= 0f || canvasSize.height <= 0f) return@awaitEachGesture

                        val touchSlop = viewConfiguration.touchSlop
                        val startFit = computeFitTransform(canvasSize, scene.width, scene.height, userScale, userPan, topReserve)
                        val downPos = down.position
                        val downScene = startFit.toScene(downPos)
                        val hitCompAtDown = findHitComponent(downPos, scene, startFit)

                        var isMultiTouch = false
                        var movedPastSlop = false
                        var activeMoveId: String? = null
                        var activeMoveDelta: GridPoint? = null
                        var activeDragStart: GridPoint? = null
                        var activeDragCurrent: GridPoint? = null

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break

                            if (pressed.size >= 2) {
                                // 2-finger pinch-zoom & pan ALWAYS active (View mode AND every Editor tool)
                                if (!isMultiTouch) {
                                    isMultiTouch = true
                                    activeMoveId = null
                                    activeMoveDelta = null
                                    activeDragStart = null
                                    activeDragCurrent = null
                                    movingCompId = null
                                    moveDeltaScene = null
                                    dragStartScene = null
                                    dragCurrentScene = null
                                }
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = true)
                                if (centroid != Offset.Unspecified && (zoom != 1f || pan != Offset.Zero)) {
                                    val oldFit = computeFitTransform(canvasSize, scene.width, scene.height, userScale, userPan, topReserve)
                                    val anchorScene = oldFit.toScene(centroid)
                                    val nextScale = (userScale * zoom).coerceIn(0.5f, 3.5f)
                                    val baseFit = computeFitTransform(canvasSize, scene.width, scene.height, nextScale, Offset.Zero, topReserve)
                                    val unpanned = baseFit.toScreen(anchorScene)
                                    userScale = nextScale
                                    userPan = (centroid + pan) - unpanned
                                }
                                event.changes.forEach { it.consume() }
                            } else if (!isMultiTouch) {
                                val change = pressed.first()
                                val distFromDown = hypot(change.position.x - downPos.x, change.position.y - downPos.y)
                                if (!movedPastSlop && distFromDown > touchSlop) {
                                    movedPastSlop = true
                                }
                                if (movedPastSlop) {
                                    val posDelta = change.positionChange()
                                    if (!isDrawMode) {
                                        userPan += posDelta
                                        change.consume()
                                    } else if (selectedTool == DrawTool.SELECT) {
                                        if (hitCompAtDown != null) {
                                            val curFit = computeFitTransform(canvasSize, scene.width, scene.height, userScale, userPan, topReserve)
                                            val curScene = curFit.toScene(change.position)
                                            val delta = GridPoint(curScene.x - downScene.x, curScene.y - downScene.y)
                                            activeMoveId = hitCompAtDown.spec.id
                                            activeMoveDelta = delta
                                            movingCompId = activeMoveId
                                            moveDeltaScene = delta
                                            change.consume()
                                        } else {
                                            userPan += posDelta
                                            change.consume()
                                        }
                                    } else if (selectedTool == DrawTool.WIRE || selectedTool.isComponent) {
                                        val curFit = computeFitTransform(canvasSize, scene.width, scene.height, userScale, userPan, topReserve)
                                        val curScene = curFit.toScene(change.position)
                                        activeDragStart = downScene
                                        activeDragCurrent = curScene
                                        dragStartScene = downScene
                                        dragCurrentScene = curScene
                                        change.consume()
                                    } else {
                                        // GND / DELETE: dragging pans the canvas smoothly
                                        userPan += posDelta
                                        change.consume()
                                    }
                                }
                            } else {
                                // Smooth transition when lifting one finger of a pinch before the other
                                val change = pressed.first()
                                val posDelta = change.positionChange()
                                if (posDelta != Offset.Zero) {
                                    userPan += posDelta
                                    change.consume()
                                }
                            }
                        }

                        val finishedMoveId = activeMoveId
                        val finishedMoveDelta = activeMoveDelta
                        val finishedDragStart = activeDragStart
                        val finishedDragEnd = activeDragCurrent
                        movingCompId = null
                        moveDeltaScene = null
                        dragStartScene = null
                        dragCurrentScene = null

                        if (isMultiTouch) {
                            return@awaitEachGesture
                        }

                        if (!movedPastSlop) {
                            if (isDrawMode) {
                                currentOnDrawTap(downScene, hitCompAtDown?.spec?.id)
                            } else {
                                val tapFit = computeFitTransform(canvasSize, scene.width, scene.height, userScale, userPan, topReserve)
                                val hitNet = scene.badges
                                    .filterNot { it.isGround }
                                    .minByOrNull { badge ->
                                        val screenPt = tapFit.toScreen(badge.position)
                                        hypot(screenPt.x - downPos.x, screenPt.y - downPos.y)
                                    }
                                if (hitNet != null) {
                                    val d = hypot(
                                        tapFit.toScreen(hitNet.position).x - downPos.x,
                                        tapFit.toScreen(hitNet.position).y - downPos.y,
                                    )
                                    if (d < 56f) {
                                        currentOnProbeSelected(hitNet.net.removePrefix("TH:").removePrefix("CTRL:"))
                                        return@awaitEachGesture
                                    }
                                }
                                if (hitCompAtDown != null) {
                                    currentOnProbeSelected(hitCompAtDown.spec.id)
                                }
                            }
                        } else if (finishedMoveId != null && finishedMoveDelta != null) {
                            currentOnMoveComponent(finishedMoveId, finishedMoveDelta)
                        } else if (finishedDragStart != null && finishedDragEnd != null) {
                            currentOnDrawGestureFinished(finishedDragStart, finishedDragEnd)
                        }
                    }
                },
        ) {
            canvasSize = size
            drawTelemetryGrid(isDrawMode = isDrawMode)

            val fit = computeFitTransform(size, scene.width, scene.height, userScale, userPan, topReserve)

            // Draw CAD magnetic snap grid dots in Draw mode so finger placement is effortless.
            if (isDrawMode) {
                val step = TouchSchematicEngine.GRID_STEP
                var gx = step
                while (gx < scene.width) {
                    var gy = step
                    while (gy < scene.height) {
                        val pt = fit.toScreen(GridPoint(gx, gy))
                        if (pt.x in 10f..(size.width - 10f) && pt.y in topReserve..(size.height - 10f)) {
                            drawCircle(
                                color = CyberPalette.NeonCyan.copy(alpha = 0.24f),
                                radius = 2.0f,
                                center = pt,
                            )
                        }
                        gy += step
                    }
                    gx += step
                }
            }

            if (scene.components.isNotEmpty() || scene.wires.isNotEmpty()) {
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
                    val isBeingMoved = isDrawMode && movingCompId == comp.spec.id
                    drawPlacedComponent(
                        comp = comp,
                        fit = fit,
                        isProbed = isProbed,
                        pulsePhase = pulsePhase,
                        lossWatts = deviceLossWatts[comp.spec.id],
                        junctionTempC = deviceJunctionTempsC[comp.spec.id],
                        labelPaint = labelPaint,
                        valuePaint = valuePaint,
                        dimmed = isBeingMoved,
                    )
                    // Highlight magnetic pin targets in Draw mode
                    if (isDrawMode && !isBeingMoved) {
                        for (pin in listOf(comp.pinA, comp.pinB)) {
                            val sp = fit.toScreen(pin)
                            drawCircle(
                                color = CyberPalette.NeonCyan.copy(alpha = 0.45f),
                                radius = 5.5f,
                                center = sp,
                                style = Stroke(width = 1.4f),
                            )
                        }
                    }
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

            // 5a. Live rubber-band preview while dragging an existing component to move it
            val activeMoveId = movingCompId
            val activeDelta = moveDeltaScene
            if (isDrawMode && activeMoveId != null && activeDelta != null) {
                val movingComp = scene.components.find { it.spec.id == activeMoveId }
                if (movingComp != null) {
                    val curPlacement = CustomPinPlacement(movingComp.pinA, movingComp.pinB)
                    val snappedDelta = TouchSchematicEngine.snapMoveDelta(curPlacement, activeDelta)
                    val newA = GridPoint(movingComp.pinA.x + snappedDelta.x, movingComp.pinA.y + snappedDelta.y)
                    val newB = GridPoint(movingComp.pinB.x + snappedDelta.x, movingComp.pinB.y + snappedDelta.y)
                    val sA = fit.toScreen(newA)
                    val sB = fit.toScreen(newB)

                    // Rubber-band attached wire endpoints orthogonally
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 6f))
                    for (w in scene.wires) {
                        val sAtA = hypot(w.start.x - movingComp.pinA.x, w.start.y - movingComp.pinA.y) <= 2.5f
                        val sAtB = hypot(w.start.x - movingComp.pinB.x, w.start.y - movingComp.pinB.y) <= 2.5f
                        val eAtA = hypot(w.end.x - movingComp.pinA.x, w.end.y - movingComp.pinA.y) <= 2.5f
                        val eAtB = hypot(w.end.x - movingComp.pinB.x, w.end.y - movingComp.pinB.y) <= 2.5f
                        if (sAtA || sAtB || eAtA || eAtB) {
                            val ns = when {
                                sAtA -> newA
                                sAtB -> newB
                                else -> w.start
                            }
                            val ne = when {
                                eAtA -> newA
                                eAtB -> newB
                                else -> w.end
                            }
                            val p1 = fit.toScreen(ns)
                            val p2 = fit.toScreen(ne)
                            val corner = Offset(p2.x, p1.y)
                            val wirePath = Path().apply {
                                moveTo(p1.x, p1.y)
                                lineTo(corner.x, corner.y)
                                lineTo(p2.x, p2.y)
                            }
                            drawPath(
                                path = wirePath,
                                color = CyberPalette.PlasmaAmber.copy(alpha = 0.85f),
                                style = Stroke(width = 2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashEffect),
                            )
                        }
                    }

                    val moveAccent = when {
                        movingComp.spec.kind.isControl() -> CyberPalette.MatrixEmerald
                        movingComp.spec.kind.isThermal() -> CyberPalette.NeonMagenta
                        else -> CyberPalette.NeonCyan
                    }
                    drawComponentSymbol(
                        kind = movingComp.spec.kind,
                        pinA = sA,
                        pinB = sB,
                        scale = fit.scale,
                        accent = moveAccent,
                        isProbed = true,
                        pulsePhase = pulsePhase,
                    )

                    // Magnetic auto-connect halo when a moved pin lands onto another component's pin
                    val otherScene = scene.copy(components = scene.components.filterNot { it.spec.id == activeMoveId })
                    for ((pinGrid, pinScreen) in listOf(newA to sA, newB to sB)) {
                        val willMerge = TouchSchematicEngine.findNearestPin(pinGrid, otherScene, radius = 14f) != null
                        val ringColor = if (willMerge) CyberPalette.MatrixEmerald else moveAccent
                        drawCircle(
                            color = ringColor.copy(alpha = if (willMerge) 0.32f else 0.16f),
                            radius = if (willMerge) 15f else 9f,
                            center = pinScreen,
                        )
                        drawCircle(
                            color = ringColor,
                            radius = if (willMerge) 9.5f else 6.5f,
                            center = pinScreen,
                            style = Stroke(width = if (willMerge) 2.5f else 1.8f),
                        )
                    }
                }
            }

            // 5b. Live rubber-band preview under the user's finger while drawing a wire or new component
            val startSc = dragStartScene
            val endSc = dragCurrentScene
            if (isDrawMode && startSc != null && endSc != null) {
                val snapRadius = if (selectedTool == DrawTool.WIRE) {
                    TouchSchematicEngine.WIRE_SNAP_RADIUS
                } else {
                    TouchSchematicEngine.SNAP_RADIUS
                }
                val snapA = TouchSchematicEngine.findNearestPin(startSc, scene, radius = snapRadius)
                val snapB = TouchSchematicEngine.findNearestPin(endSc, scene, radius = snapRadius)
                if (selectedTool == DrawTool.WIRE) {
                    val p1 = fit.toScreen(snapA?.first ?: TouchSchematicEngine.snapToGrid(startSc))
                    val p2 = fit.toScreen(snapB?.first ?: TouchSchematicEngine.snapToGrid(endSc))
                    val corner = Offset(p2.x, p1.y)
                    val previewPath = Path().apply {
                        moveTo(p1.x, p1.y)
                        lineTo(corner.x, corner.y)
                        lineTo(p2.x, p2.y)
                    }
                    drawPath(
                        path = previewPath,
                        color = CyberPalette.NeonCyan,
                        style = Stroke(
                            width = 3.2f,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)),
                        ),
                    )
                    val c1 = if (snapA != null) CyberPalette.MatrixEmerald else CyberPalette.NeonCyan
                    val c2 = if (snapB != null) CyberPalette.MatrixEmerald else CyberPalette.NeonCyan
                    if (snapA != null) drawCircle(c1.copy(alpha = 0.28f), radius = 14f, center = p1)
                    if (snapB != null) drawCircle(c2.copy(alpha = 0.28f), radius = 14f, center = p2)
                    drawCircle(c1, radius = 7.5f, center = p1, style = Stroke(width = 2.2f))
                    drawCircle(c2, radius = 7.5f, center = p2, style = Stroke(width = 2.2f))
                } else if (selectedTool.isComponent) {
                    val preferVert = selectedTool == DrawTool.VOLTAGE_SOURCE ||
                        selectedTool == DrawTool.CURRENT_SOURCE ||
                        selectedTool == DrawTool.CAPACITOR ||
                        selectedTool == DrawTool.THERMAL_CAPACITOR ||
                        selectedTool == DrawTool.HEAT_SOURCE
                    val (gA, gB) = TouchSchematicEngine.normalizeComponentSpan(
                        snapA?.first ?: startSc,
                        snapB?.first ?: endSc,
                        preferVertical = preferVert,
                    )
                    val sA = fit.toScreen(gA)
                    val sB = fit.toScreen(gB)
                    val previewAccent = when {
                        selectedTool.isControl -> CyberPalette.MatrixEmerald
                        selectedTool.isThermal -> CyberPalette.NeonMagenta
                        else -> CyberPalette.NeonCyan
                    }
                    drawComponentSymbol(
                        kind = previewKindForTool(selectedTool),
                        pinA = sA,
                        pinB = sB,
                        scale = fit.scale,
                        accent = previewAccent.copy(alpha = 0.85f),
                        isProbed = true,
                        pulsePhase = pulsePhase,
                    )
                    val c1 = if (snapA != null) CyberPalette.MatrixEmerald else previewAccent
                    val c2 = if (snapB != null) CyberPalette.MatrixEmerald else previewAccent
                    if (snapA != null) drawCircle(c1.copy(alpha = 0.28f), radius = 14f, center = sA)
                    if (snapB != null) drawCircle(c2.copy(alpha = 0.28f), radius = 14f, center = sB)
                    drawCircle(c1, radius = 8f, center = sA, style = Stroke(width = 2f))
                    drawCircle(c2, radius = 8f, center = sB, style = Stroke(width = 2f))
                }
            }
        }

        val s = LocalAppStrings.current
        val isEn = s.language == AppLanguage.EN
        val isViewTransformed = abs(userScale - 1f) > 0.03f || hypot(userPan.x, userPan.y) > 4f

        // Top HUD bar + optional compact DrawTool palette
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = "${circuit.name.uppercase()} [${circuit.components.size}]",
                    color = CyberPalette.NeonCyan.copy(alpha = 0.88f),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f),
                )

                // 1-tap Reset Zoom/Pan button when the viewport has been zoomed or panned
                if (isViewTransformed) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(CyberPalette.PanelElevated.copy(alpha = 0.92f))
                            .border(1.dp, CyberPalette.PlasmaAmber.copy(alpha = 0.75f), RoundedCornerShape(7.dp))
                            .clickable {
                                userScale = 1f
                                userPan = Offset.Zero
                            }
                            .padding(horizontal = 5.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CenterFocusStrong,
                            contentDescription = s.btnResetViewCd,
                            tint = CyberPalette.PlasmaAmber,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = "${(userScale * 100).toInt()}%",
                            color = CyberPalette.PlasmaAmber,
                            style = MaterialTheme.typography.labelMedium,
                            fontSize = 9.sp,
                        )
                    }
                }

                // New empty schematic button ("NEU" / "NEW")
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(CyberPalette.PanelElevated.copy(alpha = 0.92f))
                        .border(1.dp, CyberPalette.BorderGlow, RoundedCornerShape(7.dp))
                        .clickable(onClick = onNewEmptySchematic)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = s.btnNewCd,
                        tint = CyberPalette.TextPrimary,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = s.btnNew,
                        color = CyberPalette.TextPrimary,
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 9.sp,
                    )
                }

                // Toggle finger-touch Draw Mode ("ZEICHNEN"/"FERTIG" or "DRAW"/"DONE")
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(
                            if (isDrawMode) CyberPalette.NeonCyan else CyberPalette.PanelElevated.copy(alpha = 0.92f),
                        )
                        .border(
                            1.dp,
                            CyberPalette.NeonCyan.copy(alpha = 0.8f),
                            RoundedCornerShape(7.dp),
                        )
                        .clickable(onClick = onToggleDrawMode)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        imageVector = if (isDrawMode) Icons.Rounded.Check else Icons.Rounded.Draw,
                        contentDescription = s.btnDrawCd,
                        tint = if (isDrawMode) CyberPalette.VoidBg else CyberPalette.NeonCyan,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = if (isDrawMode) s.btnDone else s.btnDraw,
                        color = if (isDrawMode) CyberPalette.VoidBg else CyberPalette.NeonCyan,
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 9.sp,
                    )
                }
            }

            if (isDrawMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    DrawTool.entries.forEach { tool ->
                        val active = tool == selectedTool
                        val accent = when {
                            tool == DrawTool.DELETE -> CyberPalette.ErrorRed
                            tool == DrawTool.GND || tool.isControl -> CyberPalette.MatrixEmerald
                            tool.isThermal -> CyberPalette.NeonMagenta
                            else -> CyberPalette.NeonCyan
                        }
                        Text(
                            text = tool.label(isEn),
                            color = if (active) CyberPalette.VoidBg else accent,
                            style = MaterialTheme.typography.labelMedium,
                            fontSize = 10.sp,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(
                                    if (active) accent else CyberPalette.PanelElevated.copy(alpha = 0.92f),
                                )
                                .border(1.dp, accent.copy(alpha = if (active) 1f else 0.55f), RoundedCornerShape(7.dp))
                                .clickable { onSelectDrawTool(tool) }
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }

        if (circuit.components.isEmpty()) {
            Text(
                text = if (isDrawMode) s.emptyDrawHint else s.emptyViewHint,
                color = CyberPalette.TextSecondary,
                fontSize = 11.sp,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 16.dp),
            )
        }

        if (isDrawMode) {
            Text(
                text = "${selectedTool.label(isEn)}: ${selectedTool.hint(isEn)}",
                color = CyberPalette.TextPrimary.copy(alpha = 0.92f),
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 6.dp, start = 12.dp, end = 12.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(CyberPalette.PanelElevated.copy(alpha = 0.90f))
                    .border(1.dp, CyberPalette.NeonCyan.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

private fun previewKindForTool(tool: DrawTool): ComponentKind = when (tool) {
    DrawTool.RESISTOR -> ComponentKind.Resistor(1_000.0)
    DrawTool.CAPACITOR -> ComponentKind.Capacitor(10e-6)
    DrawTool.INDUCTOR -> ComponentKind.Inductor(100e-6)
    DrawTool.VOLTAGE_SOURCE -> ComponentKind.VoltageSource(SourceWaveform.Step(0.0, 12.0))
    DrawTool.CURRENT_SOURCE -> ComponentKind.CurrentSource(SourceWaveform.Dc(0.1))
    DrawTool.DIODE -> ComponentKind.Diode()
    DrawTool.MOSFET -> ComponentKind.Mosfet(50_000.0, 0.5)
    DrawTool.PI_CONTROLLER -> ComponentKind.PiController(12.0)
    DrawTool.THERMAL_RESISTOR -> ComponentKind.ThermalResistor(10.0)
    DrawTool.THERMAL_CAPACITOR -> ComponentKind.ThermalCapacitor(2.0)
    DrawTool.THERMAL_AMBIENT -> ComponentKind.ThermalAmbient(25.0)
    DrawTool.DEVICE_HEAT -> ComponentKind.DeviceHeat("Q1")
    DrawTool.FIXED_TEMP -> ComponentKind.FixedTemperature(60.0)
    DrawTool.HEAT_SOURCE -> ComponentKind.HeatSource(5.0)
    else -> ComponentKind.Resistor(1_000.0)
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
    fun toScene(pt: Offset): GridPoint = GridPoint(
        x = (pt.x - offsetX) / scale.coerceAtLeast(1e-3f),
        y = (pt.y - offsetY) / scale.coerceAtLeast(1e-3f),
    )
}

private fun computeFitTransform(
    canvas: Size,
    sceneW: Float,
    sceneH: Float,
    userScale: Float,
    userPan: Offset,
    padTop: Float = 28f,
): FitTransform {
    val padX = 16f
    val padBottom = 18f
    val availW = (canvas.width - padX * 2f).coerceAtLeast(80f)
    val availH = (canvas.height - padTop - padBottom).coerceAtLeast(80f)
    val baseScale = min(availW / sceneW, availH / sceneH)
    val s = baseScale * userScale
    val ox = padX + (availW - sceneW * s) * 0.5f + userPan.x
    val oy = padTop + (availH - sceneH * s) * 0.5f + userPan.y
    return FitTransform(s, ox, oy)
}

private fun DrawScope.drawTelemetryGrid(isDrawMode: Boolean = false) {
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

    // Subtle glowing rounded HUD viewport frame (stronger accent in finger-drawing mode)
    val inset = 8f
    drawRoundRect(
        color = CyberPalette.NeonCyan.copy(alpha = if (isDrawMode) 0.65f else 0.22f),
        topLeft = Offset(inset, inset),
        size = Size((size.width - inset * 2f).coerceAtLeast(1f), (size.height - inset * 2f).coerceAtLeast(1f)),
        cornerRadius = CornerRadius(14f, 14f),
        style = Stroke(width = if (isDrawMode) 2.0f else 1.4f),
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
    dimmed: Boolean = false,
) {
    val pA = fit.toScreen(comp.pinA)
    val pB = fit.toScreen(comp.pinB)
    val center = Offset((pA.x + pB.x) * 0.5f, (pA.y + pB.y) * 0.5f)

    val baseAccent = when {
        isProbed -> CyberPalette.NeonCyan
        comp.spec.kind.isControl() -> CyberPalette.MatrixEmerald
        comp.spec.kind.isThermal() -> CyberPalette.NeonMagenta
        comp.spec.kind is ComponentKind.VoltageSource || comp.spec.kind is ComponentKind.CurrentSource -> CyberPalette.PlasmaAmber
        comp.spec.kind is ComponentKind.Switch || comp.spec.kind is ComponentKind.Mosfet -> CyberPalette.NeonMagenta
        comp.spec.kind is ComponentKind.Diode -> CyberPalette.MatrixEmerald
        comp.spec.kind is ComponentKind.OpAmp -> CyberPalette.Ultraviolet
        else -> CyberPalette.NeonCyan
    }
    val accent = if (dimmed) baseAccent.copy(alpha = 0.28f) else baseAccent

    drawComponentSymbol(
        kind = comp.spec.kind,
        pinA = pA,
        pinB = pB,
        scale = fit.scale,
        accent = accent,
        isProbed = isProbed && !dimmed,
        pulsePhase = pulsePhase,
    )

    // Component ID & formatted SI value label scaled cleanly for narrow portrait viewports.
    val isVert = comp.orientation == Orientation.VERTICAL
    labelPaint.textAlign = if (isVert) Paint.Align.LEFT else Paint.Align.CENTER
    valuePaint.textAlign = if (isVert) Paint.Align.LEFT else Paint.Align.CENTER
    labelPaint.color = if (dimmed) CyberPalette.TextPrimary.copy(alpha = 0.28f).toArgb() else CyberPalette.TextPrimary.toArgb()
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
    if (lossWatts != null && lossWatts > 0.0 && !dimmed) {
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
    labelPaint.color = CyberPalette.TextPrimary.toArgb()
    labelPaint.textAlign = Paint.Align.CENTER
    valuePaint.textAlign = Paint.Align.CENTER
}

private fun pointToSegmentDistance(p: Offset, a: Offset, b: Offset): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val lenSq = dx * dx + dy * dy
    if (lenSq < 1e-4f) return hypot(p.x - a.x, p.y - a.y)
    val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
    val projX = a.x + t * dx
    val projY = a.y + t * dy
    return hypot(p.x - projX, p.y - projY)
}

private fun findHitComponent(
    tap: Offset,
    scene: SchematicScene,
    fit: FitTransform,
): PlacedComponent? {
    val maxDistPx = maxOf(44f, 26f * fit.scale)
    return scene.components.minByOrNull { comp ->
        pointToSegmentDistance(tap, fit.toScreen(comp.pinA), fit.toScreen(comp.pinB))
    }?.takeIf { comp ->
        pointToSegmentDistance(tap, fit.toScreen(comp.pinA), fit.toScreen(comp.pinB)) < maxDistPx
    }
}
