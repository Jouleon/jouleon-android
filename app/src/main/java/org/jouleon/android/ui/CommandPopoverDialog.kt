package org.jouleon.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.jouleon.android.ui.theme.CyberPalette

/**
 * Floating popover window for typing or correcting circuit commands without shrinking
 * the schematic or signal plotter behind it.
 */
@Composable
fun CommandPopoverDialog(
    commandInput: String,
    lastTranscript: String,
    probedTarget: String?,
    onCommandInputChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onUseLastTranscript: () -> Unit,
    onDismiss: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .widthIn(max = 440.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(CyberPalette.PanelSurface)
                .border(1.2.dp, CyberPalette.NeonCyan.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                .padding(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Keyboard,
                    contentDescription = null,
                    tint = CyberPalette.NeonCyan,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "Befehl eingeben",
                    color = CyberPalette.TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f),
                )
                if (!probedTarget.isNullOrBlank()) {
                    Text(
                        text = "Ziel: $probedTarget",
                        color = CyberPalette.NeonCyan,
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 10.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(CyberPalette.PanelElevated)
                            .border(1.dp, CyberPalette.NeonCyan.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(CyberPalette.PanelElevated)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Schließen",
                        tint = CyberPalette.TextSecondary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            val placeholderText = if (!probedTarget.isNullOrBlank()) {
                "z. B. 4,7 kΩ (für $probedTarget) oder Tiefpass 1 kHz"
            } else {
                "z. B. Setze R1 auf 4,7 kΩ oder Buck mit Regler"
            }

            OutlinedTextField(
                value = commandInput,
                onValueChange = onCommandInputChange,
                singleLine = true,
                textStyle = TextStyle(color = CyberPalette.TextPrimary, fontSize = 14.sp),
                placeholder = {
                    Text(
                        text = placeholderText,
                        color = CyberPalette.TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingIcon = {
                    if (commandInput.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Leeren",
                            tint = CyberPalette.TextSecondary,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { onCommandInputChange("") },
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (commandInput.isNotBlank()) onSubmit()
                    },
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = CyberPalette.NeonCyan,
                    unfocusedBorderColor = CyberPalette.BorderGlow,
                    focusedContainerColor = CyberPalette.VoidBg,
                    unfocusedContainerColor = CyberPalette.VoidBg,
                    cursorColor = CyberPalette.NeonCyan,
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )

            if (lastTranscript.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(CyberPalette.PanelElevated)
                        .border(1.dp, CyberPalette.BorderGlow, RoundedCornerShape(8.dp))
                        .clickable(onClick = onUseLastTranscript)
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = CyberPalette.PlasmaAmber,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "Letzter: “$lastTranscript”",
                        color = CyberPalette.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    "Setze R1 auf 4,7 kΩ",
                    "Thermisches Netz",
                    "Tiefpass 1 kHz",
                    "Buck mit Regler",
                    "Neues Schema",
                    "Bode-Diagramm",
                ).forEach { chip ->
                    Text(
                        text = chip,
                        color = CyberPalette.TextSecondary,
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 10.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(CyberPalette.VoidBg)
                            .border(1.dp, CyberPalette.BorderGlow.copy(alpha = 0.8f), RoundedCornerShape(8.dp))
                            .clickable { onCommandInputChange(chip) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Abbrechen", color = CyberPalette.TextSecondary, fontSize = 12.sp)
                }
                Button(
                    onClick = onSubmit,
                    enabled = commandInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CyberPalette.NeonCyan,
                        contentColor = CyberPalette.VoidBg,
                        disabledContainerColor = CyberPalette.PanelElevated,
                        disabledContentColor = CyberPalette.TextMuted,
                    ),
                    shape = RoundedCornerShape(9.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.size(5.dp))
                    Text("Ausführen", fontSize = 12.sp)
                }
            }
        }
    }
}
