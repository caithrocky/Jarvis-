package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "conversation_messages")
data class ConversationMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String, // "user", "assistant", "tool"
    val content: String,
    val modelUsed: String,
    val isVoice: Boolean,
    val toolSummary: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "memory_facts")
data class MemoryFactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String, // "preference", "context", "strategy"
    val summary: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "monitoring_tasks")
data class MonitoringTaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val symbol: String,
    val ruleType: String, // "PCT_MOVE", "PRICE_ABOVE", "PRICE_BELOW", "BREAKOUT", "MORNING_BRIEF", "PORTFOLIO_WATCH", "NEWS_EVENT"
    val thresholdValue: Double,
    val isActive: Boolean = true,
    val lastBaselinePrice: Double? = null,
    val lastTriggeredMs: Long? = null,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "order_audits")
data class OrderAuditEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val brokerName: String,
    val environment: String, // "DEMO" or "LIVE"
    val symbol: String,
    val side: String,
    val amountUsd: Double,
    val entryPrice: Double,
    val stopLoss: Double?,
    val takeProfit: Double?,
    val operatingMode: String,
    val status: String, // "EXECUTED", "BLOCKED", "FAILED", "CANCELLED"
    val brokerOrderId: String? = null,
    val resultMessage: String,
    val timestampMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "alert_notifications")
data class AlertNotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String, // "MARKET", "OPPORTUNITY", "NEWS", "TRADE", "BROKER", "SYSTEM"
    val title: String,
    val message: String,
    val severity: String, // "INFO", "WARNING", "CRITICAL"
    val symbol: String? = null,
    val isRead: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "ai_activity_logs")
data class AiActivityLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val actionType: String,
    val detail: String,
    val timestampMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "configured_symbols")
data class ConfiguredSymbolEntity(
    @PrimaryKey val symbol: String,
    val displayName: String,
    val assetClass: String,
    val isEnabled: Boolean = true,
    val sortOrder: Int = 0,
    val addedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "cached_market_quotes")
data class CachedMarketQuoteEntity(
    @PrimaryKey val symbol: String,
    val displayName: String,
    val assetClass: String,
    val price: Double,
    val previousPrice: Double,
    val change: Double,
    val changePercent: Double,
    val high24h: Double,
    val low24h: Double,
    val volume: Double?,
    val volatilityLabel: String,
    val supportLevel: Double?,
    val resistanceLevel: Double?,
    val marketSession: String,
    val tradingHours: String,
    val freshness: String,
    val sourceName: String,
    val updatedAtMs: Long
)

@Entity(tableName = "device_app_knowledge")
data class DeviceAppKnowledgeEntity(
    @PrimaryKey val packageName: String,
    val appName: String,
    val category: String,
    val discoveredScreensSummary: String = "",
    val usageCount: Int = 0,
    val lastStudiedMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "learned_workflows")
data class LearnedWorkflowEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val targetPackageOrSite: String,
    val goalPhrase: String,
    val stepsSummary: String,
    val successCount: Int = 1,
    val updatedMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "owner_habits")
data class OwnerHabitEntity(
    @PrimaryKey val habitKey: String,
    val category: String,
    val summary: String,
    val confidenceScore: Float = 0.6f,
    val updatedMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "scheduled_automations")
data class ScheduledAutomationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val commandPrompt: String,
    val triggerAtMs: Long,
    val repeatDaily: Boolean = false,
    val isEnabled: Boolean = true,
    val lastRunAtMs: Long? = null,
    val lastOutcome: String? = null,
    val source: String = "USER", // "USER" or "AI"
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "conversation_summaries")
data class ConversationSummaryEntity(
    @PrimaryKey val id: Long = 1L,
    val summary: String,
    val messageCountCovered: Int = 0,
    val lastMessageTimestampMs: Long = 0L,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversation_messages ORDER BY timestampMs ASC")
    fun observeMessages(): Flow<List<ConversationMessageEntity>>

    @Query("SELECT * FROM conversation_messages ORDER BY timestampMs ASC")
    suspend fun getAllMessagesSnapshot(): List<ConversationMessageEntity>

    @Query("SELECT * FROM conversation_messages ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getRecentMessages(limit: Int): List<ConversationMessageEntity>

    @Query("SELECT COUNT(*) FROM conversation_messages")
    suspend fun countMessages(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ConversationMessageEntity): Long

    @Query("DELETE FROM conversation_messages")
    suspend fun clearAll()
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memory_facts ORDER BY createdAtMs DESC")
    fun observeMemories(): Flow<List<MemoryFactEntity>>

    @Query("SELECT * FROM memory_facts ORDER BY createdAtMs DESC LIMIT 25")
    suspend fun getRecentMemories(): List<MemoryFactEntity>

    @Query("SELECT * FROM memory_facts ORDER BY createdAtMs DESC")
    suspend fun getAllMemoriesSnapshot(): List<MemoryFactEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemory(memory: MemoryFactEntity): Long

    @Query("UPDATE memory_facts SET category = :category, summary = :summary, createdAtMs = :createdAtMs WHERE id = :id")
    suspend fun refreshMemoryById(id: Long, category: String, summary: String, createdAtMs: Long)

    @Query("UPDATE memory_facts SET summary = :summary WHERE id = :id")
    suspend fun updateMemoryById(id: Long, summary: String)

    @Query("DELETE FROM memory_facts WHERE id = :id")
    suspend fun deleteMemoryById(id: Long)

    @Query("DELETE FROM memory_facts")
    suspend fun clearAllMemories()
}

@Dao
interface ConversationSummaryDao {
    @Query("SELECT * FROM conversation_summaries WHERE id = 1 LIMIT 1")
    fun observeSummary(): Flow<ConversationSummaryEntity?>

    @Query("SELECT * FROM conversation_summaries WHERE id = 1 LIMIT 1")
    suspend fun getSummary(): ConversationSummaryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSummary(entity: ConversationSummaryEntity)

    @Query("DELETE FROM conversation_summaries")
    suspend fun clearSummary()
}

@Dao
interface MonitoringTaskDao {
    @Query("SELECT * FROM monitoring_tasks ORDER BY createdAtMs DESC")
    fun observeTasks(): Flow<List<MonitoringTaskEntity>>

    @Query("SELECT * FROM monitoring_tasks WHERE isActive = 1")
    suspend fun getActiveTasks(): List<MonitoringTaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTask(task: MonitoringTaskEntity): Long

    @Query("UPDATE monitoring_tasks SET isActive = :active WHERE id = :id")
    suspend fun setTaskActive(id: Long, active: Boolean)

    @Query("UPDATE monitoring_tasks SET lastBaselinePrice = :price, lastTriggeredMs = :triggeredMs WHERE id = :id")
    suspend fun updateTaskState(id: Long, price: Double?, triggeredMs: Long?)

    @Query("DELETE FROM monitoring_tasks WHERE id = :id")
    suspend fun deleteTask(id: Long)
}

@Dao
interface OrderAuditDao {
    @Query("SELECT * FROM order_audits ORDER BY timestampMs DESC")
    fun observeAudits(): Flow<List<OrderAuditEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAudit(audit: OrderAuditEntity): Long
}

@Dao
interface AlertNotificationDao {
    @Query("SELECT * FROM alert_notifications ORDER BY timestampMs DESC")
    fun observeAlerts(): Flow<List<AlertNotificationEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlert(alert: AlertNotificationEntity): Long

    @Query("UPDATE alert_notifications SET isRead = 1")
    suspend fun markAllRead()

    @Query("DELETE FROM alert_notifications")
    suspend fun clearAll()
}

@Dao
interface AiActivityDao {
    @Query("SELECT * FROM ai_activity_logs ORDER BY timestampMs DESC LIMIT 250")
    fun observeLogs(): Flow<List<AiActivityLogEntity>>

    @Query("SELECT * FROM ai_activity_logs ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getRecentLogsSnapshot(limit: Int = 50): List<AiActivityLogEntity>

    @Query("SELECT * FROM ai_activity_logs WHERE detail LIKE :pattern OR actionType LIKE :pattern ORDER BY timestampMs DESC LIMIT 50")
    suspend fun searchLogs(pattern: String): List<AiActivityLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: AiActivityLogEntity): Long

    @Query("DELETE FROM ai_activity_logs")
    suspend fun clearAllLogs()
}

@Dao
interface MarketCacheDao {
    @Query("SELECT * FROM cached_market_quotes ORDER BY symbol ASC")
    fun observeAllCachedQuotes(): Flow<List<CachedMarketQuoteEntity>>

    @Query(
        """
        SELECT q.* FROM cached_market_quotes q
        INNER JOIN configured_symbols c ON q.symbol = c.symbol
        WHERE c.isEnabled = 1
        ORDER BY c.sortOrder ASC, c.symbol ASC
        """
    )
    fun observeConfiguredCachedQuotes(): Flow<List<CachedMarketQuoteEntity>>

    @Query("SELECT * FROM cached_market_quotes")
    suspend fun getAllCachedQuotesSnapshot(): List<CachedMarketQuoteEntity>

    @Query("SELECT * FROM cached_market_quotes WHERE symbol = :symbol LIMIT 1")
    suspend fun getCachedQuoteBySymbol(symbol: String): CachedMarketQuoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertQuotes(quotes: List<CachedMarketQuoteEntity>)

    @Query("DELETE FROM cached_market_quotes WHERE symbol = :symbol")
    suspend fun deleteQuote(symbol: String)

    @Query("DELETE FROM cached_market_quotes")
    suspend fun clearQuotes()

    @Query("SELECT * FROM configured_symbols ORDER BY sortOrder ASC, symbol ASC")
    fun observeConfiguredSymbols(): Flow<List<ConfiguredSymbolEntity>>

    @Query("SELECT * FROM configured_symbols")
    suspend fun getAllConfiguredSymbolsSnapshot(): List<ConfiguredSymbolEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConfiguredSymbols(symbols: List<ConfiguredSymbolEntity>)

    @Query("UPDATE configured_symbols SET isEnabled = :enabled WHERE symbol = :symbol")
    suspend fun setSymbolEnabled(symbol: String, enabled: Boolean)

    @Query("DELETE FROM configured_symbols WHERE symbol = :symbol")
    suspend fun deleteConfiguredSymbol(symbol: String)
}

@Dao
interface DeviceKnowledgeDao {
    @Query("SELECT * FROM device_app_knowledge ORDER BY usageCount DESC, appName ASC")
    fun observeLearnedApps(): Flow<List<DeviceAppKnowledgeEntity>>

    @Query("SELECT * FROM device_app_knowledge ORDER BY usageCount DESC, appName ASC")
    suspend fun getAllLearnedAppsSnapshot(): List<DeviceAppKnowledgeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertApps(apps: List<DeviceAppKnowledgeEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertApp(app: DeviceAppKnowledgeEntity)

    @Query("DELETE FROM device_app_knowledge WHERE packageName = :packageName")
    suspend fun deleteApp(packageName: String)

    @Query("SELECT * FROM learned_workflows ORDER BY updatedMs DESC")
    fun observeWorkflows(): Flow<List<LearnedWorkflowEntity>>

    @Query("SELECT * FROM learned_workflows ORDER BY successCount DESC, updatedMs DESC LIMIT 25")
    suspend fun getTopWorkflowsSnapshot(): List<LearnedWorkflowEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWorkflow(workflow: LearnedWorkflowEntity): Long

    @Query("SELECT * FROM owner_habits ORDER BY confidenceScore DESC, updatedMs DESC")
    fun observeOwnerHabits(): Flow<List<OwnerHabitEntity>>

    @Query("SELECT * FROM owner_habits ORDER BY confidenceScore DESC, updatedMs DESC LIMIT 20")
    suspend fun getTopHabitsSnapshot(): List<OwnerHabitEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHabit(habit: OwnerHabitEntity)

    @Query("DELETE FROM learned_workflows")
    suspend fun clearWorkflows()

    @Query("DELETE FROM owner_habits")
    suspend fun clearHabits()
}

@Dao
interface ScheduledAutomationDao {
    @Query("SELECT * FROM scheduled_automations ORDER BY isEnabled DESC, triggerAtMs ASC")
    fun observeAutomations(): Flow<List<ScheduledAutomationEntity>>

    @Query("SELECT * FROM scheduled_automations WHERE isEnabled = 1 ORDER BY triggerAtMs ASC")
    suspend fun getActiveAutomationsSnapshot(): List<ScheduledAutomationEntity>

    @Query("SELECT * FROM scheduled_automations WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ScheduledAutomationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAutomation(task: ScheduledAutomationEntity): Long

    @Query("UPDATE scheduled_automations SET isEnabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE scheduled_automations SET triggerAtMs = :nextTriggerMs, isEnabled = :enabled, lastRunAtMs = :runAtMs, lastOutcome = :outcome WHERE id = :id")
    suspend fun recordExecution(id: Long, nextTriggerMs: Long, enabled: Boolean, runAtMs: Long, outcome: String)

    @Query("DELETE FROM scheduled_automations WHERE id = :id")
    suspend fun deleteAutomation(id: Long)
}

@Database(
    entities = [
        ConversationMessageEntity::class,
        MemoryFactEntity::class,
        MonitoringTaskEntity::class,
        OrderAuditEntity::class,
        AlertNotificationEntity::class,
        AiActivityLogEntity::class,
        ConfiguredSymbolEntity::class,
        CachedMarketQuoteEntity::class,
        DeviceAppKnowledgeEntity::class,
        LearnedWorkflowEntity::class,
        OwnerHabitEntity::class,
        ScheduledAutomationEntity::class,
        ConversationSummaryEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class JarvisDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun memoryDao(): MemoryDao
    abstract fun conversationSummaryDao(): ConversationSummaryDao
    abstract fun monitoringTaskDao(): MonitoringTaskDao
    abstract fun orderAuditDao(): OrderAuditDao
    abstract fun alertNotificationDao(): AlertNotificationDao
    abstract fun aiActivityDao(): AiActivityDao
    abstract fun marketCacheDao(): MarketCacheDao
    abstract fun deviceKnowledgeDao(): DeviceKnowledgeDao
    abstract fun scheduledAutomationDao(): ScheduledAutomationDao

    companion object {
        @Volatile
        private var INSTANCE: JarvisDatabase? = null

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `scheduled_automations` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `commandPrompt` TEXT NOT NULL,
                        `triggerAtMs` INTEGER NOT NULL,
                        `repeatDaily` INTEGER NOT NULL,
                        `isEnabled` INTEGER NOT NULL,
                        `lastRunAtMs` INTEGER,
                        `lastOutcome` TEXT,
                        `source` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `conversation_summaries` (
                        `id` INTEGER PRIMARY KEY NOT NULL,
                        `summary` TEXT NOT NULL,
                        `messageCountCovered` INTEGER NOT NULL,
                        `lastMessageTimestampMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): JarvisDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    JarvisDatabase::class.java,
                    "jarvis_command_center.db"
                )
                    .addMigrations(MIGRATION_3_4, MIGRATION_4_5)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
