package dev.ujhhgtg.wekit.features.items.message_tools

import java.sql.DriverManager
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ScheduledHistoryClearTest {
    @Test fun onlyChosenTalkerHistoryBeforeDeadlineIsCleared() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { s ->
                s.execute("CREATE TABLE message(msgId INTEGER PRIMARY KEY, talker TEXT, createTime INTEGER)")
                s.execute("INSERT INTO message VALUES (1,'alice',99),(2,'alice',100),(3,'alice',101),(4,'group@chatroom',90),(5,'bob',90)")
            }
            db.prepareStatement("DELETE FROM message WHERE ${ScheduledHistoryClear.WHERE}").use { q ->
                ScheduledHistoryClear.arguments("alice",100).forEachIndexed { i,value -> q.setString(i+1,value) }
                assertEquals(2,q.executeUpdate())
            }
            db.createStatement().executeQuery("SELECT msgId FROM message ORDER BY msgId").use { rows ->
                val ids=buildList { while(rows.next()) add(rows.getInt(1)) }
                assertEquals(listOf(3,4,5),ids)
            }
        }
    }
    @Test fun invalidPlanCannotBecomeAnUnscopedDelete() {
        assertThrows(IllegalArgumentException::class.java) { ScheduledHistoryClear.arguments("",100) }
        assertThrows(IllegalArgumentException::class.java) { ScheduledHistoryClear.arguments("alice",0) }
        assertEquals("x' OR 1=1 --",ScheduledHistoryClear.arguments("x' OR 1=1 --",100)[0])
        assertEquals("talker=? AND createTime<=?",ScheduledHistoryClear.WHERE)
    }
}
