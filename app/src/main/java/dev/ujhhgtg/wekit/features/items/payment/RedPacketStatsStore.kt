package dev.ujhhgtg.wekit.features.items.payment

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.fs.KnownPaths
import java.math.BigDecimal
import java.nio.file.Path
import java.util.Calendar
import kotlin.io.path.bufferedWriter

/** Local receipt ledger. Callers perform all database and export work on Dispatchers.IO. */
object RedPacketStatsStore {
    data class Receipt(val packet: String, val talker: String, val sender: String, val cents: Long, val time: Long)
    data class Snapshot(
        val count: Long = 0, val cents: Long = 0, val todayCount: Long = 0,
        val todayCents: Long = 0, val weekCents: Long = 0, val recent: List<Receipt> = emptyList(),
        val periodCount: Long = 0, val periodCents: Long = 0,
    )

    private val helper by lazy {
        object : SQLiteOpenHelper(HostInfo.application, KnownPaths.moduleRoot.resolve("red-packet-receipts-v1.db").toString(), null, 1) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL("CREATE TABLE receipts (account TEXT NOT NULL, packet TEXT NOT NULL, talker TEXT NOT NULL, sender TEXT NOT NULL, cents INTEGER NOT NULL CHECK(cents > 0), received INTEGER NOT NULL, PRIMARY KEY(account,packet))")
                db.execSQL("CREATE INDEX receipts_time ON receipts(account,received)")
            }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = error("Unsupported receipt database version")
        }.apply { setWriteAheadLoggingEnabled(true) }
    }

    fun record(account: String, receipt: Receipt): Boolean {
        require(account.isNotBlank() && receipt.packet.isNotBlank() && receipt.cents > 0)
        val values = ContentValues().apply {
            put("account", account); put("packet", receipt.packet); put("talker", receipt.talker)
            put("sender", receipt.sender); put("cents", receipt.cents); put("received", receipt.time)
        }
        return helper.writableDatabase.insertWithOnConflict("receipts", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    fun snapshot(account: String, year: Int = Calendar.getInstance().get(Calendar.YEAR), month: Int = 0): Snapshot {
        require(year in 1970..9999 && month in 0..12)
        val start = Calendar.getInstance().apply { clear(); set(year, if (month == 0) 0 else month - 1, 1) }
        val end = (start.clone() as Calendar).apply { add(if (month == 0) Calendar.YEAR else Calendar.MONTH, 1) }
        val periodArgs = arrayOf(account, start.timeInMillis.toString(), end.timeInMillis.toString())
        val today = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val week = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, -((get(Calendar.DAY_OF_WEEK) + 5) % 7)) }
        val totals = helper.readableDatabase.rawQuery(
            "SELECT COUNT(*),COALESCE(SUM(cents),0),COALESCE(SUM(CASE WHEN received>=? THEN 1 ELSE 0 END),0),COALESCE(SUM(CASE WHEN received>=? THEN cents ELSE 0 END),0),COALESCE(SUM(CASE WHEN received>=? THEN cents ELSE 0 END),0) FROM receipts WHERE account=?",
            arrayOf(today.timeInMillis.toString(), today.timeInMillis.toString(), week.timeInMillis.toString(), account),
        ).use { cursor ->
            check(cursor.moveToFirst())
            Snapshot(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2), cursor.getLong(3), cursor.getLong(4))
        }
        val recent = helper.readableDatabase.rawQuery(
            "SELECT packet,talker,sender,cents,received FROM receipts WHERE account=? AND received>=? AND received<? ORDER BY received DESC LIMIT 200", periodArgs,
        ).use { cursor -> buildList {
            while (cursor.moveToNext()) add(Receipt(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getLong(3), cursor.getLong(4)))
        } }
        return helper.readableDatabase.rawQuery(
            "SELECT COUNT(*),COALESCE(SUM(cents),0) FROM receipts WHERE account=? AND received>=? AND received<?", periodArgs,
        ).use { cursor ->
            check(cursor.moveToFirst())
            totals.copy(recent = recent, periodCount = cursor.getLong(0), periodCents = cursor.getLong(1))
        }
    }

    fun clear(account: String) { helper.writableDatabase.delete("receipts", "account=?", arrayOf(account)) }

    fun export(account: String): Path {
        val file = KnownPaths.moduleCache.resolve("red-packets-${System.currentTimeMillis()}.csv")
        file.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.appendLine("packet_id,conversation,sender,amount_cents,received_at")
            helper.readableDatabase.rawQuery(
                "SELECT packet,talker,sender,cents,received FROM receipts WHERE account=? ORDER BY received", arrayOf(account),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    writer.append((0..2).joinToString(",") { "\"" + cursor.getString(it).replace("\"", "\"\"") + "\"" })
                    writer.appendLine(",${cursor.getLong(3)},${cursor.getLong(4)}")
                }
            }
        }
        return file
    }

    fun money(cents: Long): String = BigDecimal.valueOf(cents, 2).toPlainString()
}
