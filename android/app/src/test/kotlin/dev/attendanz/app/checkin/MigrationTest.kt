package dev.attendanz.app.checkin

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Room refuses to open a database whose tables differ from its schema, and a migration test
 * needs a phone. This at least keeps the hand-written SQL equal to what Room generated.
 */
class MigrationTest {
    @Test
    fun theMigrationCreatesTheTableRoomExpects() {
        val schema = File("schemas/dev.attendanz.app.checkin.AppDatabase/2.json").readText()
        val entities = Json.parseToJsonElement(schema).jsonObject["database"]!!.jsonObject["entities"]!!.jsonArray
        val sql = entities.map { it.jsonObject }
            .first { it["tableName"]!!.jsonPrimitive.content == "prepared_sessions" }["createSql"]!!.jsonPrimitive.content
        assertEquals(sql.replace("\${TABLE_NAME}", "prepared_sessions"), CREATE_PREPARED_SQL)
    }
}
