package org.jouleon.android.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.SourceWaveform
import org.jouleon.android.ui.theme.CyberPalette
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Futuristic rounded-corner schematic symbol renderer.
 *
 * Every symbol is drawn in a local horizontal coordinate frame centered at [center] and rotated
 * along pinA -> pinB so rounded rectangles, Bezier-filleted triangles, glowing energy cores,
 * and terminal micro-pads remain crisp at every scale and orientation.
 */
object FuturisticSymbols {

    fun DrawScope.drawComponentSymbol(
        kind: ComponentKind,
        pinA: Offset,
        pinB: Offset,
        scale: Float,
        accent: Color,
        isProbed: Boolean,
        pulsePhase: Float,
    ) {
        val center = Offset((pinA.x + pinB.x) * 0.5f, (pinA.y + pinB.y) * 0.5f)
        val dx = pinB.x - pinA.x
        val dy = pinB.y - pinA.y
        val len = hypot(dx, dy).coerceAtLeast(1f)
        val angleDeg = (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat()

        val bodyHalf = (36f * scale).coerceIn(24f, 54f)
        val h = (15f * scale).coerceIn(10f, 22f)

        rotate(degrees = angleDeg, pivot = center) {
            val leadLeft = Offset(center.x - len * 0.5f, center.y)
            val leadRight = Offset(center.x + len * 0.5f, center.y)
            val bodyLeft = Offset(center.x - bodyHalf, center.y)
            val bodyRight = Offset(center.x + bodyHalf, center.y)

            // Probed holographic rounded bounding reticle
            if (isProbed) {
                val padX = bodyHalf + 11f * scale
                val padY = h * 1.95f
                drawRoundRect(
                    color = CyberPalette.NeonCyan.copy(alpha = 0.08f * pulsePhase),
                    topLeft = Offset(center.x - padX, center.y - padY),
                    size = Size(padX * 2f, padY * 2f),
                    cornerRadius = CornerRadius(14f * scale, 14f * scale),
                )
                drawRoundRect(
                    color = CyberPalette.NeonCyan.copy(alpha = 0.45f * pulsePhase),
                    topLeft = Offset(center.x - padX, center.y - padY),
                    size = Size(padX * 2f, padY * 2f),
                    cornerRadius = CornerRadius(14f * scale, 14f * scale),
                    style = Stroke(width = 1.6f),
                )
            }

            // Glowing component leads
            drawGlowingLine(leadLeft, bodyLeft, accent, 2.5f)
            drawGlowingLine(bodyRight, leadRight, accent, 2.5f)

            when (kind) {
                is ComponentKind.Resistor -> drawRoundedResistor(center, bodyHalf, h, accent, pulsePhase)
                is ComponentKind.Capacitor -> drawRoundedCapacitor(center, bodyHalf, h, scale, accent, pulsePhase)
                is ComponentKind.Inductor -> drawRoundedInductor(center, bodyHalf, h, scale, accent, pulsePhase)
                is ComponentKind.VoltageSource -> drawRoundedSource(center, bodyHalf, h, accent, kind.waveform, isCurrent = false, pulsePhase = pulsePhase)
                is ComponentKind.CurrentSource -> drawRoundedSource(center, bodyHalf, h, accent, kind.waveform, isCurrent = true, pulsePhase = pulsePhase)
                is ComponentKind.Diode -> drawRoundedDiode(center, bodyHalf, h, accent)
                is ComponentKind.Switch -> drawRoundedSwitch(center, bodyHalf, h, accent, isMosfet = false, pulsePhase = pulsePhase)
                is ComponentKind.Mosfet -> drawRoundedSwitch(center, bodyHalf, h, accent, isMosfet = true, pulsePhase = pulsePhase)
                is ComponentKind.OpAmp -> drawRoundedOpAmp(center, bodyHalf, h, accent)
                is ComponentKind.ThermalResistor -> drawRoundedThermalResistor(center, bodyHalf, h, accent, pulsePhase)
                is ComponentKind.ThermalCapacitor -> drawRoundedThermalCapacitor(center, bodyHalf, h, accent, pulsePhase)
                is ComponentKind.ThermalAmbient -> drawRoundedThermalAmbient(center, bodyHalf, h, accent, pulsePhase)
                is ComponentKind.DeviceHeat -> drawRoundedDeviceHeat(center, bodyHalf, h, accent, pulsePhase)
                is ComponentKind.FixedTemperature -> drawRoundedFixedTemp(center, bodyHalf, h, accent, pulsePhase)
                is ComponentKind.HeatSource -> drawRoundedHeatSource(center, bodyHalf, h, accent, pulsePhase)
                is ComponentKind.PiController -> drawRoundedPiController(center, bodyHalf, h, accent, pulsePhase)
            }
        }
    }

    /**
     * Sleek rounded-capsule resistor with translucent plasma glass fill, terminal collars,
     * and a softly rounded internal resistance wave.
     */
    private fun DrawScope.drawRoundedResistor(
        center: Offset,
        bodyHalf: Float,
        h: Float,
        accent: Color,
        pulsePhase: Float,
    ) {
        val boxW = bodyHalf * 2f
        val boxH = h * 1.75f
        val topLeft = Offset(center.x - bodyHalf, center.y - boxH * 0.5f)
        val radius = CornerRadius(boxH * 0.44f, boxH * 0.44f)

        // Dark obsidian interior + subtle glowing gradient
        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(accent.copy(alpha = 0.20f), CyberPalette.PanelSurface.copy(alpha = 0.92f), accent.copy(alpha = 0.14f)),
                startY = topLeft.y,
                endY = topLeft.y + boxH,
            ),
            topLeft = topLeft,
            size = Size(boxW, boxH),
            cornerRadius = radius,
        )

        // Smooth rounded internal resistive filament wave
        val wave = Path()
        val inset = bodyHalf * 0.72f
        val amp = h * 0.38f
        val peaks = 4
        val step = (inset * 2f) / peaks
        wave.moveTo(center.x - inset, center.y)
        for (i in 0 until peaks) {
            val x0 = center.x - inset + i * step
            val xMid = x0 + step * 0.5f
            val x1 = x0 + step
            val dir = if (i % 2 == 0) -1f else 1f
            wave.quadraticTo(xMid, center.y + dir * amp * 1.85f, x1, center.y)
        }
        drawPath(
            path = wave,
            color = accent.copy(alpha = 0.42f + 0.18f * pulsePhase),
            style = Stroke(width = 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Outer neon glow + crisp rounded border
        drawRoundRect(
            color = accent.copy(alpha = 0.32f),
            topLeft = topLeft,
            size = Size(boxW, boxH),
            cornerRadius = radius,
            style = Stroke(width = 6.5f),
        )
        drawRoundRect(
            color = accent,
            topLeft = topLeft,
            size = Size(boxW, boxH),
            cornerRadius = radius,
            style = Stroke(width = 2.6f),
        )

        // Rounded terminal end-caps
        drawTerminalPad(Offset(center.x - bodyHalf, center.y), accent)
        drawTerminalPad(Offset(center.x + bodyHalf, center.y), accent)
    }

    /**
     * Futuristic pill-plate capacitor with a breathing electric-field core between the plates.
     */
    private fun DrawScope.drawRoundedCapacitor(
        center: Offset,
        bodyHalf: Float,
        h: Float,
        scale: Float,
        accent: Color,
        pulsePhase: Float,
    ) {
        val gap = (8.5f * scale).coerceIn(5.5f, 13f)
        val plateThickness = (5.2f * scale).coerceIn(3.8f, 7.5f)
        val plateH = h * 2.45f
        val leftX = center.x - gap
        val rightX = center.x + gap

        // Short leads to plate centers
        drawGlowingLine(Offset(center.x - bodyHalf, center.y), Offset(leftX - plateThickness * 0.5f, center.y), accent, 2.5f)
        drawGlowingLine(Offset(rightX + plateThickness * 0.5f, center.y), Offset(center.x + bodyHalf, center.y), accent, 2.5f)

        // Breathing dielectric field glow between plates
        drawRoundRect(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    accent.copy(alpha = 0.05f),
                    accent.copy(alpha = 0.24f * pulsePhase),
                    accent.copy(alpha = 0.05f),
                ),
                startX = leftX,
                endX = rightX,
            ),
            topLeft = Offset(leftX, center.y - plateH * 0.42f),
            size = Size(rightX - leftX, plateH * 0.84f),
            cornerRadius = CornerRadius(4f, 4f),
        )

        // Rounded pill plates
        val pillRadius = CornerRadius(plateThickness * 0.5f, plateThickness * 0.5f)
        for (px in listOf(leftX - plateThickness * 0.5f, rightX - plateThickness * 0.5f)) {
            val tl = Offset(px, center.y - plateH * 0.5f)
            val sz = Size(plateThickness, plateH)
            drawRoundRect(accent.copy(alpha = 0.34f), tl, sz, pillRadius, style = Stroke(width = 6f))
            drawRoundRect(accent.copy(alpha = 0.25f), tl, sz, pillRadius)
            drawRoundRect(accent, tl, sz, pillRadius, style = Stroke(width = 2.2f))
        }
    }

    /**
     * Smooth 4-coil inductor with rounded magnetic loops and a floating rounded ferrite core bar.
     */
    private fun DrawScope.drawRoundedInductor(
        center: Offset,
        bodyHalf: Float,
        h: Float,
        scale: Float,
        accent: Color,
        pulsePhase: Float,
    ) {
        val coils = 4
        val step = (bodyHalf * 2f) / coils
        val loopH = h * 1.38f

        val path = Path()
        for (i in 0 until coils) {
            val x0 = center.x - bodyHalf + i * step
            val segs = 16
            for (k in 0..segs) {
                val theta = PI * k / segs
                val px = x0 + step * (0.5 - 0.5 * cos(theta)).toFloat()
                val py = center.y - (sin(theta) * loopH).toFloat()
                if (i == 0 && k == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
        }

        // Subtle magnetic field glow under coils
        drawPath(
            path = path,
            color = accent.copy(alpha = 0.34f),
            style = Stroke(width = 7.5f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path = path,
            color = accent,
            style = Stroke(width = 2.8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Floating rounded ferrite-core bar above the coils
        val barH = (3.4f * scale).coerceIn(2.6f, 5f)
        val barY = center.y - loopH - (7f * scale).coerceIn(5f, 10f)
        val barTl = Offset(center.x - bodyHalf * 0.88f, barY)
        val barSz = Size(bodyHalf * 1.76f, barH)
        val barR = CornerRadius(barH * 0.5f, barH * 0.5f)
        drawRoundRect(
            color = accent.copy(alpha = 0.30f + 0.30f * pulsePhase),
            topLeft = barTl,
            size = barSz,
            cornerRadius = barR,
        )

        drawTerminalPad(Offset(center.x - bodyHalf, center.y), accent)
        drawTerminalPad(Offset(center.x + bodyHalf, center.y), accent)
    }

    /**
     * Rounded squircle energy source with waveform-specific glowing glyph inside.
     */
    private fun DrawScope.drawRoundedSource(
        center: Offset,
        bodyHalf: Float,
        h: Float,
        accent: Color,
        waveform: SourceWaveform,
        isCurrent: Boolean,
        pulsePhase: Float,
    ) {
        val r = (bodyHalf * 0.78f).coerceAtLeast(h * 1.45f)
        val tl = Offset(center.x - r, center.y - r)
        val sz = Size(r * 2f, r * 2f)
        // Squircle corner radius (~38% of size) looks unmistakably futuristic yet clean
        val corner = CornerRadius(r * 0.72f, r * 0.72f)

        // Short bridge leads to squircle perimeter
        drawGlowingLine(Offset(center.x - bodyHalf, center.y), Offset(center.x - r, center.y), accent, 2.5f)
        drawGlowingLine(Offset(center.x + r, center.y), Offset(center.x + bodyHalf, center.y), accent, 2.5f)

        drawRoundRect(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = 0.22f * pulsePhase + 0.08f), CyberPalette.PanelSurface.copy(alpha = 0.94f)),
                center = center,
                radius = r * 1.2f,
            ),
            topLeft = tl,
            size = sz,
            cornerRadius = corner,
        )
        drawRoundRect(accent.copy(alpha = 0.32f), tl, sz, corner, style = Stroke(width = 7f))
        drawRoundRect(accent, tl, sz, corner, style = Stroke(width = 2.6f))

        if (isCurrent) {
            // Rounded directional current arrow
            val a = r * 0.45f
            drawLine(accent, Offset(center.x - a, center.y), Offset(center.x + a, center.y), 2.4f, StrokeCap.Round)
            val head = Path().apply {
                moveTo(center.x + a * 0.25f, center.y - a * 0.48f)
                lineTo(center.x + a, center.y)
                lineTo(center.x + a * 0.25f, center.y + a * 0.48f)
            }
            drawPath(head, accent, style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            return
        }

        // Dynamic waveform glyph matching SourceWaveform
        when (waveform) {
            is SourceWaveform.Sine -> {
                val wave = Path()
                val span = r * 0.54f
                val amp = r * 0.34f
                val segs = 20
                for (i in 0..segs) {
                    val t = i.toFloat() / segs
                    val x = center.x - span + t * span * 2f
                    val y = center.y - sin(t * 2.0 * PI).toFloat() * amp
                    if (i == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
                }
                drawPath(wave, accent, style = Stroke(width = 2.3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }

            is SourceWaveform.Step -> {
                val s = r * 0.42f
                val stepPath = Path().apply {
                    moveTo(center.x - s, center.y + s * 0.55f)
                    lineTo(center.x - s * 0.12f, center.y + s * 0.55f)
                    quadraticTo(center.x, center.y + s * 0.55f, center.x, center.y + s * 0.30f)
                    lineTo(center.x, center.y - s * 0.30f)
                    quadraticTo(center.x, center.y - s * 0.55f, center.x + s * 0.12f, center.y - s * 0.55f)
                    lineTo(center.x + s, center.y - s * 0.55f)
                }
                drawPath(stepPath, accent, style = Stroke(width = 2.3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }

            is SourceWaveform.Pulse -> {
                val s = r * 0.48f
                val pulsePath = Path().apply {
                    moveTo(center.x - s, center.y + s * 0.45f)
                    lineTo(center.x - s * 0.35f, center.y + s * 0.45f)
                    lineTo(center.x - s * 0.35f, center.y - s * 0.45f)
                    lineTo(center.x + s * 0.35f, center.y - s * 0.45f)
                    lineTo(center.x + s * 0.35f, center.y + s * 0.45f)
                    lineTo(center.x + s, center.y + s * 0.45f)
                }
                drawPath(pulsePath, accent, style = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }

            is SourceWaveform.Dc -> {
                // Rounded + on pinA side (left) and − on pinB side (right)
                val d = r * 0.42f
                val t = r * 0.22f
                drawLine(accent, Offset(center.x - d - t, center.y), Offset(center.x - d + t, center.y), 2.4f, StrokeCap.Round)
                drawLine(accent, Offset(center.x - d, center.y - t), Offset(center.x - d, center.y + t), 2.4f, StrokeCap.Round)
                drawLine(accent, Offset(center.x + d - t, center.y), Offset(center.x + d + t, center.y), 2.4f, StrokeCap.Round)
            }
        }
    }

    /**
     * Rounded-corner delta diode with glowing translucent body and pill cathode bar.
     */
    private fun DrawScope.drawRoundedDiode(
        center: Offset,
        bodyHalf: Float,
        h: Float,
        accent: Color,
    ) {
        val triLeft = center.x - bodyHalf * 0.62f
        val triRight = center.x + bodyHalf * 0.38f
        val halfH = h * 1.15f

        drawGlowingLine(Offset(center.x - bodyHalf, center.y), Offset(triLeft, center.y), accent, 2.5f)
        drawGlowingLine(Offset(triRight, center.y), Offset(center.x + bodyHalf, center.y), accent, 2.5f)

        val tri = roundedPolygonPath(
            points = listOf(
                Offset(triLeft, center.y - halfH),
                Offset(triRight, center.y),
                Offset(triLeft, center.y + halfH),
            ),
            cornerRadius = (halfH * 0.30f).coerceAtLeast(3f),
        )
        drawPath(tri, accent.copy(alpha = 0.22f))
        drawPath(tri, accent.copy(alpha = 0.35f), style = Stroke(width = 6.5f, join = StrokeJoin.Round))
        drawPath(tri, accent, style = Stroke(width = 2.6f, join = StrokeJoin.Round))

        // Rounded pill cathode bar
        val barW = (4.6f * (h / 15f)).coerceIn(3.6f, 6.5f)
        val barTl = Offset(triRight - barW * 0.15f, center.y - halfH)
        val barSz = Size(barW, halfH * 2f)
        val barR = CornerRadius(barW * 0.5f, barW * 0.5f)
        drawRoundRect(accent.copy(alpha = 0.35f), barTl, barSz, barR, style = Stroke(width = 5.5f))
        drawRoundRect(accent, barTl, barSz, barR)
    }

    /**
     * Futuristic rounded semiconductor switch / MOSFET capsule with glowing contact arm and gate pulse dot.
     */
    private fun DrawScope.drawRoundedSwitch(
        center: Offset,
        bodyHalf: Float,
        h: Float,
        accent: Color,
        isMosfet: Boolean,
        pulsePhase: Float,
    ) {
        val boxW = bodyHalf * 1.85f
        val boxH = h * 2.15f
        val tl = Offset(center.x - boxW * 0.5f, center.y - boxH * 0.5f)
        val corner = CornerRadius(boxH * 0.42f, boxH * 0.42f)

        // Subtle glass capsule enclosure
        drawRoundRect(
            color = accent.copy(alpha = 0.08f),
            topLeft = tl,
            size = Size(boxW, boxH),
            cornerRadius = corner,
        )
        drawRoundRect(
            color = accent.copy(alpha = 0.42f),
            topLeft = tl,
            size = Size(boxW, boxH),
            cornerRadius = corner,
            style = Stroke(width = 1.6f),
        )

        val pLeft = Offset(center.x - bodyHalf * 0.58f, center.y)
        val pRight = Offset(center.x + bodyHalf * 0.58f, center.y)
        drawGlowingLine(Offset(center.x - bodyHalf, center.y), pLeft, accent, 2.5f)
        drawGlowingLine(pRight, Offset(center.x + bodyHalf, center.y), accent, 2.5f)

        // Angled rounded contact lever
        val tip = Offset(pRight.x - 4f, center.y - h * 0.72f)
        drawGlowingLine(pLeft, tip, accent, 3.0f)

        // Glowing terminal nodes
        drawTerminalPad(pLeft, accent)
        drawTerminalPad(pRight, accent)

        // Gate drive pulse dot + stub below housing
        val gateDot = Offset(center.x, center.y + boxH * 0.5f)
        drawCircle(accent.copy(alpha = 0.35f * pulsePhase), radius = 7f, center = gateDot)
        drawCircle(accent, radius = 3.2f, center = gateDot)

        if (isMosfet) {
            // Miniature rounded channel bar indicator
            val barW = bodyHalf * 0.7f
            val barY = center.y + h * 0.42f
            drawLine(
                color = CyberPalette.NeonCyan.copy(alpha = 0.85f),
                start = Offset(center.x - barW * 0.5f, barY),
                end = Offset(center.x + barW * 0.5f, barY),
                strokeWidth = 2.4f,
                cap = StrokeCap.Round,
            )
        }
    }

    /**
     * Rounded-vertex futuristic operational amplifier triangle with + and − glyphs.
     */
    private fun DrawScope.drawRoundedOpAmp(
        center: Offset,
        bodyHalf: Float,
        h: Float,
        accent: Color,
    ) {
        val leftX = center.x - bodyHalf * 0.85f
        val rightX = center.x + bodyHalf * 0.88f
        val halfH = h * 1.75f

        val tri = roundedPolygonPath(
            points = listOf(
                Offset(leftX, center.y - halfH),
                Offset(rightX, center.y),
                Offset(leftX, center.y + halfH),
            ),
            cornerRadius = (halfH * 0.24f).coerceAtLeast(4f),
        )
        drawPath(
            path = tri,
            brush = Brush.horizontalGradient(
                colors = listOf(accent.copy(alpha = 0.24f), CyberPalette.PanelSurface.copy(alpha = 0.90f)),
                startX = leftX,
                endX = rightX,
            ),
        )
        drawPath(tri, accent.copy(alpha = 0.34f), style = Stroke(width = 7f, join = StrokeJoin.Round))
        drawPath(tri, accent, style = Stroke(width = 2.6f, join = StrokeJoin.Round))

        // Crisp + / − markers inside the amplifier body
        val mx = leftX + bodyHalf * 0.36f
        val my = halfH * 0.38f
        val tick = h * 0.26f
        drawLine(CyberPalette.TextPrimary, Offset(mx - tick, center.y - my), Offset(mx + tick, center.y - my), 2.0f, StrokeCap.Round)
        drawLine(CyberPalette.TextPrimary, Offset(mx, center.y - my - tick), Offset(mx, center.y - my + tick), 2.0f, StrokeCap.Round)
        drawLine(CyberPalette.TextPrimary, Offset(mx - tick, center.y + my), Offset(mx + tick, center.y + my), 2.0f, StrokeCap.Round)
    }

    /**
     * Rounded futuristic thermal resistance / heatsink symbol with glowing cooling fins.
     */
    private fun DrawScope.drawRoundedThermalResistor(
        center: Offset,
        bodyHalf: Float,
        h: Float,
        accent: Color,
        pulsePhase: Float,
    ) {
        val baseW = bodyHalf * 1.92f
        val baseH = h * 0.56f
        val baseTop = center.y + h * 0.26f
        val baseTl = Offset(center.x - baseW * 0.5f, baseTop)
        val baseR = CornerRadius(baseH * 0.5f, baseH * 0.5f)

        // Thermal baseplate
        drawRoundRect(
            color = accent.copy(alpha = 0.24f + 0.12f * pulsePhase),
            topLeft = baseTl,
            size = Size(baseW, baseH),
            cornerRadius = baseR,
        )
        drawRoundRect(
            color = accent,
            topLeft = baseTl,
            size = Size(baseW, baseH),
            cornerRadius = baseR,
            style = Stroke(width = 2.2f),
        )

        // 4 rounded cooling fins rising from the baseplate
        val fins = 4
        val finW = (baseW * 0.13f).coerceAtLeast(3.5f)
        val finH = h * 1.38f
        val finSpan = baseW * 0.72f
        val finStep = finSpan / (fins - 1)
        val finR = CornerRadius(finW * 0.5f, finW * 0.5f)
        for (i in 0 until fins) {
            val fx = center.x - finSpan * 0.5f + i * finStep - finW * 0.5f
            val ftl = Offset(fx, baseTop - finH + 2f)
            drawRoundRect(
                color = accent.copy(alpha = 0.22f * pulsePhase + 0.15f),
                topLeft = ftl,
                size = Size(finW, finH),
                cornerRadius = finR,
            )
            drawRoundRect(
                color = accent,
                topLeft = ftl,
                size = Size(finW, finH),
                cornerRadius = finR,
                style = Stroke(width = 1.9f),
            )
        }

        drawTerminalPad(Offset(center.x - bodyHalf, center.y), accent)
        drawTerminalPad(Offset(center.x + bodyHalf, center.y), accent)
    }

    /**
     * Rounded futuristic 2-pin thermal capacitance (`t` -> `ref`):
     * rounded capacitor plate on the thermal-node side (`pinA`) facing a glowing thermal
     * mass storage block on the reference side (`pinB`, ambient or fixed temperature).
     */
    private fun DrawScope.drawRoundedThermalCapacitor(
        center: Offset,
        bodyHalf: Float,
        h: Float,
        accent: Color,
        pulsePhase: Float,
    ) {
        val plateX = center.x - bodyHalf * 0.34f
        val plateHalfH = h * 0.96f
        val blockLeft = center.x - bodyHalf * 0.04f
        val blockW = bodyHalf * 0.80f
        val blockH = h * 1.82f
        val blockTl = Offset(blockLeft, center.y - blockH * 0.5f)
        val blockR = CornerRadius(blockH * 0.34f, blockH * 0.34f)

        // Leads from both pins (`t` left, `ref` right)
        drawGlowingLine(Offset(center.x - bodyHalf, center.y), Offset(plateX, center.y), accent, 2.2f)
        drawGlowingLine(Offset(blockLeft + blockW, center.y), Offset(center.x + bodyHalf, center.y), accent, 2.2f)

        // Rounded capacitor plate (`t` side)
        drawGlowingLine(
            Offset(plateX, center.y - plateHalfH),
            Offset(plateX, center.y + plateHalfH),
            accent,
            3.2f,
        )

        // Rounded thermal storage mass block (`ref` side) with breathing core
        drawRoundRect(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = 0.40f * pulsePhase), CyberPalette.PanelSurface.copy(alpha = 0.94f)),
                center = Offset(blockLeft + blockW * 0.5f, center.y),
                radius = blockW * 0.85f,
            ),
            topLeft = blockTl,
            size = Size(blockW, blockH),
            cornerRadius = blockR,
        )
        drawRoundRect(accent.copy(alpha = 0.30f), blockTl, Size(blockW, blockH), blockR, style = Stroke(width = 5.5f))
        drawRoundRect(accent, blockTl, Size(blockW, blockH), blockR, style = Stroke(width = 2.4f))

        // Inner thermal-energy bar inside the mass block
        val innerH = blockH * 0.44f
        val innerX = blockLeft + blockW * 0.5f
        drawLine(
            color = accent.copy(alpha = 0.85f),
            start = Offset(innerX, center.y - innerH * 0.5f),
            end = Offset(innerX, center.y + innerH * 0.5f),
            strokeWidth = 2.4f,
            cap = StrokeCap.Round,
        )

        drawTerminalPad(Offset(center.x - bodyHalf, center.y), accent)
        drawTerminalPad(Offset(center.x + bodyHalf, center.y), accent)
    }

    /**
     * Rounded ambient temperature capsule with minimalist thermometer glyph.
     */
    private fun DrawScope.drawRoundedThermalAmbient(
        center: Offset,
        bodyHalf: Float,
        h: Float,
        accent: Color,
        pulsePhase: Float,
    ) {
        val r = (bodyHalf * 0.74f).coerceAtLeast(h * 1.32f)
        val tl = Offset(center.x - r, center.y - r)
        val sz = Size(r * 2f, r * 2f)
        val corner = CornerRadius(r * 0.72f, r * 0.72f)

        drawGlowingLine(Offset(center.x - bodyHalf, center.y), Offset(center.x - r, center.y), accent, 2.2f)
        drawGlowingLine(Offset(center.x + r, center.y), Offset(center.x + bodyHalf, center.y), accent, 2.2f)

        drawRoundRect(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = 0.25f * pulsePhase + 0.08f), CyberPalette.PanelSurface.copy(alpha = 0.94f)),
                center = center,
                radius = r * 1.2f,
            ),
            topLeft = tl,
            size = sz,
            cornerRadius = corner,
        )
        drawRoundRect(accent.copy(alpha = 0.30f), tl, sz, corner, style = Stroke(width = 6.5f))
        drawRoundRect(accent, tl, sz, corner, style = Stroke(width = 2.4f))

        // Thermometer stem + bulb inside
        val stemTop = center.y - r * 0.46f
        val bulbY = center.y + r * 0.32f
        drawLine(accent, Offset(center.x, stemTop), Offset(center.x, bulbY), strokeWidth = 3.0f, cap = StrokeCap.Round)
        drawCircle(accent, radius = (r * 0.22f).coerceAtLeast(3.2f), center = Offset(center.x, bulbY))
    }

    /**
     * Rounded heat-injection coupler for the losses of a semiconductor or resistor ("Verluste des Bauteils"):
     * chip die pad emitting thermal flux arrow into the thermal network.
     */
    private fun DrawScope.drawRoundedDeviceHeat(
        center: Offset,
        bodyHalf: Float,
        h: Float,
        accent: Color,
        pulsePhase: Float,
    ) {
        val boxW = bodyHalf * 1.65f
        val boxH = h * 1.95f
        val tl = Offset(center.x - boxW * 0.5f, center.y - boxH * 0.5f)
        val r = CornerRadius(boxH * 0.42f, boxH * 0.42f)

        drawGlowingLine(Offset(center.x - bodyHalf, center.y), Offset(tl.x, center.y), accent, 2.2f)
        drawGlowingLine(Offset(tl.x + boxW, center.y), Offset(center.x + bodyHalf, center.y), accent, 2.2f)

        drawRoundRect(accent.copy(alpha = 0.16f + 0.12f * pulsePhase), tl, Size(boxW, boxH), r)
        drawRoundRect(accent, tl, Size(boxW, boxH), r, style = Stroke(width = 2.4f))

        // Directional heat-transfer arrow from semiconductor into thermal node
        val a = bodyHalf * 0.46f
        drawLine(accent, Offset(center.x - a, center.y), Offset(center.x + a, center.y), 2.5f, StrokeCap.Round)
        val head = Path().apply {
            moveTo(center.x + a * 0.25f, center.y - h * 0.48f)
            lineTo(center.x + a, center.y)
            lineTo(center.x + a * 0.25f, center.y + h * 0.48f)
        }
        drawPath(head, accent, style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(CyberPalette.NeonCyan, radius = 3.2f, center = Offset(center.x - a, center.y))
    }

    /**
     * Rounded fixed-temperature cold-plate boundary symbol ("Feste Temperatur").
     */
    private fun DrawScope.drawRoundedFixedTemp(
        center: Offset,
        bodyHalf: Float,
        h: Float,
        accent: Color,
        pulsePhase: Float,
    ) {
        val boxW = bodyHalf * 1.60f
        val boxH = h * 1.85f
        val tl = Offset(center.x - boxW * 0.5f, center.y - boxH * 0.5f)
        val r = CornerRadius(boxH * 0.36f, boxH * 0.36f)

        drawGlowingLine(Offset(center.x - bodyHalf, center.y), Offset(tl.x, center.y), accent, 2.2f)
        drawGlowingLine(Offset(tl.x + boxW, center.y), Offset(center.x + bodyHalf, center.y), accent, 2.2f)

        drawRoundRect(CyberPalette.PanelSurface.copy(alpha = 0.94f), tl, Size(boxW, boxH), r)
        drawRoundRect(accent.copy(alpha = 0.25f * pulsePhase), tl, Size(boxW, boxH), r)
        drawRoundRect(accent, tl, Size(boxW, boxH), r, style = Stroke(width = 2.5f))

        // Horizontal clamped-temperature double bar (=) representing fixed T_fix
        val w = boxW * 0.34f
        val dy = h * 0.28f
        drawLine(accent, Offset(center.x - w, center.y - dy), Offset(center.x + w, center.y - dy), 2.5f, StrokeCap.Round)
        drawLine(accent, Offset(center.x - w, center.y + dy), Offset(center.x + w, center.y + dy), 2.5f, StrokeCap.Round)
    }

    /**
     * Rounded 2-pin constant heat source symbol ("Wärmequelle", W):
     * heat flows from `ref` (`pinB`, right) through the glowing core into `t` (`pinA`, left).
     */
    private fun DrawScope.drawRoundedHeatSource(
        center: Offset,
        bodyHalf: Float,
        h: Float,
        accent: Color,
        pulsePhase: Float,
    ) {
        val r = (bodyHalf * 0.74f).coerceAtLeast(h * 1.32f)
        val tl = Offset(center.x - r, center.y - r)
        val sz = Size(r * 2f, r * 2f)
        val corner = CornerRadius(r * 0.72f, r * 0.72f)

        drawGlowingLine(Offset(center.x - bodyHalf, center.y), Offset(center.x - r, center.y), accent, 2.2f)
        drawGlowingLine(Offset(center.x + r, center.y), Offset(center.x + bodyHalf, center.y), accent, 2.2f)

        drawRoundRect(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = 0.42f * pulsePhase), CyberPalette.PanelSurface.copy(alpha = 0.94f)),
                center = center,
                radius = r * 1.1f,
            ),
            topLeft = tl,
            size = sz,
            cornerRadius = corner,
        )
        drawRoundRect(accent, tl, sz, corner, style = Stroke(width = 2.5f))

        // 2 rounded heat-flux waves + directional arrow pointing toward pinA (`t`)
        for (k in listOf(-1, 1)) {
            val y = center.y + k * r * 0.36f
            val wave = Path().apply {
                moveTo(center.x - r * 0.36f, y)
                quadraticTo(center.x - r * 0.12f, y - r * 0.16f, center.x, y)
                quadraticTo(center.x + r * 0.12f, y + r * 0.16f, center.x + r * 0.36f, y)
            }
            drawPath(wave, accent.copy(alpha = 0.85f), style = Stroke(width = 1.8f, cap = StrokeCap.Round))
        }
        val arrowLen = r * 0.56f
        drawLine(
            accent,
            Offset(center.x + arrowLen, center.y),
            Offset(center.x - arrowLen, center.y),
            strokeWidth = 2.2f,
            cap = StrokeCap.Round,
        )
        val head = Path().apply {
            moveTo(center.x - arrowLen + r * 0.28f, center.y - r * 0.22f)
            lineTo(center.x - arrowLen, center.y)
            lineTo(center.x - arrowLen + r * 0.28f, center.y + r * 0.22f)
        }
        drawPath(head, accent, style = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))

        drawTerminalPad(Offset(center.x - bodyHalf, center.y), accent)
        drawTerminalPad(Offset(center.x + bodyHalf, center.y), accent)
    }

    /**
     * Rounded closed-loop PI controller block ("PI-Regler") with feedback loop arc.
     */
    private fun DrawScope.drawRoundedPiController(
        center: Offset,
        bodyHalf: Float,
        h: Float,
        accent: Color,
        pulsePhase: Float,
    ) {
        val boxW = bodyHalf * 1.92f
        val boxH = h * 2.15f
        val tl = Offset(center.x - boxW * 0.5f, center.y - boxH * 0.5f)
        val r = CornerRadius(boxH * 0.38f, boxH * 0.38f)

        drawGlowingLine(Offset(center.x - bodyHalf, center.y), Offset(tl.x, center.y), accent, 2.4f)
        drawGlowingLine(Offset(tl.x + boxW, center.y), Offset(center.x + bodyHalf, center.y), accent, 2.4f)

        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(accent.copy(alpha = 0.24f), CyberPalette.PanelSurface.copy(alpha = 0.94f)),
                startY = tl.y,
                endY = tl.y + boxH,
            ),
            topLeft = tl,
            size = Size(boxW, boxH),
            cornerRadius = r,
        )
        drawRoundRect(accent.copy(alpha = 0.32f), tl, Size(boxW, boxH), r, style = Stroke(width = 6f))
        drawRoundRect(accent, tl, Size(boxW, boxH), r, style = Stroke(width = 2.5f))

        // Closed-loop step-response + feedback indicator inside the PI block
        val sx = boxW * 0.32f
        val sy = boxH * 0.24f
        val curve = Path().apply {
            moveTo(center.x - sx, center.y + sy)
            quadraticTo(center.x - sx * 0.3f, center.y - sy * 1.25f, center.x + sx * 0.2f, center.y - sy * 0.45f)
            quadraticTo(center.x + sx * 0.6f, center.y - sy * 0.2f, center.x + sx, center.y - sy * 0.35f)
        }
        drawPath(curve, accent.copy(alpha = 0.7f + 0.3f * pulsePhase), style = Stroke(width = 2.2f, cap = StrokeCap.Round))
        drawCircle(CyberPalette.NeonCyan, radius = 3.0f, center = Offset(center.x - sx, center.y + sy))
        drawTerminalPad(Offset(center.x - bodyHalf, center.y), accent)
        drawTerminalPad(Offset(center.x + bodyHalf, center.y), accent)
    }

    /**
     * Rounded futuristic stacked pill ground symbol with glowing terminal via.
     */
    fun DrawScope.drawRoundedGround(pt: Offset, scale: Float) {
        val drop = (14f * scale).coerceIn(10f, 22f)
        val base = Offset(pt.x, pt.y + drop)
        val color = CyberPalette.MatrixEmerald

        drawLine(color.copy(alpha = 0.30f), pt, base, strokeWidth = 6f, cap = StrokeCap.Round)
        drawLine(color, pt, base, strokeWidth = 2.4f, cap = StrokeCap.Round)
        drawCircle(color.copy(alpha = 0.32f), radius = 5.5f, center = pt)
        drawCircle(color, radius = 2.8f, center = pt)

        val widths = listOf(1.0f, 0.64f, 0.30f)
        val fullHalf = (17f * scale).coerceIn(12f, 26f)
        val barH = (3.4f * scale).coerceIn(2.6f, 4.8f)
        val gap = (6.2f * scale).coerceIn(5f, 9f)
        val r = CornerRadius(barH * 0.5f, barH * 0.5f)

        widths.forEachIndexed { idx, frac ->
            val hw = fullHalf * frac
            val y = base.y + idx * gap
            val tl = Offset(base.x - hw, y)
            val sz = Size(hw * 2f, barH)
            drawRoundRect(color.copy(alpha = 0.28f), tl, sz, r, style = Stroke(width = 5f))
            drawRoundRect(color, tl, sz, r)
        }
    }

    /**
     * Builds a closed polygon path whose vertices are smoothly filleted with quadratic Beziers.
     */
    private fun roundedPolygonPath(points: List<Offset>, cornerRadius: Float): Path {
        val path = Path()
        val n = points.size
        if (n < 3) return path
        for (i in 0 until n) {
            val prev = points[(i - 1 + n) % n]
            val curr = points[i]
            val next = points[(i + 1) % n]

            val v1x = prev.x - curr.x
            val v1y = prev.y - curr.y
            val l1 = hypot(v1x, v1y).coerceAtLeast(1f)
            val v2x = next.x - curr.x
            val v2y = next.y - curr.y
            val l2 = hypot(v2x, v2y).coerceAtLeast(1f)

            val r = cornerRadius.coerceAtMost(minOf(l1, l2) * 0.42f)
            val startPt = Offset(curr.x + (v1x / l1) * r, curr.y + (v1y / l1) * r)
            val endPt = Offset(curr.x + (v2x / l2) * r, curr.y + (v2y / l2) * r)

            if (i == 0) path.moveTo(startPt.x, startPt.y) else path.lineTo(startPt.x, startPt.y)
            path.quadraticTo(curr.x, curr.y, endPt.x, endPt.y)
        }
        path.close()
        return path
    }

    private fun DrawScope.drawGlowingLine(start: Offset, end: Offset, color: Color, width: Float) {
        drawLine(color.copy(alpha = 0.28f), start, end, strokeWidth = width * 2.5f, cap = StrokeCap.Round)
        drawLine(color, start, end, strokeWidth = width, cap = StrokeCap.Round)
    }

    private fun DrawScope.drawTerminalPad(pt: Offset, color: Color) {
        drawCircle(CyberPalette.VoidBg, radius = 4.2f, center = pt)
        drawCircle(color, radius = 3.2f, center = pt, style = Stroke(width = 1.8f))
    }
}
