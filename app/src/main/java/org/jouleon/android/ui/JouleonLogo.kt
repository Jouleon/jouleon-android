package org.jouleon.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * Vector rendition of the official Jouleon brand mark (`assets/logo.svg`):
 * deep slate navy tile (`#2C3449`), warm ivory heating-curve J/integral stroke (`#F5F1E6`),
 * and amber-gold steady-state tail (`#D0A14D`).
 */
@Composable
fun JouleonLogoMark(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val s = size.minDimension / 512f
        val ox = (size.width - 512f * s) * 0.5f
        val oy = (size.height - 512f * s) * 0.5f

        drawRoundRect(
            color = Color(0xFF2C3449),
            cornerRadius = CornerRadius(112f * s, 112f * s),
        )

        fun tx(x: Float) = ox + (256f + (x - 256f) * 0.86f) * s
        fun ty(y: Float) = oy + (256f + (y - 256f) * 0.86f) * s

        val strokeWidth = 54f * 0.86f * s
        val style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)

        val ivoryCurve = Path().apply {
            moveTo(tx(76f), ty(370f))
            cubicTo(tx(88f), ty(420f), tx(140f), ty(436f), tx(170f), ty(396f))
            cubicTo(tx(206f), ty(350f), tx(212f), ty(220f), tx(266f), ty(174f))
        }
        drawPath(ivoryCurve, color = Color(0xFFF5F1E6), style = style)

        val goldTail = Path().apply {
            moveTo(tx(266f), ty(174f))
            cubicTo(tx(316f), ty(134f), tx(376f), ty(132f), tx(432f), ty(132f))
        }
        drawPath(goldTail, color = Color(0xFFD0A14D), style = style)
    }
}
