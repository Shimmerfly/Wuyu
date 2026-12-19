package dev.ujhhgtg.wekit.features.items.ai_reply

import dev.ujhhgtg.wekit.data.KvStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/** Account-specific, bounded local documents. A cursor advances only after a complete response is saved. */
object AiWorkspaceStore {
    @Serializable data class Profile(val peer: String, val text: String, val time: Long, val lastTime: Long, val lastId: Long)
    @Serializable data class Report(val id: String = UUID.randomUUID().toString(), val kind: String, val peer: String,
        val text: String, val time: Long = System.currentTimeMillis(), val from: Long, val through: Long)
    @Serializable data class Task(val id: String = UUID.randomUUID().toString(), val group: String, val title: String,
        val owner: String = "", val due: String = "", val goal: String = "", val progress: Int = 0, val source: String = "", val updated: Long = System.currentTimeMillis())
    private val json = Json { ignoreUnknownKeys = true }
    private fun key(account: String, kind: String): String { require(account.isNotBlank()); check(account == dev.ujhhgtg.wekit.features.api.core.WeApi.selfWxId) { "账号已切换" }; return "wuyu138_ai_workspace.$account.$kind" }
    @Synchronized fun profiles(account: String): List<Profile> = json.decodeFromString(KvStore.getStringOrDef(key(account, "profiles"), "[]").orEmpty())
    @Synchronized fun reports(account: String): List<Report> = json.decodeFromString(KvStore.getStringOrDef(key(account, "reports"), "[]").orEmpty())
    @Synchronized fun tasks(account: String): List<Task> = json.decodeFromString(KvStore.getStringOrDef(key(account, "tasks"), "[]").orEmpty())
    @Synchronized fun saveProfile(account: String, value: Profile) {
        require(value.text.length <= 30000)
        val all = (profiles(account).filterNot { it.peer == value.peer } + value).sortedByDescending { it.time }.take(100)
        KvStore.putString(key(account, "profiles"), json.encodeToString(all))
    }
    @Synchronized fun addReport(account: String, value: Report) {
        require(value.text.length <= 30000)
        KvStore.putString(key(account, "reports"), json.encodeToString((listOf(value) + reports(account)).take(60)))
    }
    @Synchronized fun removeReport(account: String, id: String) { KvStore.putString(key(account, "reports"), json.encodeToString(reports(account).filterNot { it.id == id })) }
    @Synchronized fun removeProfile(account: String, peer: String) { KvStore.putString(key(account, "profiles"), json.encodeToString(profiles(account).filterNot { it.peer == peer })) }
    @Synchronized fun saveTask(account: String, task: Task) {
        require(task.title.isNotBlank() && task.title.length <= 300 && task.progress in 0..100)
        val all = tasks(account); require(all.size < 300 || all.any { it.id == task.id }) { "任务已达 300 条，请清理历史任务" }
        KvStore.putString(key(account, "tasks"), json.encodeToString((all.filterNot { it.id == task.id } + task).sortedByDescending { it.updated }))
    }
    @Synchronized fun removeTask(account: String, id: String) { KvStore.putString(key(account, "tasks"), json.encodeToString(tasks(account).filterNot { it.id == id })) }
}
