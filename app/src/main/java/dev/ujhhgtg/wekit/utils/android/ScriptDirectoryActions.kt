package dev.ujhhgtg.wekit.utils.android

import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.DocumentsContract
import java.io.File

object ScriptDirectoryActions {
    fun copy(context: Context, directory: File) {
        copyToClipboard(context, directory.absolutePath)
        showToast(context, "已复制脚本目录")
    }

    fun open(context: Context, directory: File) {
        runCatching {
            val relative = directory.relativeTo(Environment.getExternalStorageDirectory()).invariantSeparatorsPath
            require(relative != ".." && !relative.startsWith("../")) { "目录不属于当前用户存储" }
            val uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$relative")
            context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }.onFailure {
            copyToClipboard(context, directory.absolutePath)
            showToast(context, "目录打开失败，路径已复制：${it.message.orEmpty()}")
        }
    }
}
