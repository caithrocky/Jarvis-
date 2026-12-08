package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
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
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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

    val isBatteryExempt = remember(context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.isIgnoringBatteryOptimizations(context.packageName) == true
            }.getOrDefault(false)
        } else {
            true
        }
    }

    val requestBatteryExemption = {
        val launched = runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:${context.packageName}")
                )
            )
            true
        }.getOrDefault(false)
        if (!launched) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
        Unit
    }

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

    val installingSource = remember(context) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getInstallerPackageName(context.packageName)
            }
        }.getOrNull().orEmpty()
    }
    val installedViaBrowserOrSideload = remember(installingSource) {
        installingSource != "com.android.vending" &&
            (installingSource.isBlank() ||
                installingSource.contains("chrome", ignoreCase = true) ||
                installingSource.contains("browser", ignoreCase = true) ||
                installingSource.contains("packageinstaller", ignoreCase = true) ||
                installingSource.contains("documentsui", ignoreCase = true) ||
                installingSource.contains("download", ignoreCase = true))
    }

    val openPlayStoreSessionInstallers = {
        val openedMarket = runCatching {
            context.startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("market://search?q=APK+Installer")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)
        if (!openedMarket) {
            runCatching {
                context.startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/search?q=APK+Installer&c=apps")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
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
                        text = "Android flagged ZYRAX as \"This service is malfunctioning\" after battery saver or Phone Master stopped the background helper.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "1. Clear the malfunction flag:",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = WarningAmber
                    )
                    Text(
                        text = "Tap Open Accessibility Settings -> select ZYRAX -> switch Use ZYRAX OFF, then back ON once to reset Android's cached error.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "2. Keep it running reliably (HiOS / Android):",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = ArcCyan
                    )
                    Text(
                        text = "Tap Exempt Battery Optimization below, and in App Info enable Auto-start & Unrestricted Battery (plus Lock ZYRAX in Recent Apps).",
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
                            requestBatteryExemption()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("dialog_exempt_battery_btn")
                    ) {
                        Text(
                            if (isBatteryExempt) "Battery Optimization Exempted (Review)"
                            else "Exempt Battery Optimization"
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            openAppBatteryAndInfo()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("dialog_battery_info_btn")
                    ) {
                        Text("Open App Info & Auto-Start")
                    }
                } else {
                    Text(
                        text = "Turning on ZYRAX in Android Accessibility Settings lets ZYRAX read visible screen items, analyze open websites or apps, fill saved credentials on command, guide ID photo or OTP steps, tap buttons, scroll, zoom, and perform Back/Home navigation. Passwords remain encrypted on your device.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (installedViaBrowserOrSideload) {
                        Text(
                            text = "Missing 3-Dot Button for Restricted Settings?",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = WarningAmber
                        )
                        Text(
                            text = "Android hides the 3-dot menu until the block is triggered first:\n" +
                                "1. Tap \"Open Accessibility Settings\" below -> tap ZYRAX -> press OK on \"Restricted setting\".\n" +
                                "2. Tap \"Open App Info\" -> tap Force Stop (on Infinix/Tecno HiOS) -> the 3 dots (⋮) -> Allow restricted settings appear.\n" +
                                "3. Still missing on HiOS? Reinstall the ZYRAX APK using a session APK Installer from Google Play instead of Chrome.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        Text(
                            text = "Tip: To prevent Android or HiOS Phone Master from stopping ZYRAX in the background, exempt Battery Optimization and allow Auto-start in App Info.",
                            style = MaterialTheme.typography.bodySmall,
                            color = jc.mutedSlate
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            requestBatteryExemption()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("dialog_exempt_battery_btn")
                    ) {
                        Text(
                            if (isBatteryExempt) "Battery Optimization Exempted"
                            else "Exempt Battery Optimization"
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            openAppBatteryAndInfo()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("dialog_battery_info_btn")
                    ) {
                        Text(
                            if (installedViaBrowserOrSideload) "Step 2: Open App Info (Force Stop & ⋮)"
                            else "Open App Info & Auto-Start"
                        )
                    }
                    if (installedViaBrowserOrSideload) {
                        OutlinedButton(
                            onClick = {
                                onDismiss()
                                openPlayStoreSessionInstallers()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("dialog_play_apk_installer_btn")
                        ) {
                            Text("Bypass Chrome Lock (Play APK Installer)")
                        }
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
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("dialog_open_accessibility_btn")
            ) {
                Text(
                    if (!needsRepair && installedViaBrowserOrSideload) "Step 1: Open Accessibility Settings"
                    else "Open Accessibility Settings"
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("dialog_cancel_accessibility_btn")
            ) {
                Text("Cancel")
            }
        }
    )
}

