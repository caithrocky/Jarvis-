package com.example.ui.components

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.assistant.AccessibilityHealthState
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.LocalJarvisColors
import com.example.ui.theme.WarningAmber

@Composable
fun ScreenHelperDisclosureDialog(
    healthState: AccessibilityHealthState,
    lastFailure: String?,
    onDismiss: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    val context = LocalContext.current
    val jc = LocalJarvisColors.current
    val needsRepair = healthState == AccessibilityHealthState.MALFUNCTION_DETECTED ||
        healthState == AccessibilityHealthState.PERMISSION_ENABLED_NOT_CONNECTED

    val openAppBatteryAndInfo = {
        val opened = runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}")
                )
            )
            true
        }.getOrDefault(false)
        if (!opened) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
        Unit
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (needsRepair) "Repair ZYRAX Screen Helper" else "Enable ZYRAX Screen Helper?"
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (needsRepair) {
                    Text(
                        text = "Android stopped or flagged ZYRAX as \"This service is malfunctioning\" after the background service was killed when closing apps.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "1. Fix it right now:",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = WarningAmber
                    )
                    Text(
                        text = "Tap Open Accessibility Settings -> select ZYRAX -> switch Use ZYRAX OFF, then back ON to clear Android's error flag.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "2. Stop this happening when you close ZYRAX:",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = ArcCyan
                    )
                    Text(
                        text = "In App Battery & Info, set Battery to Unrestricted and allow Auto-start / Background running. Also open Recent Apps and tap Lock (or swipe down) on ZYRAX so swiping Clear doesn't kill the Screen Helper.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (!lastFailure.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "Diagnostic: $lastFailure",
                            style = MaterialTheme.typography.bodySmall,
                            color = jc.mutedSlate
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            openAppBatteryAndInfo()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dialog_battery_info_btn")
                    ) {
                        Text("Open App Battery & Info")
                    }
                } else {
                    Text(
                        text = "Turning on ZYRAX in Android Accessibility Settings lets ZYRAX read visible screen items, analyze open websites or apps, fill saved credentials on command, guide ID photo or OTP steps, tap buttons, scroll, zoom, and perform Back/Home navigation. Passwords remain encrypted on your device.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Tip: To prevent Android from stopping ZYRAX when you swipe apps closed, set Battery to Unrestricted in App Info and Lock ZYRAX in Recent Apps.",
                        style = MaterialTheme.typography.bodySmall,
                        color = jc.mutedSlate
                    )
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            openAppBatteryAndInfo()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dialog_battery_info_btn")
                    ) {
                        Text("App Battery & Info")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onDismiss()
                    onOpenAccessibilitySettings()
                },
                modifier = Modifier.testTag("dialog_open_accessibility_btn")
            ) {
                Text("Open Accessibility Settings")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dialog_cancel_accessibility_btn")
            ) {
                Text("Cancel")
            }
        }
    )
}
