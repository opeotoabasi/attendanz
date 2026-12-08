package dev.attendanz.app.checkin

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
import dev.attendanz.app.net.apiJson
import dev.attendanz.app.prepared.PreparedDao
import dev.attendanz.app.prepared.PreparedRecord
import dev.attendanz.app.prepared.Sealer
import dev.attendanz.core.CheckinPayload
import dev.attendanz.core.CheckinQueue
import dev.attendanz.core.CheckinResult
import dev.attendanz.core.QueuedCheckin
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.SerializationException
import java.util.Base64

/** The reason shown for a waiting check-in left by an older version of the app. */
const val OUTDATED_FORMAT = "outdated_format"

/**
 * One check-in on this phone: waiting in the offline queue (payload set) or done (status
 * set, payload cleared). Done records are kept 30 days for the student's own history.
 */
@Entity(tableName = "checkins")
data class CheckinRecord(
    @PrimaryKey val id: String,
    val label: String?,
    val shortId: String,
    val createdAtMillis: Long,
    /** The signed check-in, until the server has judged it. */
    val payloadJson: String?,
    val status: String? = null,
    val reason: String? = null,
    val sessionId: String? = null,
    val completedAtMillis: Long? = null,
) {
    val waiting: Boolean get() = payloadJson != null
}

@Dao
interface CheckinDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: CheckinRecord)

    @Query("SELECT * FROM checkins WHERE payloadJson IS NOT NULL ORDER BY createdAtMillis")
    suspend fun waiting(): List<CheckinRecord>

    @Query("SELECT COUNT(*) FROM checkins WHERE payloadJson IS NOT NULL")
    fun waitingCount(): Flow<Int>

    @Query(
        "UPDATE checkins SET payloadJson = NULL, status = :status, reason = :reason, " +
            "sessionId = :sessionId, completedAtMillis = :at WHERE id = :id",
    )
    suspend fun complete(id: String, status: String, reason: String?, sessionId: String?, at: Long)

    @Query("SELECT * FROM checkins ORDER BY createdAtMillis DESC LIMIT 30")
    fun recent(): Flow<List<CheckinRecord>>

    @Query("DELETE FROM checkins WHERE payloadJson IS NULL AND completedAtMillis < :before")
    suspend fun pruneDone(before: Long)
}

/** Must equal the `createSql` Room puts in schemas/.../2.json (a unit test checks). */
const val CREATE_PREPARED_SQL =
    "CREATE TABLE IF NOT EXISTS `prepared_sessions` (`sessionId` TEXT NOT NULL, `courseId` TEXT NOT NULL, " +
        "`courseCode` TEXT NOT NULL, `courseTitle` TEXT NOT NULL, `lectureId` TEXT NOT NULL, `venue` TEXT, " +
        "`shortId` TEXT NOT NULL, `secretEnc` BLOB NOT NULL, `lectureStartsAtMillis` INTEGER NOT NULL, " +
        "`lectureEndsAtMillis` INTEGER NOT NULL, `maxSessionMillis` INTEGER NOT NULL, `startedAtMillis` INTEGER, " +
        "`endedAtMillis` INTEGER, `startReported` INTEGER NOT NULL, `endReported` INTEGER NOT NULL, " +
        "PRIMARY KEY(`sessionId`))"

/** Version 2 adds the prepared sessions (ADR 0018); the check-in queue is untouched. */
val MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(CREATE_PREPARED_SQL)
    }
}

@Database(entities = [CheckinRecord::class, PreparedRecord::class], version = 2, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun checkins(): CheckinDao

    abstract fun prepared(): PreparedDao

    companion object {
        fun open(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "attendanz.db")
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}

/** The reason shown when a waiting check-in's selfie can no longer be read. */
const val PHOTO_LOST = "photo_lost"

private const val SEALED = "sealed:"

/**
 * The offline queue and check-in history, in Room. A selfie waiting to be sent is encrypted
 * with [sealer] (a Keystore key); the rest of the signed check-in is stored as it is sent.
 */
class RoomCheckinQueue(
    private val dao: CheckinDao,
    private val sealer: Sealer? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : CheckinQueue {
    override suspend fun add(item: QueuedCheckin) = dao.upsert(
        CheckinRecord(
            id = item.id,
            label = item.label,
            shortId = item.payload.shortId,
            createdAtMillis = item.createdAtMillis,
            payloadJson = apiJson.encodeToString(CheckinPayload.serializer(), seal(item.payload)),
        ),
    )

    private fun seal(payload: CheckinPayload): CheckinPayload {
        val selfie = payload.selfie ?: return payload
        val box = sealer ?: return payload
        val sealed = Base64.getEncoder().encodeToString(box.encrypt(selfie.toByteArray(Charsets.US_ASCII)))
        return payload.copy(selfie = SEALED + sealed)
    }

    /** Null if the selfie cannot be read any more (the signature covers it, so nor can the check-in). */
    private fun open(payload: CheckinPayload): CheckinPayload? {
        val stored = payload.selfie ?: return payload
        if (!stored.startsWith(SEALED)) return payload
        val box = sealer ?: return null
        return runCatching {
            val bytes = box.decrypt(Base64.getDecoder().decode(stored.removePrefix(SEALED)))
            payload.copy(selfie = String(bytes, Charsets.US_ASCII))
        }.getOrNull()
    }

    override suspend fun pending(): List<QueuedCheckin> = dao.waiting().mapNotNull { r ->
        val json = r.payloadJson ?: return@mapNotNull null
        val payload = try {
            apiJson.decodeFromString(CheckinPayload.serializer(), json)
        } catch (e: SerializationException) {
            // Saved by an older version of the app (a different signed format, token-spec v2):
            // the server would refuse it, and it must not block the check-ins behind it.
            dao.complete(r.id, "rejected", OUTDATED_FORMAT, null, now())
            return@mapNotNull null
        }
        val opened = open(payload)
        if (opened == null) {
            dao.complete(r.id, "rejected", PHOTO_LOST, null, now())
            return@mapNotNull null
        }
        QueuedCheckin(r.id, opened, r.label, r.createdAtMillis)
    }

    override suspend fun complete(id: String, result: CheckinResult) {
        dao.complete(id, result.status, result.reason, result.sessionId, now())
        dao.pruneDone(now() - 30L * 24 * 3600 * 1000)
    }

    override suspend fun recordSent(item: QueuedCheckin, result: CheckinResult) = dao.upsert(
        CheckinRecord(
            id = item.id,
            label = item.label,
            shortId = item.payload.shortId,
            createdAtMillis = item.createdAtMillis,
            payloadJson = null,
            status = result.status,
            reason = result.reason,
            sessionId = result.sessionId,
            completedAtMillis = now(),
        ),
    )
}
