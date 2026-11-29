package com.tinnomore.crisis

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

/** Dedicated Room database: no destructive migration of the existing v6 database. */
@Entity(tableName = "crisis_outbox", indices = [
    Index(value = ["patientId", "synced", "error", "capturedAtMs"]),
    Index(value = ["patientId", "feedbackPending", "error", "capturedAtMs"]),
    Index(value = ["patientId", "feedbackId"], unique = true),
    Index(value = ["patientId", "alertPending", "capturedAtMs"]),
    Index(value = ["patientId", "capturedAtMs"]),
    Index(value = ["patientId", "kind", "capturedAtMs"])
])
data class CrisisEvent(
    @PrimaryKey val eventId: String,
    val patientId: Long,
    val capturedAtMs: Long,
    val payloadJson: String,
    val anomalyScore: Double? = null,
    val supervisedScore: Double? = null,
    val synced: Boolean = false,
    val alertPending: Boolean = false,
    val feedbackId: String? = null,
    val feedbackLabel: Int? = null,
    val feedbackSynced: Boolean = false,
    val feedbackPending: Boolean = false,
    val error: String? = null,
    @ColumnInfo(defaultValue = "'observation'") val kind: String = "observation",
    // Synced separately: clinical notes never change the immutable HU-02 features.
    val durationMinutes: Int? = null,
    val sleepImpact: String? = null,
    // Local receipt times, never inferred from capture time or a queued request.
    val lastAttemptAtMs: Long? = null,
    val serverConfirmedAtMs: Long? = null,
    val serverVerifiedAtMs: Long? = null
)

@Entity(tableName = "crisis_patient_state")
data class CrisisPatientState(
    @PrimaryKey val patientId: Long,
    val baselineJson: String = CrisisMath.emptyBaseline().toString(),
    val lastObservationAt: Long = 0,
    val lastAlertAt: Long = 0,
    val modelJson: String? = null,
    val modelVersion: Int = -1,
    val status: String = "La sincronización es automática cuando hay Wi-Fi y batería suficiente",
    val lastAttemptAtMs: Long? = null,
    val lastConfirmedAtMs: Long? = null,
    val lastVerifiedAtMs: Long? = null
)

data class CrisisDeliverySummary(val pending: Int, val confirmed: Int, val errors: Int)

/** One durable notification receipt per confirmed feedback, never inferred from a model download. */
@Entity(tableName="crisis_feedback_receipt", indices=[Index(value=["patientId","notified","receivedAtMs"])])
data class CrisisFeedbackReceipt(
    @PrimaryKey val feedbackId: String,
    val patientId: Long,
    val modelVersion: Int,
    val receivedAtMs: Long,
    @ColumnInfo(defaultValue="0") val notified: Boolean=false
)

@Dao
interface CrisisDao {
    @Insert suspend fun insert(event: CrisisEvent)
    @Query("SELECT * FROM crisis_outbox WHERE eventId=:id")
    suspend fun event(id: String): CrisisEvent?
    @Query("SELECT * FROM crisis_outbox WHERE patientId=:pid AND eventId=:id")
    fun watchEvent(pid: Long,id: String): Flow<CrisisEvent?>
    @Update suspend fun update(event: CrisisEvent)
    @Upsert suspend fun saveState(state: CrisisPatientState)
    @Query("SELECT * FROM crisis_patient_state WHERE patientId=:pid")
    suspend fun state(pid: Long): CrisisPatientState?
    @Query("SELECT * FROM crisis_patient_state WHERE patientId=:pid")
    fun watchState(pid: Long): Flow<CrisisPatientState?>
    @Query("SELECT * FROM crisis_outbox WHERE patientId=:pid AND synced=0 AND error IS NULL ORDER BY capturedAtMs,eventId LIMIT 100")
    suspend fun pending(pid: Long): List<CrisisEvent>
    @Query("SELECT COUNT(*) FROM crisis_outbox WHERE patientId=:pid AND error IS NOT NULL")
    suspend fun problems(pid: Long): Int
    @Query("SELECT * FROM crisis_outbox WHERE patientId=:pid AND feedbackPending=1 AND synced=1 AND error IS NULL ORDER BY capturedAtMs,eventId LIMIT 100")
    suspend fun feedback(pid: Long): List<CrisisEvent>
    @Query("UPDATE crisis_outbox SET lastAttemptAtMs=:at WHERE patientId=:pid AND eventId IN (:ids)")
    suspend fun attempted(pid: Long, ids: List<String>, at: Long)
    @Query("UPDATE crisis_outbox SET synced=1,serverConfirmedAtMs=:at WHERE patientId=:pid AND eventId IN (:ids)")
    suspend fun acknowledge(pid: Long, ids: List<String>, at: Long = System.currentTimeMillis())
    @Query("UPDATE crisis_outbox SET feedbackSynced=1,feedbackPending=0 WHERE patientId=:pid AND feedbackId=:fid")
    suspend fun acknowledgeFeedback(pid: Long, fid: String)
    @Insert(onConflict=OnConflictStrategy.IGNORE)
    suspend fun recordFeedbackReceipt(receipt: CrisisFeedbackReceipt)
    @Query("SELECT * FROM crisis_feedback_receipt WHERE patientId=:pid AND notified=0 ORDER BY receivedAtMs,feedbackId")
    suspend fun pendingFeedbackNotices(pid: Long): List<CrisisFeedbackReceipt>
    @Query("UPDATE crisis_feedback_receipt SET notified=1 WHERE patientId=:pid AND feedbackId=:fid")
    suspend fun feedbackNotified(pid: Long,fid: String)
    @Query("SELECT * FROM crisis_outbox WHERE patientId=:pid AND alertPending=1 AND capturedAtMs>=:since ORDER BY capturedAtMs DESC LIMIT 1")
    suspend fun alert(pid: Long, since: Long): CrisisEvent?
    @Query("UPDATE crisis_outbox SET alertPending=0 WHERE patientId=:pid AND capturedAtMs<:since")
    suspend fun expireAlerts(pid: Long, since: Long)
    @Query("UPDATE crisis_outbox SET alertPending=0,feedbackId=:fid,feedbackLabel=:label,feedbackPending=1 WHERE patientId=:pid AND eventId=:eid AND alertPending=1 AND feedbackId IS NULL")
    suspend fun answer(pid: Long, eid: String, fid: String, label: Int): Int
    @Query("UPDATE crisis_outbox SET alertPending=0 WHERE patientId=:pid AND eventId=:eid")
    suspend fun dismiss(pid: Long, eid: String)
    @Query("UPDATE crisis_outbox SET error=:message WHERE patientId=:pid AND eventId IN (:ids)")
    suspend fun reject(pid: Long, ids: List<String>, message: String)
    @Query("SELECT * FROM crisis_outbox WHERE patientId=:pid ORDER BY capturedAtMs DESC LIMIT 20")
    fun recent(pid: Long): Flow<List<CrisisEvent>>
    @Query("SELECT COALESCE(SUM(CASE WHEN error IS NULL AND (synced=0 OR feedbackPending=1) THEN 1 ELSE 0 END),0) AS pending, COALESCE(SUM(CASE WHEN error IS NULL AND synced=1 AND feedbackPending=0 THEN 1 ELSE 0 END),0) AS confirmed, COALESCE(SUM(CASE WHEN error IS NOT NULL THEN 1 ELSE 0 END),0) AS errors FROM crisis_outbox WHERE patientId=:pid")
    fun deliverySummary(pid: Long): Flow<CrisisDeliverySummary>
    @Query("SELECT * FROM crisis_outbox WHERE patientId=:pid AND (serverConfirmedAtMs IS NOT NULL OR serverVerifiedAtMs IS NOT NULL) ORDER BY MAX(COALESCE(serverConfirmedAtMs,0),COALESCE(serverVerifiedAtMs,0)) DESC,capturedAtMs DESC LIMIT 1")
    fun latestReceipt(pid: Long): Flow<CrisisEvent?>
    @Query("SELECT * FROM crisis_outbox WHERE patientId=:pid AND (kind='manual' OR feedbackLabel=1) ORDER BY capturedAtMs DESC,eventId DESC LIMIT :limit")
    fun crisisHistory(pid: Long, limit: Int): Flow<List<CrisisEvent>>
    @Query("SELECT * FROM crisis_outbox WHERE patientId=:pid AND capturedAtMs>=:fromMs AND (kind='manual' OR feedbackLabel=1) ORDER BY capturedAtMs DESC,eventId DESC")
    fun recordsSince(pid: Long, fromMs: Long): Flow<List<CrisisEvent>>
    @Query("SELECT EXISTS(SELECT 1 FROM crisis_outbox WHERE patientId=:pid AND synced=1) OR EXISTS(SELECT 1 FROM crisis_patient_state WHERE patientId=:pid AND modelVersion>=0)")
    suspend fun hasRemoteHistory(pid: Long): Boolean
}

@Database(entities = [CrisisEvent::class, CrisisPatientState::class,CrisisFeedbackReceipt::class], version = 5, exportSchema = true)
abstract class CrisisDatabase : RoomDatabase() {
    abstract fun dao(): CrisisDao
    companion object {
        val MIGRATION_4_5=object: Migration(4,5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Historical model versions do not create new training notifications on upgrade.
                db.execSQL("CREATE TABLE IF NOT EXISTS crisis_feedback_receipt (feedbackId TEXT NOT NULL PRIMARY KEY, patientId INTEGER NOT NULL, modelVersion INTEGER NOT NULL, receivedAtMs INTEGER NOT NULL, notified INTEGER NOT NULL DEFAULT 0)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_crisis_feedback_receipt_patientId_notified_receivedAtMs ON crisis_feedback_receipt(patientId,notified,receivedAtMs)")
            }
        }
        val MIGRATION_3_4=object: Migration(3,4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE crisis_outbox ADD COLUMN lastAttemptAtMs INTEGER")
                db.execSQL("ALTER TABLE crisis_outbox ADD COLUMN serverConfirmedAtMs INTEGER")
                db.execSQL("ALTER TABLE crisis_outbox ADD COLUMN serverVerifiedAtMs INTEGER")
                db.execSQL("ALTER TABLE crisis_patient_state ADD COLUMN lastAttemptAtMs INTEGER")
                db.execSQL("ALTER TABLE crisis_patient_state ADD COLUMN lastConfirmedAtMs INTEGER")
                db.execSQL("ALTER TABLE crisis_patient_state ADD COLUMN lastVerifiedAtMs INTEGER")
            }
        }
        val MIGRATION_2_3=object: Migration(2,3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE crisis_outbox ADD COLUMN durationMinutes INTEGER")
                db.execSQL("ALTER TABLE crisis_outbox ADD COLUMN sleepImpact TEXT")
            }
        }
        val MIGRATION_1_2=object: Migration(1,2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE crisis_outbox ADD COLUMN kind TEXT NOT NULL DEFAULT 'observation'")
                // One-time schema migration, not ML retraining. Preserve every old capture/ACK/label.
                db.query("SELECT eventId,payloadJson FROM crisis_outbox").use { cursor ->
                    while(cursor.moveToNext()) {
                        val kind=runCatching { JSONObject(cursor.getString(1)).getString("kind") }.getOrDefault("observation")
                        if(kind=="manual") db.execSQL("UPDATE crisis_outbox SET kind='manual' WHERE eventId=?",arrayOf(cursor.getString(0)))
                    }
                }
                db.execSQL("CREATE INDEX IF NOT EXISTS index_crisis_outbox_patientId_kind_capturedAtMs ON crisis_outbox(patientId,kind,capturedAtMs)")
            }
        }
        @Volatile private var instance: CrisisDatabase? = null
        fun get(context: Context): CrisisDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext,
                CrisisDatabase::class.java, "tinnomore_crisis.db").addMigrations(MIGRATION_1_2,MIGRATION_2_3,MIGRATION_3_4,MIGRATION_4_5).build().also { instance = it }
        }
    }
}
