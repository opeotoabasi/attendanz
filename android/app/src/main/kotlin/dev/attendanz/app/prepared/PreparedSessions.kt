package dev.attendanz.app.prepared

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.PreparedDto
import dev.attendanz.app.net.ReportBody
import dev.attendanz.core.LectureWindow
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.OffsetDateTime

/**
 * A session the server made ahead for a planned lecture (ADR 0018), kept on a rep's or
 * assistant's phone so the lecture can be started with no internet. The secret is stored
 * encrypted with a Keystore key; it is never logged.
 */
@Entity(tableName = "prepared_sessions")
data class PreparedRecord(
    @PrimaryKey val sessionId: String,
    val courseId: String,
    val courseCode: String,
    val courseTitle: String,
    val lectureId: String,
    val venue: String?,
    val shortId: String,
    val secretEnc: ByteArray,
    val lectureStartsAtMillis: Long,
    val lectureEndsAtMillis: Long,
    /** How long a session lasts once started (the server's setting at download time). */
    val maxSessionMillis: Long,
    /** Set when this phone started the session with no internet (server time). */
    val startedAtMillis: Long? = null,
    val endedAtMillis: Long? = null,
    val startReported: Boolean = false,
    val endReported: Boolean = false,
) {
    val startedHere: Boolean get() = startedAtMillis != null

    /** What the server has not been told yet. */
    val reportPending: Boolean
        get() = startedAtMillis != null && (!startReported || (endedAtMillis != null && !endReported))

    /** Broadcasting from here until this time, if started here. */
    fun expiresAtMillis(): Long? = startedAtMillis?.plus(maxSessionMillis)

    override fun equals(other: Any?): Boolean = other is PreparedRecord && sessionId == other.sessionId &&
        secretEnc.contentEquals(other.secretEnc) && startedAtMillis == other.startedAtMillis &&
        endedAtMillis == other.endedAtMillis && startReported == other.startReported &&
        endReported == other.endReported &&
        lectureStartsAtMillis == other.lectureStartsAtMillis && lectureEndsAtMillis == other.lectureEndsAtMillis

    override fun hashCode(): Int = sessionId.hashCode()

    override fun toString(): String = "PreparedRecord(session=$sessionId, course=$courseCode, secret=<hidden>)"
}

@Dao
interface PreparedDao {
    @Query("SELECT * FROM prepared_sessions ORDER BY lectureStartsAtMillis")
    fun all(): Flow<List<PreparedRecord>>

    @Query("SELECT * FROM prepared_sessions ORDER BY lectureStartsAtMillis")
    suspend fun list(): List<PreparedRecord>

    @Query("SELECT * FROM prepared_sessions WHERE sessionId = :id")
    suspend fun get(id: String): PreparedRecord?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: PreparedRecord)

    @Query("DELETE FROM prepared_sessions WHERE sessionId = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM prepared_sessions")
    suspend fun clear()
}

/** The two server calls prepared sessions need (a narrow seam, so it is testable). */
interface PreparedRemote {
    suspend fun list(): List<PreparedDto>

    suspend fun report(sessionId: String, body: ReportBody)
}

/** Encrypts the secrets at rest (Android: a Keystore key). */
interface Sealer {
    fun encrypt(plain: ByteArray): ByteArray

    fun decrypt(data: ByteArray): ByteArray
}

/** What the broadcast service needs to carry on a session this phone started offline. */
class LocalSession(
    val sessionId: String,
    val shortId: String,
    val secret: ByteArray,
    val expiresAtMillis: Long,
    val lectureId: String,
) {
    override fun toString(): String = "LocalSession(session=$sessionId, secret=<hidden>)"
}

/**
 * Prepared sessions on this phone: downloaded when online, started with no internet, and
 * reported when the internet is back (ADR 0018).
 */
class PreparedSessions(
    private val dao: PreparedDao,
    private val remote: PreparedRemote,
    private val sealer: Sealer,
    private val nowMillis: () -> Long,
) {
    val records: Flow<List<PreparedRecord>> = dao.all()

    /** Tell the server about offline starts, then fetch the next 24 hours. Throws if offline. */
    suspend fun sync() {
        report()
        download()
    }

    /** Replace what is stored with what the server lists now. Starts not yet reported stay. */
    suspend fun download() {
        val listed = remote.list()
        val have = dao.list().associateBy { it.sessionId }
        for (dto in listed) {
            val old = have[dto.sessionId]
            dao.upsert(
                PreparedRecord(
                    sessionId = dto.sessionId,
                    courseId = dto.courseId,
                    courseCode = dto.courseCode,
                    courseTitle = dto.courseTitle,
                    lectureId = dto.lectureId,
                    venue = dto.venue,
                    shortId = dto.shortId,
                    secretEnc = sealer.encrypt(java.util.Base64.getDecoder().decode(dto.secret)),
                    lectureStartsAtMillis = millis(dto.lectureStartsAt),
                    lectureEndsAtMillis = millis(dto.lectureEndsAt),
                    // Once started here, the rep's timer stands.
                    maxSessionMillis = old?.takeIf { it.startedHere }?.maxSessionMillis ?: (dto.maxSessionSeconds * 1000L),
                    startedAtMillis = old?.startedAtMillis,
                    endedAtMillis = old?.endedAtMillis,
                    startReported = old?.startReported ?: false,
                    endReported = old?.endReported ?: false,
                ),
            )
        }
        val listedIds = listed.map { it.sessionId }.toSet()
        val now = nowMillis()
        for (r in have.values) {
            val gone = r.sessionId !in listedIds
            val finished = r.lectureEndsAtMillis + r.maxSessionMillis < now
            // Never drop what the server has not been told, however old.
            if ((gone || finished) && !r.reportPending) dao.delete(r.sessionId)
        }
    }

    /** Send pending starts and ends. A refusal (the session was replaced) drops the record. */
    suspend fun report() {
        for (r in dao.list().filter { it.reportPending }) {
            try {
                remote.report(
                    r.sessionId,
                    ReportBody(iso(r.startedAtMillis!!), r.endedAtMillis?.let(::iso)),
                )
                dao.upsert(r.copy(startReported = true, endReported = r.endedAtMillis != null))
            } catch (e: ApiException) {
                if (e.offline || e.code == null || e.code >= 500 || e.code == 401) throw e
                // 403, 404, 409: the server will not take it (replaced, or no longer ours).
                dao.delete(r.sessionId)
            }
        }
    }

    /** The record for [lectureId] if it can be started now (server time) with no internet. */
    suspend fun startable(lectureId: String): PreparedRecord? =
        dao.list().firstOrNull { it.lectureId == lectureId && !it.startedHere && problem(it) == null }

    fun problem(r: PreparedRecord): String? =
        LectureWindow.problem(nowMillis(), r.lectureStartsAtMillis, r.lectureEndsAtMillis)

    /** Mark it started on this phone, now, to close by itself after [lastsMillis]. */
    suspend fun start(r: PreparedRecord, lastsMillis: Long? = null): PreparedRecord =
        r.copy(
            startedAtMillis = nowMillis(),
            endedAtMillis = null,
            startReported = false,
            endReported = false,
            maxSessionMillis = lastsMillis?.coerceAtMost(r.maxSessionMillis) ?: r.maxSessionMillis,
        ).also { dao.upsert(it) }

    /** Keep one running here open longer. Returns when it now closes; null if it is not from here. */
    suspend fun extend(sessionId: String, millis: Long): Long? {
        val r = dao.get(sessionId)?.takeIf { it.startedHere && it.endedAtMillis == null } ?: return null
        return r.copy(maxSessionMillis = r.maxSessionMillis + millis).also { dao.upsert(it) }.expiresAtMillis()
    }

    /** Mark it ended on this phone, now. */
    suspend fun end(sessionId: String) {
        val r = dao.get(sessionId) ?: return
        if (r.startedHere && r.endedAtMillis == null) dao.upsert(r.copy(endedAtMillis = nowMillis(), endReported = false))
    }

    /** Details to broadcast a session this phone started offline; null if it did not. */
    suspend fun local(sessionId: String): LocalSession? {
        val r = dao.get(sessionId) ?: return null
        val expires = r.expiresAtMillis() ?: return null
        return LocalSession(r.sessionId, r.shortId, sealer.decrypt(r.secretEnc), expires, r.lectureId)
    }

    /** Sign-out: nothing of the account stays on the phone. */
    suspend fun clear() = dao.clear()

    private fun millis(iso: String): Long = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

    private fun iso(millis: Long): String = Instant.ofEpochMilli(millis).toString()
}
