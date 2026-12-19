package dev.ujhhgtg.wekit.utils

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.i18n.LocaleResourceMode
import dev.ujhhgtg.wekit.i18n.LocalizedContextFactory
import dev.ujhhgtg.wekit.i18n.WeKitLocaleController
import dev.ujhhgtg.wekit.utils.android.showToast

/**
 * Registers the file-picker and save-file launchers that drive the
 * "decompile BeanShell snapshot" flow and returns the launcher that opens the
 * input file picker. Launch it with a MIME filter such as all-types to start.
 *
 * Must be called before the host activity reaches the STARTED state, i.e.
 * during property init or `onCreate`.
 *
 * @param onFinished invoked at every terminal point of the flow (selection
 * cancelled, decompile error, save done or cancelled). Defaults to a no-op;
 * a transient host such as [dev.ujhhgtg.wekit.activity.TransparentActivity]
 * can pass `{ finish() }` to dismiss itself once the flow ends.
 */
fun ComponentActivity.registerBshSnapshotDecompileLaunchers(
    onFinished: () -> Unit = {}
): ActivityResultLauncher<String> {
    var pendingResult: String? = null

    fun localizedContext() = LocalizedContextFactory.create(
        this,
        WeKitLocaleController.resolvedLocale,
        LocaleResourceMode.ModuleApp,
    )

    fun showError(error: Exception) {
        val context = localizedContext()
        showToast(context, context.getString(R.string.noncompose_bsh_error, error.message ?: error.javaClass.simpleName))
    }

    val saveFileLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        val text = pendingResult
        pendingResult = null
        if (uri == null || text == null) {
            onFinished()
        } else {
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val output = contentResolver.openOutputStream(uri) ?: throw IOException("Cannot open output file")
                        output.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    }
                    val context = localizedContext()
                    showToast(context, context.getString(R.string.noncompose_bsh_saved, uri))
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    showError(error)
                } finally {
                    onFinished()
                }
            }
        }
    }

    return registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            pendingResult = null
            lifecycleScope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        val input = contentResolver.openInputStream(uri) ?: throw IOException("Cannot open snapshot file")
                        input.use { BshSnapshotDecompiler.decompileStream(it).trim() }
                    }
                    if (result.isEmpty()) {
                        val context = localizedContext()
                        showToast(context, context.getString(R.string.noncompose_bsh_empty_result))
                        onFinished()
                        return@launch
                    }
                    pendingResult = result
                    val inputName = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast(".") ?: "decompiled"
                    saveFileLauncher.launch("$inputName.java")
                } catch (error: CancellationException) {
                    pendingResult = null
                    throw error
                } catch (error: Exception) {
                    pendingResult = null
                    showError(error)
                    onFinished()
                }
            }
        } else {
            pendingResult = null
            val context = localizedContext()
            showToast(context, context.getString(R.string.noncompose_bsh_selection_cancelled))
            onFinished()
        }
    }
}
