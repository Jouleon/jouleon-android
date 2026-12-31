package org.jouleon.android.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb

/**
 * Vector rendition of the official Jouleon brand mark (`assets/logo.svg`) with a crisp
 * bottom-right **"S"** monogram badge for Jouleon Schematic:
 * deep slate navy tile (`#2C3449`), warm ivory heating-curve stroke (`#F5F1E6`),
 * amber-gold steady-state tail (`#D0A14D`), and warm ivory/gold "S" corner mark.
 */
@Composable
fun JouleonLogoMark(modifier: Modifier = Modifier) {
    val sPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color(0xFFF5F1E6).toArgb()
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
    }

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

        // Crisp "S" badge in the bottom-right corner for Schematic
        val badgeCenter = Offset(ox + 388f * s, oy + 388f * s)
        val badgeR = 88f * s
        drawCircle(
            color = Color(0xFF1C2233),
            radius = badgeR,
            center = badgeCenter,
        )
        drawCircle(
            color = Color(0xFFD0A14D),
            radius = badgeR,
            center = badgeCenter,
            style = Stroke(width = 16f * s),
        )
        sPaint.textSize = 122f * s
        val textY = badgeCenter.y - (sPaint.descent() + sPaint.ascent()) * 0.5f
        drawContext.canvas.nativeCanvas.drawText("S", badgeCenter.x, textY, sPaint)
    }
}
