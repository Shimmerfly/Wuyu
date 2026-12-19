package dev.ujhhgtg.wekit.activity.settings

import android.content.Context
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.activity.TransparentActivity
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.showToastSuspend
import dev.ujhhgtg.wekit.utils.restartHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.coroutines.coroutineContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Shared configuration I/O used by both settings engines. */
object SettingsConfigActions {
    data class Status(val busy: Boolean = false, val message: String = "", val cancellable: Boolean = false)
    private val mutableStatus = MutableStateFlow(Status())
    val status = mutableStatus.asStateFlow()
    private val cancelled = AtomicBoolean(false)
    private val operationLock = Any()
    private var operationReserved = false
    private var operationGeneration = 0L

    private fun begin(): Boolean = synchronized(operationLock) {
        if (operationReserved) return@synchronized false
        operationReserved = true
        operationGeneration++
        cancelled.set(false)
        mutableStatus.value = Status(true, "请选择备份文件", false)
        true
    }

    fun cancel() = synchronized(operationLock) {
        if (mutableStatus.value.cancellable) cancelled.set(true)
    }

    private fun launchPicker(context: Context, action: androidx.fragment.app.FragmentActivity.() -> Unit) {
        val generation = synchronized(operationLock) { operationGeneration }
        try {
            TransparentActivity.launch(context) {
                lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
                    override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) {
                        synchronized(operationLock) {
                            if (generation == operationGeneration && operationReserved && mutableStatus.value.message == "请选择备份文件") {
                                mutableStatus.value = Status(message = "文件选择已中断，可重新操作")
                                operationReserved = false
                            }
                        }
                    }
                })
                try { action(this) }
                catch (error: Exception) {
                    mutableStatus.value = Status(message = "文件选择失败：${error.message}")
                    WeLogger.e("BackupCoordinator", "document picker failed", error)
                    synchronized(operationLock) { operationReserved = false }
                    finish()
                }
            }
        } catch (error: Exception) {
            mutableStatus.value = Status(message = "文件选择失败：${error.message}")
            WeLogger.e("BackupCoordinator", "document picker launch failed", error)
            synchronized(operationLock) { operationReserved = false }
        }
    }

    fun export(platformContext: Context, localizedContext: () -> Context) {
        if (!begin()) return
        launchPicker(platformContext) {
            val exportLauncher = registerForActivityResult(
                ActivityResultContracts.CreateDocument("application/zip"),
            ) { uri ->
                if (uri == null) {
                    mutableStatus.value = Status(message = "已取消导出")
                    synchronized(operationLock) { operationReserved = false }
                    finish()
                    return@registerForActivityResult
                }
                mutableStatus.value = Status(true, "正在准备导出", true)
                lifecycleScope.launch(Dispatchers.IO) {
                    val temporary = File(platformContext.cacheDir, ".wekit-export-${UUID.randomUUID()}.wekitbackup")
                    val jobContext = coroutineContext
                    val operation = BackupCoordinator.Operation({
                        jobContext.ensureActive()
                        if (cancelled.get()) throw CancellationException("已取消导出")
                    }, { mutableStatus.value = Status(true, it, true) })
                    var complete = false
                    try {
                        BackupCoordinator.create(platformContext, temporary, operation)
                        operation.progress("正在写入所选位置")
                        platformContext.contentResolver.openOutputStream(uri, "w")!!.use { output ->
                            temporary.inputStream().use { BackupCoordinator.copyChecked(it, output, BackupCoordinator.MAX_ARCHIVE_BYTES, operation) }
                        }
                        complete = true
                        mutableStatus.value = Status(message = "配置导出完成")
                        showToastSuspend(localizedContext().getString(R.string.config_export_success))
                    } catch (error: CancellationException) {
                        mutableStatus.value = Status(message = "已取消导出")
                        throw error
                    } catch (error: Exception) {
                        mutableStatus.value = Status(message = "导出失败：${error.message ?: error.javaClass.simpleName}")
                        showToastSuspend(localizedContext().getString(R.string.config_export_failed))
                        WeLogger.e("BackupCoordinator", "failed to export backup", error)
                    } finally {
                        temporary.delete()
                        if (!complete) {
                            try {
                                check(android.provider.DocumentsContract.deleteDocument(platformContext.contentResolver, uri)) { "文档提供方未删除未完成的备份" }
                            } catch (error: Exception) {
                                mutableStatus.value = Status(message = "${mutableStatus.value.message}；所选位置可能留有未完成备份")
                                WeLogger.e("BackupCoordinator", "partial export cleanup failed", error)
                            }
                        }
                        withContext(NonCancellable + Dispatchers.Main) { finish() }
                    }
                }.invokeOnCompletion { finishOperation() }
            }
            exportLauncher.launch("Wuyu-${System.currentTimeMillis()}.wekitbackup")
        }
    }

    fun importFromDocument(platformContext: Context, localizedContext: () -> Context) {
        if (!begin()) return
        launchPicker(platformContext) {
            val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri == null) {
                    mutableStatus.value = Status(message = "已取消导入")
                    synchronized(operationLock) { operationReserved = false }
                    finish()
                    return@registerForActivityResult
                }
                mutableStatus.value = Status(true, "正在准备导入", true)
                lifecycleScope.launch(Dispatchers.IO) {
                    val temporary = File(platformContext.cacheDir, ".wekit-import-${UUID.randomUUID()}.wekitbackup")
                    val jobContext = coroutineContext
                    val operation = BackupCoordinator.Operation({
                        jobContext.ensureActive()
                        if (cancelled.get()) throw CancellationException("已取消导入")
                    }, { mutableStatus.value = Status(true, it, true) })
                    var applied = false
                    try {
                        operation.progress("正在读取所选备份")
                        platformContext.contentResolver.openInputStream(uri)!!.use { input ->
                            temporary.outputStream().use { output -> BackupCoordinator.copyChecked(input, output, BackupCoordinator.MAX_ARCHIVE_BYTES, operation) }
                        }
                        BackupCoordinator.import(platformContext, temporary, operation) {
                            operation.progress("校验通过，正在创建还原点")
                            BackupCoordinator.createPreImportBackup(platformContext, operation)
                            synchronized(operationLock) {
                                operation.checkpoint()
                                mutableStatus.value = Status(true, "正在应用配置", false)
                            }
                        }
                        applied = true
                        mutableStatus.value = Status(message = "配置导入完成，正在重启")
                        showToastSuspend(localizedContext().getString(R.string.config_import_success))
                    } catch (error: CancellationException) {
                        mutableStatus.value = Status(message = if (applied) "配置已导入" else "已取消导入，原配置保留")
                        throw error
                    } catch (error: Exception) {
                        mutableStatus.value = Status(message = "导入失败：${error.message ?: error.javaClass.simpleName}")
                        showToastSuspend(localizedContext().getString(R.string.config_import_failed))
                        WeLogger.e("BackupCoordinator", "failed to import backup", error)
                    } finally {
                        temporary.delete()
                        withContext(NonCancellable + Dispatchers.Main) {
                            finish()
                            if (applied) BackupCoordinator.restartAfterImport()
                        }
                    }
                }.invokeOnCompletion { finishOperation() }
            }
            importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "application/x-wekitbackup"))
        }
    }

    fun clear() {
        BackupCoordinator.clearAll(HostInfo.application)
    }

    private fun finishOperation() = synchronized(operationLock) {
        if (mutableStatus.value.busy) mutableStatus.value = Status(message = "操作已中断，可重新操作")
        operationReserved = false
    }

    fun clearLegacyData() {
        BackupCoordinator.clearLegacyData(HostInfo.application)
    }

    fun clearAndRestart() {
        clear()
        restartHost()
    }
}
