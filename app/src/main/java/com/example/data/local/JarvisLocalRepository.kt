package com.example.data.local

import kotlinx.coroutines.flow.Flow

class JarvisLocalRepository(private val db: JarvisDatabase) {
    val messages: Flow<List<ConversationMessageEntity>> = db.conversationDao().observeMessages()
    val memories: Flow<List<MemoryFactEntity>> = db.memoryDao().observeMemories()
    val latestConversationSummary: Flow<ConversationSummaryEntity?> = db.conversationSummaryDao().observeSummary()
    val monitoringTasks: Flow<List<MonitoringTaskEntity>> = db.monitoringTaskDao().observeTasks()
    val orderAudits: Flow<List<OrderAuditEntity>> = db.orderAuditDao().observeAudits()
    val alerts: Flow<List<AlertNotificationEntity>> = db.alertNotificationDao().observeAlerts()
    val aiLogs: Flow<List<AiActivityLogEntity>> = db.aiActivityDao().observeLogs()
    val learnedApps: Flow<List<DeviceAppKnowledgeEntity>> = db.deviceKnowledgeDao().observeLearnedApps()
    val learnedWorkflows: Flow<List<LearnedWorkflowEntity>> = db.deviceKnowledgeDao().observeWorkflows()
    val ownerHabits: Flow<List<OwnerHabitEntity>> = db.deviceKnowledgeDao().observeOwnerHabits()
    val scheduledAutomations: Flow<List<ScheduledAutomationEntity>> = db.scheduledAutomationDao().observeAutomations()

    suspend fun getRecentMessages(limit: Int = 16): List<ConversationMessageEntity> =
        db.conversationDao().getRecentMessages(limit).reversed()

    suspend fun getAllMessagesSnapshot(): List<ConversationMessageEntity> =
        db.conversationDao().getAllMessagesSnapshot()

    suspend fun getMessageCount(): Int = db.conversationDao().countMessages()

    suspend fun saveMessage(
        role: String,
        content: String,
        modelUsed: String,
        isVoice: Boolean,
        toolSummary: String? = null
    ) {
        db.conversationDao().insertMessage(
            ConversationMessageEntity(
                role = role,
                content = content,
                modelUsed = modelUsed,
                isVoice = isVoice,
                toolSummary = toolSummary
            )
        )
    }

    suspend fun clearConversationHistory(archiveSummary: String? = null) {
        if (!archiveSummary.isNullOrBlank()) {
            saveConversationSummary(
                summary = archiveSummary,
                messageCountCovered = 0,
                lastMessageTimestampMs = System.currentTimeMillis()
            )
        }
        db.conversationDao().clearAll()
    }

    suspend fun getLatestConversationSummary(): ConversationSummaryEntity? =
        db.conversationSummaryDao().getSummary()

    suspend fun saveConversationSummary(
        summary: String,
        messageCountCovered: Int,
        lastMessageTimestampMs: Long
    ) {
        val clean = summary.trim()
        if (clean.isBlank()) return
        db.conversationSummaryDao().upsertSummary(
            ConversationSummaryEntity(
                id = 1L,
                summary = clean.take(1800),
                messageCountCovered = messageCountCovered,
                lastMessageTimestampMs = lastMessageTimestampMs,
                updatedAtMs = System.currentTimeMillis()
            )
        )
    }

    suspend fun clearConversationSummary() = db.conversationSummaryDao().clearSummary()

    suspend fun getRecentMemories(): List<MemoryFactEntity> = db.memoryDao().getRecentMemories()

    suspend fun getAllMemoriesSnapshot(): List<MemoryFactEntity> = db.memoryDao().getAllMemoriesSnapshot()

    suspend fun saveMemory(category: String, summary: String) {
        upsertMemoryFact(category, summary)
    }

    suspend fun upsertMemoryFact(category: String, summary: String): Boolean {
        val cleanCategory = category.trim().lowercase().ifBlank { "preference" }
        val cleanSummary = summary.trim().replace(Regex("\\s+"), " ").take(280)
        if (cleanSummary.length < 4) return false

        val normalizedNew = normalizeFactKey(cleanSummary)
        val existing = db.memoryDao().getAllMemoriesSnapshot()
        val match = existing.firstOrNull { current ->
            val currentNorm = normalizeFactKey(current.summary)
            currentNorm == normalizedNew ||
                (currentNorm.length >= 14 && normalizedNew.contains(currentNorm)) ||
                (normalizedNew.length >= 14 && currentNorm.contains(normalizedNew)) ||
                (current.category.equals(cleanCategory, ignoreCase = true) && sharesKeyPrefix(currentNorm, normalizedNew))
        }
        val now = System.currentTimeMillis()
        if (match != null) {
            val chosen = if (cleanSummary.length >= match.summary.length) cleanSummary else match.summary
            db.memoryDao().refreshMemoryById(match.id, cleanCategory, chosen, now)
        } else {
            db.memoryDao().insertMemory(
                MemoryFactEntity(category = cleanCategory, summary = cleanSummary, createdAtMs = now)
            )
        }
        return true
    }

    private fun normalizeFactKey(text: String): String = text
        .lowercase()
        .replace(Regex("[^a-z0-9\\s:]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun sharesKeyPrefix(a: String, b: String): Boolean {
        val prefixA = a.substringBefore(":", "")
        val prefixB = b.substringBefore(":", "")
        return prefixA.length >= 4 && prefixA == prefixB
    }

    suspend fun updateMemory(id: Long, summary: String) {
        if (summary.isNotBlank()) {
            db.memoryDao().updateMemoryById(id, summary.trim())
        }
    }

    suspend fun deleteMemory(id: Long) = db.memoryDao().deleteMemoryById(id)

    suspend fun clearAllMemories() = db.memoryDao().clearAllMemories()

    suspend fun addMonitoringTask(task: MonitoringTaskEntity): Long =
        db.monitoringTaskDao().upsertTask(task)

    suspend fun getActiveMonitoringTasks(): List<MonitoringTaskEntity> =
        db.monitoringTaskDao().getActiveTasks()

    suspend fun toggleTaskActive(id: Long, active: Boolean) =
        db.monitoringTaskDao().setTaskActive(id, active)

    suspend fun updateTaskState(id: Long, price: Double?, triggeredMs: Long?) =
        db.monitoringTaskDao().updateTaskState(id, price, triggeredMs)

    suspend fun deleteMonitoringTask(id: Long) = db.monitoringTaskDao().deleteTask(id)

    suspend fun logOrderAudit(audit: OrderAuditEntity) = db.orderAuditDao().insertAudit(audit)

    suspend fun logAlert(
        category: String,
        title: String,
        message: String,
        severity: String,
        symbol: String? = null
    ) {
        db.alertNotificationDao().insertAlert(
            AlertNotificationEntity(
                category = category,
                title = title,
                message = message,
                severity = severity,
                symbol = symbol
            )
        )
    }

    suspend fun markAllAlertsRead() = db.alertNotificationDao().markAllRead()

    suspend fun clearAlerts() = db.alertNotificationDao().clearAll()

    suspend fun logAiActivity(actionType: String, detail: String) {
        db.aiActivityDao().insertLog(AiActivityLogEntity(actionType = actionType, detail = detail))
    }

    suspend fun getRecentAiActivity(limit: Int = 25): List<AiActivityLogEntity> =
        db.aiActivityDao().getRecentLogsSnapshot(limit)

    suspend fun searchAiActivity(query: String): List<AiActivityLogEntity> {
        val cleaned = query.trim().replace("%", "").replace("_", "")
        if (cleaned.isBlank()) return getRecentAiActivity(25)
        return db.aiActivityDao().searchLogs("%$cleaned%")
    }

    suspend fun clearAiActivity() = db.aiActivityDao().clearAllLogs()

    suspend fun upsertDeviceApps(apps: List<DeviceAppKnowledgeEntity>) =
        db.deviceKnowledgeDao().upsertApps(apps)

    suspend fun upsertDeviceApp(app: DeviceAppKnowledgeEntity) =
        db.deviceKnowledgeDao().upsertApp(app)

    suspend fun deleteDeviceApp(packageName: String) =
        db.deviceKnowledgeDao().deleteApp(packageName)

    suspend fun getAllDeviceAppsSnapshot(): List<DeviceAppKnowledgeEntity> =
        db.deviceKnowledgeDao().getAllLearnedAppsSnapshot()

    suspend fun getTopWorkflows(): List<LearnedWorkflowEntity> =
        db.deviceKnowledgeDao().getTopWorkflowsSnapshot()

    suspend fun saveLearnedWorkflow(targetPackageOrSite: String, goalPhrase: String, stepsSummary: String) {
        db.deviceKnowledgeDao().insertWorkflow(
            LearnedWorkflowEntity(
                targetPackageOrSite = targetPackageOrSite,
                goalPhrase = goalPhrase,
                stepsSummary = stepsSummary
            )
        )
    }

    suspend fun upsertOwnerHabit(habit: OwnerHabitEntity) =
        db.deviceKnowledgeDao().upsertHabit(habit)

    suspend fun getTopHabits(): List<OwnerHabitEntity> =
        db.deviceKnowledgeDao().getTopHabitsSnapshot()

    suspend fun clearLearnedHabitsAndWorkflows() {
        db.deviceKnowledgeDao().clearWorkflows()
        db.deviceKnowledgeDao().clearHabits()
    }

    suspend fun getActiveScheduledAutomations(): List<ScheduledAutomationEntity> =
        db.scheduledAutomationDao().getActiveAutomationsSnapshot()

    suspend fun getScheduledAutomationById(id: Long): ScheduledAutomationEntity? =
        db.scheduledAutomationDao().getById(id)

    suspend fun upsertScheduledAutomation(task: ScheduledAutomationEntity): Long =
        db.scheduledAutomationDao().upsertAutomation(task)

    suspend fun setScheduledAutomationEnabled(id: Long, enabled: Boolean) =
        db.scheduledAutomationDao().setEnabled(id, enabled)

    suspend fun recordScheduledAutomationRun(
        id: Long,
        nextTriggerMs: Long,
        enabled: Boolean,
        runAtMs: Long,
        outcome: String
    ) = db.scheduledAutomationDao().recordExecution(id, nextTriggerMs, enabled, runAtMs, outcome)

    suspend fun deleteScheduledAutomation(id: Long) =
        db.scheduledAutomationDao().deleteAutomation(id)
}
