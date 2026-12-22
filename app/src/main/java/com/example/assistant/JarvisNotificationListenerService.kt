package com.example.assistant

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class CapturedNotification(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val isMissedCall: Boolean,
    val isMessage: Boolean,
    val timestampMs: Long,
    val isGroupConversation: Boolean = false,
    val conversationTitle: String = "",
    val isMentionForOwner: Boolean = false,
    val canInlineReply: Boolean = false
)

object NotificationVaultBridge {
    private val _notifications = MutableStateFlow<List<CapturedNotification>>(emptyList())
    val notifications: StateFlow<List<CapturedNotification>> = _notifications.asStateFlow()

    private val _listenerConnected = MutableStateFlow(false)
    val listenerConnected: StateFlow<Boolean> = _listenerConnected.asStateFlow()

    private const val DEDUPE_WINDOW_MS = 60_000L
    private const val FRESH_THREAD_WINDOW_MS = 10 * 60_000L

    private val recentSignatures = ConcurrentHashMap<String, Long>()
    private val replyActions = ConcurrentHashMap<String, Pair<Notification.Action, RemoteInput>>()

    @Volatile
    var lastNotifiedThread: CapturedNotification? = null
        private set

    /**
     * Hook registered by JarvisCommandCoordinator for proactive voice/alert prompts on new messages,
     * group @mentions, or missed calls.
     */
    @Volatile
    var onProactiveMessage: ((CapturedNotification) -> Unit)? = null

    fun setConnected(connected: Boolean) {
        _listenerConnected.value = connected
    }

    /**
     * Records a notification with 60-second anti-spam deduplication.
     * Returns true if this item is genuinely new (not seen within the dedupe window).
     */
    fun record(item: CapturedNotification, nowMs: Long = System.currentTimeMillis()): Boolean {
        val signature = "${item.key}|${item.text.hashCode()}"
        pruneExpiredSignatures(nowMs)
        val previousSeenAt = recentSignatures[signature]
        if (previousSeenAt != null && (nowMs - previousSeenAt) < DEDUPE_WINDOW_MS) {
            return false
        }
        recentSignatures[signature] = nowMs

        val current = _notifications.value.filterNot { it.key == item.key }.toMutableList()
        current.add(0, item)
        _notifications.value = current.take(40)

        if (item.isMessage || item.isMentionForOwner || item.isMissedCall) {
            lastNotifiedThread = item
        }
        return true
    }

    fun storeReplyAction(key: String, action: Notification.Action, remoteInput: RemoteInput) {
        replyActions[key] = action to remoteInput
    }

    fun canReplyTo(key: String): Boolean = replyActions.containsKey(key)

    fun getFreshLastNotifiedThread(
        maxAgeMs: Long = FRESH_THREAD_WINDOW_MS,
        nowMs: Long = System.currentTimeMillis()
    ): CapturedNotification? {
        val thread = lastNotifiedThread ?: _notifications.value.firstOrNull { it.isMessage || it.isMentionForOwner }
        return thread?.takeIf { (nowMs - it.timestampMs).coerceAtLeast(0L) <= maxAgeMs || it.timestampMs == 0L }
    }

    fun sendInlineReply(context: Context, key: String, replyText: String): Boolean {
        val cleanText = replyText.trim()
        if (cleanText.isBlank()) return false
        val pair = replyActions[key] ?: return false
        val (action, remoteInput) = pair
        val fillInIntent = Intent()
        val results = Bundle().apply {
            putCharSequence(remoteInput.resultKey, cleanText)
        }
        RemoteInput.addResultsToIntent(arrayOf(remoteInput), fillInIntent, results)
        return runCatching {
            action.actionIntent.send(context, 0, fillInIntent)
            true
        }.onFailure {
            AccessibilityDiagnostics.recordNonFatalError("NotificationVault.inlineReply", it)
        }.getOrDefault(false)
    }

    fun sendReplyToLastNotification(context: Context, replyText: String): Pair<Boolean, String> {
        val cleanText = replyText.trim()
        if (cleanText.isBlank()) {
            return false to "I need the reply message text first, Sir (${ZyraxFailureCode.MISSING_DETAIL.code})."
        }
        val target = getFreshLastNotifiedThread()
            ?: return false to "No recent incoming message notification is available to reply to right now, Sir."
        if (!canReplyTo(target.key)) {
            return false to "The notification from ${target.title} on ${target.appLabel} does not support direct inline reply (${ZyraxFailureCode.UNSUPPORTED_BY_APP.code}). Open ${target.appLabel} to reply."
        }
        val sent = sendInlineReply(context, target.key, cleanText)
        return if (sent) {
            val where = if (target.isGroupConversation && target.conversationTitle.isNotBlank()) {
                "${target.title} in ${target.conversationTitle}"
            } else {
                target.title
            }
            true to "Sent inline reply to $where on ${target.appLabel}: \"$cleanText\"."
        } else {
            false to "Android rejected the inline reply to ${target.title} (${ZyraxFailureCode.UNSUPPORTED_BY_APP.code}). The notification may have expired."
        }
    }

    fun removeByKey(key: String) {
        _notifications.value = _notifications.value.filterNot { it.key == key }
        replyActions.remove(key)
        if (lastNotifiedThread?.key == key) {
            lastNotifiedThread = _notifications.value.firstOrNull { it.isMessage || it.isMentionForOwner || it.isMissedCall }
        }
    }

    fun clearAll() {
        _notifications.value = emptyList()
        recentSignatures.clear()
        replyActions.clear()
        lastNotifiedThread = null
    }

    private fun pruneExpiredSignatures(nowMs: Long) {
        if (recentSignatures.size < 64) return
        val iter = recentSignatures.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (nowMs - entry.value >= DEDUPE_WINDOW_MS) iter.remove()
        }
    }

    fun isAccessGranted(context: Context): Boolean {
        return runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        }.getOrDefault(false)
    }

    fun openAccessSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildSummary(queryLower: String = ""): String {
        val list = _notifications.value
        if (list.isEmpty()) {
            return "You have no unread notifications right now, Sir."
        }
        if (queryLower.contains("mention")) {
            val mentions = list.filter { it.isMentionForOwner }
            return if (mentions.isEmpty()) {
                "No group mentions found in your notifications right now, Sir."
            } else {
                val summary = mentions.take(4).joinToString(". ") {
                    val grp = it.conversationTitle.ifBlank { it.appLabel }
                    "${it.title} in $grp: ${it.text.take(80)}"
                }
                "Mentions for you, Sir: $summary. Say 'reply saying ...' to answer inline."
            }
        }
        if (queryLower.contains("missed call")) {
            val missed = list.filter { it.isMissedCall }
            return if (missed.isEmpty()) {
                "You have no missed calls logged, Sir."
            } else {
                val callers = missed.take(4).joinToString(", ") { "${it.title} (${it.text})" }
                "You have ${missed.size} missed call(s), Sir: $callers."
            }
        }
        if (queryLower.contains("text") || queryLower.contains("message") || queryLower.contains("whatsapp")) {
            val msgs = list.filter { it.isMessage }
            return if (msgs.isEmpty()) {
                "No unread text messages in your notification tray right now, Sir."
            } else {
                val summary = msgs.take(4).joinToString(". ") {
                    val groupTag = if (it.isGroupConversation && it.conversationTitle.isNotBlank()) " (${it.conversationTitle})" else ""
                    val mentionTag = if (it.isMentionForOwner) " [mentioned you]" else ""
                    "${it.appLabel} from ${it.title}$groupTag$mentionTag: ${it.text.take(80)}"
                }
                "Recent messages, Sir: $summary. Say 'reply saying ...' if you'd like me to respond."
            }
        }
        val top = list.take(5).joinToString(". ") {
            "${it.appLabel} — ${it.title}: ${it.text.take(70)}"
        }
        return "You have ${list.size} notification(s), Sir. $top"
    }
}

class JarvisNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        NotificationVaultBridge.setConnected(true)
        runCatching {
            activeNotifications?.forEach { sbn -> captureSbn(sbn, notifyProactively = false) }
        }
    }

    override fun onListenerDisconnected() {
        NotificationVaultBridge.setConnected(false)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        runCatching { captureSbn(sbn, notifyProactively = true) }
            .onFailure { AccessibilityDiagnostics.recordNonFatalError("NotificationListener.posted", it) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn != null) {
            runCatching { NotificationVaultBridge.removeByKey(sbn.key) }
        }
    }

    private fun captureSbn(sbn: StatusBarNotification, notifyProactively: Boolean) {
        val pkg = sbn.packageName ?: return
        if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui") return
        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        val extras = notification.extras ?: return
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val rawText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim().orEmpty()
        val isGroup = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false) ||
            conversationTitle.isNotBlank()

        // Prefer MessagingStyle EXTRA_MESSAGES for exact latest sender & message body (handles groups cleanly)
        var styleSender = ""
        var styleText = ""
        val messages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES, Bundle::class.java)
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.mapNotNull { it as? Bundle }?.toTypedArray()
        }
        val lastMsgBundle = messages?.lastOrNull()
        if (lastMsgBundle != null) {
            styleText = lastMsgBundle.getCharSequence("text")?.toString()?.trim().orEmpty()
            styleSender = lastMsgBundle.getCharSequence("sender")?.toString()?.trim().orEmpty()
            if (styleSender.isBlank() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val senderPerson = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    lastMsgBundle.getParcelable("sender_person", android.app.Person::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    lastMsgBundle.getParcelable("sender_person") as? android.app.Person
                }
                styleSender = senderPerson?.name?.toString()?.trim().orEmpty()
            }
        }

        val title = styleSender.ifBlank { rawTitle }
        val text = styleText.ifBlank { bigText.ifBlank { rawText } }
        if (title.isBlank() && text.isBlank()) return

        val appLabel = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg.substringAfterLast('.'))

        val sig = "$pkg $title $text $conversationTitle".lowercase(Locale.US)
        val isMissedCall = notification.category == Notification.CATEGORY_MISSED_CALL ||
            sig.contains("missed call")
        val isMessage = notification.category == Notification.CATEGORY_MESSAGE ||
            pkg.contains("whatsapp") ||
            pkg.contains("messaging") ||
            pkg.contains("mms") ||
            pkg.contains("telegram") ||
            pkg.contains("instagram") ||
            pkg.contains("snapchat") ||
            pkg.contains("signal") ||
            pkg.contains("discord") ||
            pkg.contains("slack") ||
            pkg.contains("teams") ||
            pkg.contains("messenger")

        val isMention = ZyraxReliabilityCore.isMentionForOwner("$title $text $conversationTitle")

        // Capture inline RemoteInput reply action if provided by the messaging app
        var replyAvailable = false
        notification.actions?.forEach { action ->
            val remoteInput = action.remoteInputs?.firstOrNull { it.allowFreeFormInput }
            if (remoteInput != null && action.actionIntent != null) {
                NotificationVaultBridge.storeReplyAction(sbn.key, action, remoteInput)
                replyAvailable = true
            }
        }

        val captured = CapturedNotification(
            key = sbn.key,
            packageName = pkg,
            appLabel = appLabel,
            title = title.ifBlank { appLabel },
            text = text,
            isMissedCall = isMissedCall,
            isMessage = isMessage,
            timestampMs = sbn.postTime,
            isGroupConversation = isGroup,
            conversationTitle = conversationTitle,
            isMentionForOwner = isMention,
            canInlineReply = replyAvailable
        )
        val isNew = NotificationVaultBridge.record(captured)
        if (notifyProactively && isNew && (isMessage || isMissedCall || isMention)) {
            NotificationVaultBridge.onProactiveMessage?.invoke(captured)
        }
    }
}
