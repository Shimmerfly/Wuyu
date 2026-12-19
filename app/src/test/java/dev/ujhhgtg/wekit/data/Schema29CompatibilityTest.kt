package dev.ujhhgtg.wekit.data

import org.json.JSONObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.sql.DriverManager

class Schema29CompatibilityTest {
    private fun schema(version: Int) = JSONObject(javaClass.getResourceAsStream("/schema29/$version.json")!!.bufferedReader().readText()).getJSONObject("database")
    private fun create(version: Int): Connection {
        val db = DriverManager.getConnection("jdbc:sqlite::memory:")
        db.createStatement().use { statement ->
            statement.execute("PRAGMA foreign_keys=ON")
            val entities = schema(version).getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i); val name = e.getString("tableName")
                statement.execute(e.getString("createSql").replace("\${TABLE_NAME}", name))
                val indices = e.optJSONArray("indices") ?: org.json.JSONArray()
                for (j in 0 until indices.length()) statement.execute(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", name))
            }
            statement.execute("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            statement.execute("INSERT INTO room_master_table VALUES (42,'${schema(version).getString("identityHash")}')")
            statement.execute("PRAGMA user_version=$version")
        }
        return db
    }
    private fun migrate(db: Connection) {
        db.createStatement().use { s ->
            s.executeQuery("SELECT identity_hash FROM room_master_table WHERE id=42").use { it.next(); Schema29Compatibility.requireKnownIdentity(it.getString(1)) }
            Schema29Compatibility.sql.forEach(s::execute)
        }
    }
    private fun columns(db: Connection, table: String): Map<String, List<String>> = buildMap {
        db.createStatement().use { s -> s.executeQuery("PRAGMA table_info(`$table`)").use { rows ->
            while (rows.next()) put(rows.getString("name"), listOf(rows.getString("type"),rows.getString("notnull"),rows.getString("pk"),rows.getString("dflt_value") ?: "NULL"))
        } }
    }
    private fun rows(db: Connection, query: String): List<List<String?>> = buildList {
        db.createStatement().use { s -> s.executeQuery(query).use { result ->
            while (result.next()) add((1..result.metaData.columnCount).map { result.getString(it) })
        } }
    }
    @Test fun published29BecomesExact22TablesWithoutDeletingNewerTables() {
        create(29).use { db -> create(22).use { expected ->
            migrate(db)
            val entities = schema(22).getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i); val name=entity.getString("tableName")
                assertEquals(columns(expected,name), columns(db,name), name)
                assertEquals(rows(expected,"PRAGMA foreign_key_list(`$name`)"), rows(db,"PRAGMA foreign_key_list(`$name`)"), name)
                val indices=entity.optJSONArray("indices") ?: org.json.JSONArray()
                for (j in 0 until indices.length()) {
                    val index=indices.getJSONObject(j).getString("name")
                    assertEquals(rows(expected,"PRAGMA index_info(`$index`)"), rows(db,"PRAGMA index_info(`$index`)"), index)
                }
            }
            assertEquals("29", rows(db,"PRAGMA user_version").single().single()) // Only Room commits version changes.
            assertTrue(columns(db,"automation_scopes").isNotEmpty())
            assertTrue(columns(db,"spoofed_chat_messages").isNotEmpty())
            assertTrue(rows(db,"PRAGMA foreign_key_check").isEmpty())
        } }
    }
    @Test fun preferencesDocumentsBinaryAssetsAndNullableCacheArePreserved() {
        create(29).use { db ->
            db.createStatement().use { s ->
                s.execute("INSERT INTO preference_entries VALUES ('wekit_prefs','ordinary','string','keep',NULL,NULL,NULL,1,7,8,1)")
                s.execute("INSERT INTO documents VALUES ('json','example','{value}',1,10,1)")
                s.execute("INSERT INTO asset_chunks VALUES ('asset',0,X'0001FF')")
                s.execute("INSERT INTO dex_cache_entries VALUES ('host','feature','old-hash',123)")
                s.execute("INSERT INTO dex_cache_descriptors VALUES ('host','feature','optional',NULL),('host','feature','method','Lexample;->run()V')")
            }
            val tables=listOf("preference_entries","documents","asset_chunks","dex_cache_entries")
            val before=tables.associateWith { rows(db,"SELECT * FROM $it") }
            val descriptors=rows(db,"SELECT * FROM dex_cache_descriptors")
            migrate(db)
            for (table in tables) {
                val after=rows(db,"SELECT * FROM $table")
                before.getValue(table).forEach { assertTrue(it in after, table) }
            }
            assertEquals(descriptors, rows(db,"SELECT * FROM wuyu_schema29_dex_descriptors"))
            assertTrue(rows(db,"SELECT * FROM dex_cache_descriptors").isEmpty())
        }
    }
    @Test fun automationMapsKnownFieldsAndPreservesAdvancedRulesForReview() {
        create(29).use { db ->
            db.createStatement().use { s ->
                s.execute("INSERT INTO automation_scopes VALUES ('RED_PACKET','GLOBAL','','',NULL,0)")
                s.execute("INSERT INTO automation_scope_fields VALUES ('RED_PACKET','GLOBAL','','','grab','enabled','true'),('RED_PACKET','GLOBAL','','','timeRange','enabled','true'),('RED_PACKET','GLOBAL','','','timeRange','startSecond','3601'),('RED_PACKET','GLOBAL','','','keyword','enabled','true')")
                s.execute("INSERT INTO automation_scope_list_values VALUES ('RED_PACKET','GLOBAL','','','keyword','strings',0,'test')")
                s.execute("INSERT INTO automation_scope_presets VALUES ('RED_PACKET','GLOBAL','','',0,'custom-preset')")
                s.execute("INSERT INTO preference_entries VALUES ('wekit_prefs','自动抢红包','bool',NULL,1,NULL,NULL,1,7,8,1)")
            }
            val before=rows(db,"SELECT * FROM automation_scope_fields")
            migrate(db)
            assertEquals(listOf(listOf("1","60")), rows(db,"SELECT grabEnabled,timeStartMinute FROM red_packet_rules WHERE scopeType='GLOBAL'"))
            assertEquals(listOf(listOf("test")), rows(db,"SELECT text FROM red_packet_keywords"))
            assertEquals(before, rows(db,"SELECT * FROM automation_scope_fields"))
            assertEquals(listOf(listOf("custom-preset")), rows(db,"SELECT presetId FROM automation_scope_presets"))
            assertEquals(listOf(listOf("0")), rows(db,"SELECT valueLong FROM preference_entries WHERE `key`='自动抢红包'"))
            assertEquals(listOf(listOf("1")), rows(db,"SELECT valueLong FROM wuyu_schema29_automation_preferences"))
        }
    }
    @Test fun unsupportedIdentityIsRejectedBeforeAnyWrites() {
        assertThrows(IllegalStateException::class.java) { Schema29Compatibility.requireKnownIdentity("different29") }
        assertThrows(IllegalStateException::class.java) { Schema29Compatibility.requireKnownIdentity(null) }
        Schema29Compatibility.requireKnownIdentity(schema(29).getString("identityHash"))
    }
    @Test fun interruptedTransactionRollsBackSchemaAndAllRows() {
        create(29).use { db ->
            val before=columns(db,"linux_environments")
            db.autoCommit=false
            db.createStatement().use { s -> Schema29Compatibility.sql.take(7).forEach(s::execute) }
            db.rollback(); db.autoCommit=true
            assertEquals(before, columns(db,"linux_environments"))
            assertTrue(columns(db,"wuyu_schema29_dex_descriptors").isEmpty())
            assertTrue(columns(db,"dex_cache_descriptors").isNotEmpty())
            assertEquals("29", rows(db,"PRAGMA user_version").single().single())
        }
    }
}
