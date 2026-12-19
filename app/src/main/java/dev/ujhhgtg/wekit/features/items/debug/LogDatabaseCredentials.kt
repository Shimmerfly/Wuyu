package dev.ujhhgtg.wekit.features.items.debug

import com.tencent.wcdb.DatabaseErrorHandler
import com.tencent.wcdb.database.SQLiteCipherSpec
import com.tencent.wcdb.database.SQLiteDatabase
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.reflection.BString
import dev.ujhhgtg.wekit.utils.reflection.int

/** Explicit opt-in diagnostics, adapted from Ujhhgtg/WeKit dev. */
object LogDatabaseCredentials : SwitchFeature() {
    override val technicalId = "记录数据库凭据"
    override val nameRes = R.string.wuyu138_database_credentials_name
    override val descriptionRes = R.string.wuyu138_database_credentials_description
    override val categoryIds = listOf(FeatureCategoryIds.DEBUG)
    override fun onEnable() {
        SQLiteDatabase::class.reflekt().firstMethod {
            name = "openDatabase"
            parameters(BString, ByteArray::class, SQLiteCipherSpec::class,
                SQLiteDatabase.CursorFactory::class, int, DatabaseErrorHandler::class, int)
        }.hookBefore {
            val password = args[1] as? ByteArray ?: return@hookBefore
            val spec = args[2] as SQLiteCipherSpec?
            // Hex preserves arbitrary byte passwords; no assumed text encoding.
            val hex = password.joinToString("") { "%02x".format(it.toInt() and 255) }
            WeLogger.d("DatabaseCredentials", "path=${args[0]}, passwordHex=$hex, " +
                "hmac=${spec?.hmacAlgorithm}, enabled=${spec?.hmacEnabled}, kdf=${spec?.kdfAlgorithm}, " +
                "iterations=${spec?.kdfIteration}, pageSize=${spec?.pageSize}")
        }
    }
}
