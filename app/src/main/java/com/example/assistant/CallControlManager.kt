package com.example.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.example.JarvisApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CallActionResult(
    val success: Boolean,
    val message: String
)

/**
 * Real Android telephony & call control manager.
 * Supports hands-free answering, declining/ending, speakerphone routing,
 * TelecomManager system APIs, and Accessibility InCall fallback.
 */
object CallControlManager {

    private val _isCallRinging = MutableStateFlow(false)
    val isCallRinging: StateFlow<Boolean> = _isCallRinging.asStateFlow()

    private val _isCallActive = MutableStateFlow(false)
    val isCallActive: StateFlow<Boolean> = _isCallActive.asStateFlow()

    private val _lastCallerDisplay = MutableStateFlow("")
    val lastCallerDisplay: StateFlow<String> = _lastCallerDisplay.asStateFlow()

    fun hasCallAnswerPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) ==
                PackageManager.PERMISSION_GRANTED
        } else true

    fun hasPhoneStatePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

    internal fun updateCallState(state: String?, incomingNumber: String?) {
        when (state?.uppercase()) {
            "RINGING", TelephonyManager.EXTRA_STATE_RINGING -> {
                _isCallRinging.value = true
                _isCallActive.value = false
                if (!incomingNumber.isNullOrBlank()) {
                    _lastCallerDisplay.value = incomingNumber.trim()
                }
            }
            "OFFHOOK", TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                _isCallRinging.value = false
                _isCallActive.value = true
            }
            "IDLE", TelephonyManager.EXTRA_STATE_IDLE -> {
                _isCallRinging.value = false
                _isCallActive.value = false
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun answerRingingCall(context: Context): CallActionResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && hasCallAnswerPermission(context)) {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            val answered = runCatching {
                @Suppress("DEPRECATION")
                tm?.acceptRingingCall()
                true
            }.getOrDefault(false)
            if (answered) {
                _isCallRinging.value = false
                _isCallActive.value = true
                val caller = _lastCallerDisplay.value.ifBlank { "caller" }
                return CallActionResult(true, "Answered the call from $caller, Boss.")
            }
        }

        // Accessibility fallback for OEM dialers or before runtime permission grant
        if (JarvisAccessibilityClient.ensureConnected(context)) {
            val labels = listOf("Answer", "Accept", "Pick up", "Swipe to answer", "Accept call")
            for (lbl in labels) {
                val res = JarvisAccessibilityClient.clickNodeByText(context, lbl)
                if (res.success) {
                    _isCallRinging.value = false
                    _isCallActive.value = true
                    return CallActionResult(true, "Answered the incoming call on screen, Boss.")
                }
            }
        }

        return if (!hasCallAnswerPermission(context)) {
            CallActionResult(
                false,
                "Please allow Phone Call Answering permission in Settings → Permissions Health so I can answer calls automatically, Boss."
            )
        } else {
            CallActionResult(false, "I couldn't detect an active ringing call to answer right now, Boss.")
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun endOrDeclineCall(context: Context): CallActionResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && hasCallAnswerPermission(context)) {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            val ended = runCatching {
                @Suppress("DEPRECATION")
                tm?.endCall() == true
            }.getOrDefault(false)
            if (ended) {
                _isCallRinging.value = false
                _isCallActive.value = false
                return CallActionResult(true, "Call ended, Boss.")
            }
        }

        if (JarvisAccessibilityClient.ensureConnected(context)) {
            val labels = listOf("Decline", "Reject", "End call", "Hang up", "End")
            for (lbl in labels) {
                val res = JarvisAccessibilityClient.clickNodeByText(context, lbl)
                if (res.success) {
                    _isCallRinging.value = false
                    _isCallActive.value = false
                    return CallActionResult(true, "Declined/ended the call on screen, Boss.")
                }
            }
        }

        return if (!hasCallAnswerPermission(context)) {
            CallActionResult(
                false,
                "Please allow Phone Call Answering permission in Settings so I can hang up or decline calls hands-free, Boss."
            )
        } else {
            CallActionResult(false, "No active or ringing call was found to end, Boss.")
        }
    }

    fun setSpeakerphone(context: Context, enabled: Boolean): CallActionResult {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return CallActionResult(false, "Audio manager unavailable.")
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (enabled) {
                    val speaker = am.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    }
                    if (speaker != null) am.setCommunicationDevice(speaker) else false
                } else {
                    am.clearCommunicationDevice()
                    true
                }
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = enabled
                true
            }
        }.getOrDefault(false)
        return if (ok) {
            CallActionResult(true, if (enabled) "Speakerphone is on, Boss." else "Switched back from speakerphone, Boss.")
        } else {
            CallActionResult(false, "Couldn't switch speakerphone right now, Boss.")
        }
    }
}

/**
 * Announces incoming calls hands-free when ZYRAX is enabled so Rocky can say "answer the call" or "decline".
 */
class IncomingCallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        @Suppress("DEPRECATION")
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
        CallControlManager.updateCallState(state, number)

        if (state == TelephonyManager.EXTRA_STATE_RINGING) {
            val app = context.applicationContext as? JarvisApplication ?: return
            val caller = number?.takeIf { it.isNotBlank() } ?: "an incoming caller"
            runCatching {
                app.commandCoordinator.onIncomingCallRinging(caller)
            }
        }
    }
}
