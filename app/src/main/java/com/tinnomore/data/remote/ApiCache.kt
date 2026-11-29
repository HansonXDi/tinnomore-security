package com.tinnomore.data.remote

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "api_users", indices = [Index(value = ["remoteId"], unique = true)])
data class ApiUserLink(@PrimaryKey val localId: Long, val remoteId: String)

@Entity(tableName = "api_records", primaryKeys = ["resource", "localId"])
data class ApiRecordLink(
    val resource: String, val localId: Long, val patientId: Long, val remoteId: String? = null,
    val syncedPayload: String? = null, val attemptedPayload: String? = null,
    val sending: Boolean = false, val error: String? = null
)

@Dao
interface ApiCacheDao {
    @Query("SELECT * FROM api_users WHERE localId=:id") suspend fun user(id: Long): ApiUserLink?
    @Query("SELECT * FROM api_users WHERE remoteId=:id") suspend fun remoteUser(id: String): ApiUserLink?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun user(link: ApiUserLink)
    @Query("SELECT * FROM api_records WHERE resource=:resource AND localId=:id")
    suspend fun record(resource: String, id: Long): ApiRecordLink?
    @Query("SELECT * FROM api_records WHERE patientId=:id AND resource=:resource")
    suspend fun records(id: Long, resource: String): List<ApiRecordLink>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun record(link: ApiRecordLink)
    @Query("DELETE FROM api_records WHERE resource=:resource AND localId=:id")
    suspend fun remove(resource: String, id: Long)
    @Query("SELECT COUNT(*) FROM api_records WHERE patientId=:id AND (error IS NOT NULL OR sending=1)")
    suspend fun problems(id: Long): Int
    @Query("SELECT resource || ': ' || error FROM api_records WHERE patientId=:id AND error IS NOT NULL LIMIT 5")
    suspend fun errors(id: Long): List<String>
}

val API_MIGRATION = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS api_users (localId INTEGER NOT NULL PRIMARY KEY, remoteId TEXT NOT NULL)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_api_users_remoteId ON api_users(remoteId)")
        db.execSQL("CREATE TABLE IF NOT EXISTS api_records (resource TEXT NOT NULL, localId INTEGER NOT NULL, patientId INTEGER NOT NULL, remoteId TEXT, syncedPayload TEXT, attemptedPayload TEXT, sending INTEGER NOT NULL, error TEXT, PRIMARY KEY(resource, localId))")
        db.execSQL("ALTER TABLE medications ADD COLUMN frequency TEXT")
        db.execSQL("ALTER TABLE medications ADD COLUMN endDate TEXT")
    }
}
