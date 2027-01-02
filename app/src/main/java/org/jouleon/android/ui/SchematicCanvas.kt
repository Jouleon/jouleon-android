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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentCurrent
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
import org.jouleon.android.layout.WireEdit
import org.jouleon.android.layout.WireEditor
import org.jouleon.android.layout.WireFlow
import org.jouleon.android.layout.WireSegment
import org.jouleon.android.ui.FuturisticSymbols.drawComponentSymbol
import org.jouleon.android.ui.FuturisticSymbols.drawRoundedGround
import org.jouleon.android.ui.theme.CyberPalette

/**
 * Interactive holographic schematic viewer & finger-touch CAD editor.
 *
 * - **View mode**: 2-finger pinch-zoom & 1/2-finger pan, dots that run with the calculated current, telemetry voltage/temperature
 *   badges, and tap-to-probe selection.
 * - **Draw mode (`ZEICHNEN`)**: 2-finger pinch-zoom & pan ALWAYS active in every tool; with the finger tool,
 *   1-finger drag on a component moves it on the snap grid with live wire rubber-banding (and magnetic
 *   pin auto-connect), drag on empty space pans, and tap edits values & nets; 1-finger drag/tap places
 *   components or draws wires. A wire can be dragged, flipped with a tap and deleted ([WireEditor]).
 */
@Composable
fun SchematicCanvas(
    circuit: CircuitSpec,
    probedTarget: String?,
    nodeTelemetryVolts: Map<String, Double>,
    deviceLossWatts: Map<String, Double> = emptyMap(),
    deviceJunctionTempsC: Map<String, Double> = emptyMap(),
    componentCurrents: List<ComponentCurrent> = emptyList(),
    isDrawMode: Boolean = false,
    selectedTool: DrawTool = DrawTool.RESISTOR,
    customPlacements: Map<String, CustomPinPlacement> = emptyMap(),
    customWires: List<CustomWire> = emptyList(),
    onProbeSelected: (String) -> Unit,
    onToggleDrawMode: () -> Unit = {},
    onNewEmptySchematic: () -> Unit = {},
    onUndo: () -> Unit = {},
    onSelectDrawTool: (DrawTool) -> Unit = {},
    onDrawGestureFinished: (GridPoint, GridPoint, Float) -> Unit = { _, _, _ -> },
    onDrawTap: (GridPoint, String?) -> Unit = { _, _ -> },
    onMoveComponent: (String, GridPoint) -> Unit = { _, _ -> },
    onWireEdit: (WireEdit) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scene = remember(circuit, customPlacements, customWires) {
        SchematicLayout.layout(circuit, customPlacements, customWires)
    }

    val flow = remember(scene, componentCurrents) {
        WireFlow.of(scene, componentCurrents.associate { it.id to it.slicesA })
    }

    // Preserve zoom & pan across draw-mode toggles; only reset when switching to another schematic.
    var userScale by remember(circuit.name) { mutableFloatStateOf(1f) }
    var userPan by remember(circuit.name) { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(Size.Zero) }

    // Live finger drag preview points in scene coordinates while drawing or moving a component.
    var dragStartScene by remember(isDrawMode, selectedTool) { mutableStateOf<GridPoint?>(null) }
    var dragCurrentScene by remember(isDrawMode, selectedTool) { mutableStateOf<GridPoint?>(null) }
    var movingCompId by remember(isDrawMode, selectedTool) { mutableStateOf<String?>(null) }
    // Twice the area between the way of the finger and the straight line: the side for the corner of a wire.
    var dragBend by remember(isDrawMode, selectedTool) { mutableFloatStateOf(0f) }
    var movingWire by remember(isDrawMode, selectedTool) { mutableStateOf<WireEdit.Move?>(null) }
    var moveDeltaScene by remember(isDrawMode, selectedTool) { mutableStateOf<GridPoint?>(null) }

    // The preview is the edit itself, calculated but not applied. Only a new finger position recalculates it.
    val movePlan by remember(scene, isDrawMode, selectedTool) {
        derivedStateOf {
            val id = movingCompId
            val delta = moveDeltaScene
            if (id == null || delta == null) {
                null
            } else {
                TouchSchematicEngine.movedPlacement(scene, id, delta)?.let { TouchSchematicEngine.planMove(circuit, scene, id, it) }
            }
        }
    }
    val wireMovePreview by remember(scene, isDrawMode, selectedTool) {
        derivedStateOf { movingWire?.let { WireEditor.apply(circuit, scene, customPlacements, customWires, it) } }
    }
    val wirePreview by remember(scene, isDrawMode, selectedTool) {
        derivedStateOf {
            val start = dragStartScene
            val end = dragCurrentScene
            if (!isDrawMode || selectedTool != DrawTool.WIRE || start == null || end == null) {
                null
            } else {
                TouchSchematicEngine.wireEnds(scene, start, end) to
                    TouchSchematicEngine.connectWire(circuit, scene, customPlacements, customWires, start, end, dragBend)
            }
        }
    }

    val currentOnProbeSelected by rememberUpdatedState(onProbeSelected)
    val currentOnDrawGestureFinished by rememberUpdatedState(onDrawGestureFinished)
    val currentOnDrawTap by rememberUpdatedState(onDrawTap)
    val currentOnWireEdit by rememberUpdatedState(onWireEdit)
    val currentOnMoveComponent by rememberUpdatedState(onMoveComponent)

    val infiniteTransition = rememberInfiniteTransition(label = "currentReplay")
    val replay by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = REPLAY_MS, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "replay",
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

    // The drawing starts below the header and, in draw mode, ends above the hint line.
    var headerHeightPx by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val topReserve = headerHeightPx + with(density) { 12.dp.toPx() }
    // Height of the highest tool hint so far, so that the sheet does not jump with each tool.
    var hintHeightPx by remember { mutableFloatStateOf(0f) }
    val hintBottom = with(density) { max(22.dp.toPx(), hintHeightPx).toDp() + 12.dp }
    val bottomReserve = with(density) { (if (isDrawMode) hintBottom else 8.dp).toPx() }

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
                .onSizeChanged { canvasSize = Size(it.width.toFloat(), it.height.toFloat()) }
                .pointerInput(scene, circuit.name, isDrawMode, selectedTool, canvasSize, topReserve) {
                    // A change of the circuit (e.g. by voice) ends a gesture half-way: drop its preview.
                    movingCompId = null
                    moveDeltaScene = null
                    dragStartScene = null
                    dragCurrentScene = null
                    movingWire = null
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (canvasSize.width <= 0f || canvasSize.height <= 0f) return@awaitEachGesture

                        val touchSlop = viewConfiguration.touchSlop
                        val startFit = computeFitTransform(canvasSize, scene.width, scene.height, userScale, userPan, topReserve, bottomReserve)
                        val downPos = down.position
                        val downScene = startFit.toScene(downPos)
                        val nearComp = findHitComponent(downPos, scene, startFit, minDistPx = 24.dp.toPx())
                        // For these tools a wire counts too: the nearer one of both is meant, at a pin the part.
                        val compDist = nearComp?.let { pointToSegmentDistance(downPos, startFit.toScreen(it.pinA), startFit.toScreen(it.pinB)) }
                        val wireDist = WireEditor.distanceToWire(scene, downScene)?.times(startFit.scale)
                        val isOnWire = isDrawMode && (selectedTool == DrawTool.SELECT || selectedTool == DrawTool.DELETE) &&
                            wireDist != null && wireDist < 20.dp.toPx() && (compDist == null || wireDist + 2.dp.toPx() < compDist)
                        val hitCompAtDown = nearComp.takeUnless { isOnWire }

                        var isMultiTouch = false
                        var isCancelled = false
                        var movedPastSlop = false
                        var activeMoveId: String? = null
                        var activeMoveDelta: GridPoint? = null
                        var activeDragStart: GridPoint? = null
                        var activeDragCurrent: GridPoint? = null
                        var activeWireMove: WireEdit.Move? = null
                        var bend = 0f

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) {
                                // The system took the gesture over (e.g. back swipe from the edge): change nothing.
                                isCancelled = event.changes.any { it.isConsumed }
                                break
                            }

                            if (pressed.size >= 2) {
                                // 2-finger pinch-zoom & pan ALWAYS active (View mode AND every Editor tool)
                                if (!isMultiTouch) {
                                    isMultiTouch = true
                                    activeMoveId = null
                                    activeMoveDelta = null
                                    activeDragStart = null
                                    activeDragCurrent = null
                                    activeWireMove = null
                                    movingWire = null
                                    movingCompId = null
                                    moveDeltaScene = null
                                    dragStartScene = null
                                    dragCurrentScene = null
                                }
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = true)
                                if (centroid != Offset.Unspecified && (zoom != 1f || pan != Offset.Zero)) {
                                    val oldFit = computeFitTransform(canvasSize, scene.width, scene.height, userScale, userPan, topReserve, bottomReserve)
                                    val anchorScene = oldFit.toScene(centroid)
                                    val nextScale = (userScale * zoom).coerceIn(0.5f, 3.5f)
                                    val baseFit = computeFitTransform(canvasSize, scene.width, scene.height, nextScale, Offset.Zero, topReserve, bottomReserve)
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
                                            val curFit = computeFitTransform(canvasSize, scene.width, scene.height, userScale, userPan, topReserve, bottomReserve)
                                            val curScene = curFit.toScene(change.position)
                                            val delta = GridPoint(curScene.x - downScene.x, curScene.y - downScene.y)
                                            activeMoveId = hitCompAtDown.spec.id
                                            activeMoveDelta = delta
                                            movingCompId = activeMoveId
                                            moveDeltaScene = delta
                                            change.consume()
                                        } else if (isOnWire) {
                                            val curFit = computeFitTransform(canvasSize, scene.width, scene.height, userScale, userPan, topReserve, bottomReserve)
                                            val curScene = curFit.toScene(change.position)
                                            activeWireMove = WireEdit.Move(downScene, GridPoint(curScene.x - downScene.x, curScene.y - downScene.y))
                                            movingWire = activeWireMove
                                            change.consume()
                                        } else {
                                            userPan += posDelta
                                            change.consume()
                                        }
                                    } else if (selectedTool == DrawTool.WIRE || selectedTool.isComponent) {
                                        val curFit = computeFitTransform(canvasSize, scene.width, scene.height, userScale, userPan, topReserve, bottomReserve)
                                        val curScene = curFit.toScene(change.position)
                                        val last = activeDragCurrent ?: downScene
                                        bend += (last.x - downScene.x) * (curScene.y - downScene.y) - (last.y - downScene.y) * (curScene.x - downScene.x)
                                        dragBend = bend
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
                        movingWire = null

                        if (isMultiTouch || isCancelled) {
                            return@awaitEachGesture
                        }

                        if (!movedPastSlop) {
                            val groundPin = if (isDrawMode && selectedTool == DrawTool.DELETE) findHitGround(downPos, scene, startFit, 8.dp.toPx()) else null
                            if (groundPin != null) {
                                currentOnWireEdit(WireEdit.RemoveGround(groundPin))
                            } else if (isOnWire) {
                                currentOnWireEdit(if (selectedTool == DrawTool.DELETE) WireEdit.Delete(downScene) else WireEdit.Flip(downScene))
                            } else if (isDrawMode) {
                                currentOnDrawTap(downScene, hitCompAtDown?.spec?.id)
                            } else {
                                val tapFit = computeFitTransform(canvasSize, scene.width, scene.height, userScale, userPan, topReserve, bottomReserve)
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
                        } else if (activeWireMove != null) {
                            currentOnWireEdit(activeWireMove)
                        } else if (finishedDragStart != null && finishedDragEnd != null) {
                            currentOnDrawGestureFinished(finishedDragStart, finishedDragEnd, bend)
                        }
                    }
                },
        ) {
            drawTelemetryGrid(isDrawMode = isDrawMode)

            val fit = computeFitTransform(size, scene.width, scene.height, userScale, userPan, topReserve, bottomReserve)

            // Draw CAD magnetic snap grid dots in Draw mode so finger placement is effortless.
            if (isDrawMode) {
                // Everywhere on the screen, as parts can also lie outside the sheet drawn so far.
                val step = TouchSchematicEngine.GRID_STEP
                val first = fit.toScene(Offset(10f, topReserve))
                val last = fit.toScene(Offset(size.width - 10f, size.height - 10f))
                var gx = step * ceil(first.x / step).coerceAtLeast(1f)
                while (gx <= last.x) {
                    var gy = step * ceil(first.y / step).coerceAtLeast(1f)
                    while (gy <= last.y) {
                        drawCircle(
                            color = CyberPalette.NeonCyan.copy(alpha = 0.3f),
                            radius = 1.dp.toPx(),
                            center = fit.toScreen(GridPoint(gx, gy)),
                        )
                        gy += step
                    }
                    gx += step
                }
            }

            if (scene.components.isNotEmpty() || scene.wires.isNotEmpty()) {
                // 1. Draw glowing rounded-corner wire paths
                drawRoundedNetWires(
                    wires = scene.wires,
                    fit = fit,
                    probedTarget = probedTarget,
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

                drawCurrentDots(flow, fit, replay)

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
                        badgePaint.textSize = (16f * fit.scale).coerceIn(11f, 12.dp.toPx())

                        val textW = badgePaint.measureText(text)
                        val pillH = badgePaint.textSize + 8f
                        val pillW = textW + 14f
                        val pillCenterY = pt.y - (20f * fit.scale).coerceIn(14f, 16.dp.toPx())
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
            val plan = movePlan
            val movingComp = scene.components.find { it.spec.id == movingCompId }
            if (isDrawMode && plan != null && movingComp != null) {
                drawWirePreview(plan.wires.filterNot { TouchSchematicEngine.isDrawn(scene, it) }, fit, CyberPalette.PlasmaAmber)
                val accent = when {
                    plan.refusal != null -> CyberPalette.ErrorRed
                    movingComp.spec.kind.isControl() -> CyberPalette.MatrixEmerald
                    movingComp.spec.kind.isThermal() -> CyberPalette.NeonMagenta
                    else -> CyberPalette.NeonCyan
                }
                val sA = fit.toScreen(plan.placement.pinA)
                val sB = fit.toScreen(plan.placement.pinB)
                drawComponentSymbol(movingComp.spec.kind, sA, sB, fit.scale, accent, isProbed = true, pulsePhase = pulsePhase)
                drawPinHalo(sA, plan.joinsA && plan.refusal == null, accent)
                drawPinHalo(sB, plan.joinsB && plan.refusal == null, accent)
            }

            // Live preview while a wire is dragged
            wireMovePreview?.let { result ->
                val color = if (result.refused) CyberPalette.ErrorRed else CyberPalette.PlasmaAmber
                val move = movingWire
                if (!result.refused) {
                    drawWirePreview(result.wires.filterNot { TouchSchematicEngine.isDrawn(scene, it) }, fit, color)
                } else if (move != null && result.message.isNotBlank()) {
                    drawCircle(color, radius = 9.dp.toPx(), center = fit.toScreen(GridPoint(move.at.x + move.delta.x, move.at.y + move.delta.y)), style = Stroke(2.dp.toPx()))
                }
            }

            // 5b. Live preview under the user's finger while drawing a wire
            wirePreview?.let { (ends, result) ->
                val color = if (result.refused) CyberPalette.ErrorRed else CyberPalette.NeonCyan
                val path = if (result.refused) {
                    listOf(CustomWire("", ends.a, ends.b))
                } else {
                    result.wires.filterNot { TouchSchematicEngine.isDrawn(scene, it) }
                }
                drawWirePreview(path, fit, color)
                drawPinHalo(fit.toScreen(ends.a), ends.from != null && !result.refused, color)
                drawPinHalo(fit.toScreen(ends.b), ends.to != null && !result.refused, color)
            }

            // 5c. Live preview of a new component
            val startSc = dragStartScene
            val endSc = dragCurrentScene
            if (isDrawMode && selectedTool.isComponent && startSc != null && endSc != null) {
                val placement = TouchSchematicEngine.placementFor(scene, selectedTool, startSc, endSc)
                val sA = fit.toScreen(placement.pinA)
                val sB = fit.toScreen(placement.pinB)
                val isCovered = TouchSchematicEngine.coveredPart(scene, placement, null) != null
                val accent = when {
                    isCovered -> CyberPalette.ErrorRed
                    selectedTool.isControl -> CyberPalette.MatrixEmerald
                    selectedTool.isThermal -> CyberPalette.NeonMagenta
                    else -> CyberPalette.NeonCyan
                }
                drawComponentSymbol(
                    previewKindForTool(selectedTool), sA, sB, fit.scale, accent.copy(alpha = 0.85f),
                    isProbed = true, pulsePhase = pulsePhase,
                )
                drawPinHalo(sA, !isCovered && TouchSchematicEngine.netAt(scene, selectedTool, placement.pinA, isPinA = true) != null, accent)
                drawPinHalo(sB, !isCovered && TouchSchematicEngine.netAt(scene, selectedTool, placement.pinB, isPinA = false) != null, accent)
            }
        }

        val s = LocalAppStrings.current
        val isEn = s.language == AppLanguage.EN
        val isViewTransformed = abs(userScale - 1f) > 0.03f || hypot(userPan.x, userPan.y) > 4f

        val isNarrow = with(LocalDensity.current) { canvasSize.width.toDp() } < 390.dp

        // Header: title and buttons, and in draw mode the tools. All tools are visible when there is
        // room for two rows of parts; otherwise the parts scroll and the actions stay in place.
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .onSizeChanged { headerHeightPx = it.height.toFloat() },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (isDrawMode) {
                    // Scrolls only on a narrow screen or with a large font, so that NEW and DONE always fit.
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        DrawTool.entries.filterNot { it.isComponent }.forEach { tool ->
                            ToolChip(tool, tool == selectedTool, isEn, { onSelectDrawTool(tool) })
                        }
                    }
                } else {
                    Text(
                        text = "${circuit.name.uppercase()} [${circuit.components.size}]",
                        color = CyberPalette.NeonCyan.copy(alpha = 0.88f),
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (isDrawMode) {
                    CanvasChip("", false, CyberPalette.TextPrimary, onUndo, icon = Icons.AutoMirrored.Rounded.Undo, description = s.undoCd)
                }
                CanvasChip(s.btnNew, false, CyberPalette.TextPrimary, onNewEmptySchematic, icon = Icons.Rounded.Add, description = s.btnNewCd)
                CanvasChip(
                    // On a narrow sheet the check mark is enough, so that all tools beside it stay visible.
                    text = when {
                        !isDrawMode -> s.btnDraw
                        isNarrow -> ""
                        else -> s.btnDone
                    },
                    active = isDrawMode,
                    accent = CyberPalette.NeonCyan,
                    onClick = onToggleDrawMode,
                    icon = if (isDrawMode) Icons.Rounded.Check else Icons.Rounded.Draw,
                    description = if (isDrawMode) s.btnDone else s.btnDrawCd,
                )
            }

            if (isDrawMode) {
                val parts = DrawTool.entries.filter { it.isComponent }
                if (with(LocalDensity.current) { canvasSize.height.toDp() } >= 420.dp) {
                    parts.chunked((parts.size + 1) / 2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            row.forEach { tool ->
                                ToolChip(tool, tool == selectedTool, isEn, { onSelectDrawTool(tool) }, Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        parts.forEach { tool ->
                            ToolChip(tool, tool == selectedTool, isEn, { onSelectDrawTool(tool) })
                        }
                    }
                }
            }
        }

        if (isViewTransformed) {
            CanvasChip(
                text = "${(userScale * 100).roundToInt()}%",
                active = false,
                accent = CyberPalette.PlasmaAmber,
                onClick = {
                    userScale = 1f
                    userPan = Offset.Zero
                },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = if (isDrawMode) hintBottom else 12.dp),
                icon = Icons.Rounded.CenterFocusStrong,
                description = s.btnResetViewCd,
            )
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
                text = selectedTool.hint(isEn),
                color = CyberPalette.TextPrimary.copy(alpha = 0.92f),
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 6.dp, start = 12.dp, end = 12.dp)
                    .onSizeChanged { hintHeightPx = max(hintHeightPx, it.height.toFloat()) }
                    .clip(RoundedCornerShape(8.dp))
                    .background(CyberPalette.PanelElevated.copy(alpha = 0.90f))
                    .border(1.dp, CyberPalette.NeonCyan.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

/** Button on the sheet, high enough for a finger. */
@Composable
private fun CanvasChip(
    text: String,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    description: String? = null,
) {
    val shape = RoundedCornerShape(9.dp)
    val content = if (active) CyberPalette.VoidBg else accent
    Row(
        modifier = modifier
            .clip(shape)
            .background(if (active) accent else CyberPalette.PanelElevated.copy(alpha = 0.92f))
            .border(1.dp, accent.copy(alpha = if (active) 1f else 0.55f), shape)
            .clickable(onClick = onClick)
            .heightIn(min = 36.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, contentDescription = description, tint = content, modifier = Modifier.size(if (text.isEmpty()) 18.dp else 14.dp))
        if (text.isNotEmpty()) {
            Text(text, color = content, style = MaterialTheme.typography.labelMedium, fontSize = 11.sp, maxLines = 1)
        }
    }
}

/** Tool of the editor, shown by its symbol only. The line below the sheet names the chosen tool. */
@Composable
private fun ToolChip(tool: DrawTool, active: Boolean, isEn: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val accent = when {
        tool == DrawTool.DELETE -> CyberPalette.ErrorRed
        tool == DrawTool.GND || tool.isControl -> CyberPalette.MatrixEmerald
        tool.isThermal -> CyberPalette.NeonMagenta
        else -> CyberPalette.NeonCyan
    }
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(CyberPalette.PanelElevated.copy(alpha = 0.92f))
            .background(accent.copy(alpha = if (active) 0.3f else 0f))
            .border(if (active) 2.dp else 1.dp, accent.copy(alpha = if (active) 1f else 0.4f), shape)
            .selectable(selected = active, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = tool.hint(isEn) }
            .size(width = 44.dp, height = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        when (tool) {
            DrawTool.SELECT -> Icon(Icons.Rounded.TouchApp, null, tint = accent, modifier = Modifier.size(22.dp))
            DrawTool.DELETE -> Icon(Icons.Rounded.Delete, null, tint = accent, modifier = Modifier.size(22.dp))
            else -> Canvas(Modifier.size(width = 40.dp, height = 32.dp)) { drawToolSymbol(tool, accent) }
        }
    }
}

/** Symbol of [tool] as it looks on the sheet, scaled as a whole to the size of the canvas. */
private fun DrawScope.drawToolSymbol(tool: DrawTool, accent: Color) {
    // At scale 1 a part is 72 px wide and at most 62 px high, without its leads.
    val factor = min(size.width / 88f, size.height / 66f)
    scale(factor, pivot = center) {
        when (tool) {
            DrawTool.WIRE -> {
                val a = center + Offset(-34f, 20f)
                val b = center + Offset(34f, -20f)
                val path = Path().apply {
                    moveTo(a.x, a.y)
                    lineTo(center.x, a.y)
                    lineTo(center.x, b.y)
                    lineTo(b.x, b.y)
                }
                drawPath(path, accent, style = Stroke(4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawCircle(accent, 7f, a)
                drawCircle(accent, 7f, b)
            }
            DrawTool.GND -> scale(1.3f, pivot = center) { drawRoundedGround(center - Offset(0f, 15f), 1f) }
            else -> drawComponentSymbol(
                previewKindForTool(tool), center - Offset(42f, 0f), center + Offset(42f, 0f), 1f, accent,
                isProbed = false, pulsePhase = 1f,
            )
        }
    }
}

private fun DrawScope.drawWirePreview(wires: List<CustomWire>, fit: FitTransform, color: Color) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 6f))
    for (w in wires) {
        drawLine(color, fit.toScreen(w.start), fit.toScreen(w.end), strokeWidth = 3.2f, cap = StrokeCap.Round, pathEffect = dash)
    }
}

/** Ring around a pin in a preview, green and larger when the pin will be connected there. */
private fun DrawScope.drawPinHalo(center: Offset, connects: Boolean, accent: Color) {
    val color = if (connects) CyberPalette.MatrixEmerald else accent
    if (connects) drawCircle(color.copy(alpha = 0.3f), radius = 7.dp.toPx(), center = center)
    drawCircle(color, radius = (if (connects) 4.dp else 3.dp).toPx(), center = center, style = Stroke(width = 1.dp.toPx()))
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
 * corner fillets (`cornerPathEffect`).
 */
private fun DrawScope.drawRoundedNetWires(
    wires: List<WireSegment>,
    fit: FitTransform,
    probedTarget: String?,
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
    }
}

/**
 * Dots that run with the calculated current: conventional direction (plus to minus), speed in
 * proportion to the current, none without current. One pass of [replay] (0 to 1) shows the whole
 * simulated time; the dots fade out and in where it starts again.
 */
private fun DrawScope.drawCurrentDots(flow: WireFlow, fit: FitTransform, replay: Float) {
    if (flow.slices == 0) return
    val at = replay * flow.slices
    val k = at.toInt().coerceIn(0, flow.slices - 1)
    val stepPx = DOT_SPEED_DP.dp.toPx() * (REPLAY_MS / 1000f) / flow.slices
    val spacing = DOT_SPACING_DP.dp.toPx()
    val isSteady = flow.slices == 1
    val restart = if (isSteady) 1f else (minOf(replay, 1f - replay) / 0.03f).coerceAtMost(1f)
    for (seg in flow.segments) {
        val speed = seg.speed[k]
        // Fades out where the current gets too small to see a movement.
        val alpha = ((abs(speed) - 0.01f) / 0.05f).coerceIn(0f, 1f) * restart
        if (alpha == 0f) continue
        val way = if (isSteady) {
            // A whole number of spacings per pass, so that a steady current runs on without a jump.
            (abs(speed) * stepPx / spacing).roundToInt().coerceAtLeast(1) * sign(speed) * spacing * replay
        } else {
            (seg.way[k] - speed * (1f - (at - k))) * stepPx
        }
        val start = fit.toScreen(seg.start)
        val end = fit.toScreen(seg.end)
        val length = seg.length * fit.scale
        // Distance to the end of this piece; the root of the tree counts for the spacing.
        var rest = (-way - seg.distance * fit.scale).mod(spacing)
        while (rest < length) {
            val t = 1f - rest / length
            val center = Offset(start.x + (end.x - start.x) * t, start.y + (end.y - start.y) * t)
            drawCircle(CyberPalette.NeonCyan.copy(alpha = 0.25f * alpha), radius = 3.5.dp.toPx(), center = center)
            drawCircle(CyberPalette.NeonCyan.copy(alpha = 0.9f * alpha), radius = 1.6.dp.toPx(), center = center)
            rest += spacing
        }
    }
}

/** Time in ms in which the dots play the simulated time once. */
private const val REPLAY_MS = 8000
private const val DOT_SPEED_DP = 45f
private const val DOT_SPACING_DP = 22f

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
    padTop: Float,
    padBottom: Float,
): FitTransform {
    val padX = 16f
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
    val maxText = 12.dp.toPx()
    labelPaint.textAlign = if (isVert) Paint.Align.LEFT else Paint.Align.CENTER
    valuePaint.textAlign = if (isVert) Paint.Align.LEFT else Paint.Align.CENTER
    labelPaint.color = if (dimmed) CyberPalette.TextPrimary.copy(alpha = 0.28f).toArgb() else CyberPalette.TextPrimary.toArgb()
    val labelOffset = if (isVert) {
        Offset(center.x + (36f * fit.scale).coerceAtLeast(16f), center.y - 4f)
    } else {
        Offset(center.x, center.y - (22f * fit.scale).coerceAtLeast(16f) - (17f * fit.scale).coerceIn(12f, maxText))
    }
    labelPaint.textSize = (18f * fit.scale).coerceIn(12f, maxText)
    valuePaint.textSize = (14.5f * fit.scale).coerceIn(10.5f, maxText)
    valuePaint.color = accent.toArgb()

    drawContext.canvas.nativeCanvas.drawText(comp.spec.id, labelOffset.x, labelOffset.y, labelPaint)
    val lineStep = (17f * fit.scale).coerceIn(12f, maxText)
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
            // Above a horizontal part there is room for two lines between the net names, the third goes below.
            if (isVert) labelOffset.y + lineStep * 2f else center.y + (26f * fit.scale).coerceAtLeast(18f) + lineStep,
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

/** Pin whose ground symbol is at [tap]. The symbol hangs below the pin; the pin itself belongs to the part. */
private fun findHitGround(tap: Offset, scene: SchematicScene, fit: FitTransform, tolerance: Float): GridPoint? =
    scene.badges.filter { it.isGround }.map { it.position to fit.toScreen(it.position) }
        .filter { (_, pt) ->
            val symbol = (30f * fit.scale).coerceIn(20f, 44f)
            abs(tap.x - pt.x) < (17f * fit.scale).coerceIn(12f, 26f) + tolerance &&
                tap.y > pt.y + symbol * 0.35f && tap.y < pt.y + symbol + tolerance
        }
        .minByOrNull { (_, pt) -> hypot(tap.x - pt.x, tap.y - pt.y) }?.first

private fun findHitComponent(
    tap: Offset,
    scene: SchematicScene,
    fit: FitTransform,
    minDistPx: Float,
): PlacedComponent? {
    val maxDistPx = maxOf(minDistPx, 26f * fit.scale)
    return scene.components.minByOrNull { comp ->
        pointToSegmentDistance(tap, fit.toScreen(comp.pinA), fit.toScreen(comp.pinB))
    }?.takeIf { comp ->
        pointToSegmentDistance(tap, fit.toScreen(comp.pinA), fit.toScreen(comp.pinB)) < maxDistPx
    }
}
