package dev.ujhhgtg.wekit.ui.content.m3

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import dev.ujhhgtg.wekit.ui.utils.theme.WuyuGlassScene
import dev.ujhhgtg.wekit.ui.utils.theme.wuyuGlass
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.window.Dialog
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.liquid.rememberCombinedBackdrop
import dev.ujhhgtg.wekit.ui.utils.theme.LocalWuyuGlass
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.ui.content.m3BackdropLayer

/** Bottom padding so scrollable content clears the system nav bar comfortably. */
val SETTINGS_CONTENT_BOTTOM_INSET = 32.dp

/**
 * Shared settings scaffold: collapsing blurred
 * [ExpressiveCollapsingTopAppBar] with an optional back button + a scroll-through-blur [LazyColumn], mirroring
 * [dev.ujhhgtg.wekit.activity.settings.M3ListScaffold] with back and action callbacks.
 */
@Composable
fun SettingsScaffold(
    title: String,
    onBack: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    GlassScrollScaffold(title, onBack, toolbarActions = {
        Row { actions() }
    }) { padding, list, _ ->
        LazyColumn(list, contentPadding = padding, content = content)
    }
}


/** Shared glass scaffold for pages that already own their list or custom scroll content. */
@Composable
fun GlassSettingsScaffold(
    title: String,
    onBack: (() -> Unit)?,
    toolbarActions: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    GlassScrollScaffold(title, onBack, toolbarActions, captureList = false) { padding, _, _ ->
        Box(Modifier.fillMaxSize().padding(padding)) { content() }
    }
}

/**
 * Pass the insets into the scroll container, not its parent. This keeps the first item
 * visible at rest but lets the moving feed continue behind both floating controls.
 * Record only the list, never a sibling that samples it.
 */
@Composable
fun GlassScrollScaffold(
    title: String,
    onBack: (() -> Unit)?,
    toolbarActions: @Composable () -> Unit = {},
    captureList: Boolean = true,
    inlineHeading: Boolean = false,
    content: @Composable (PaddingValues, Modifier, Backdrop?) -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    WuyuGlassScene {
        val scene = LocalWuyuGlass.current
        val feed = if (captureList && scene != null) rememberLayerBackdrop() else null
        val glass = if (scene != null && feed != null) rememberCombinedBackdrop(scene, feed) else scene
        Scaffold(
            modifier = if (inlineHeading) Modifier.fillMaxSize() else Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = Color.Transparent,
            topBar = {
                if (!inlineHeading) ExpressiveCollapsingTopAppBar(
                    title = title,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                        .wuyuGlass(RoundedCornerShape(26.dp), glass, overContent = captureList),
                    navigationIcon = { if (onBack != null) ExpressiveBackButton(onClick = onBack) },
                    actions = { toolbarActions() },
                    scrollBehavior = scrollBehavior,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent,
                    ),
                )
            },
        ) { padding ->
            content(padding, Modifier.fillMaxSize().m3BackdropLayer(feed), glass)
        }
    }
}

/**
 * Full-viewport empty state for a settings list: centered title, optional message,
 * and optional filled action button.
 */
@Composable
fun LazyItemScope.SettingsEmptyState(
    title: String,
    message: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillParentMaxSize().padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (message != null) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            if (actionLabel != null && onAction != null) {
                Button(
                    onClick = onAction,
                    modifier = Modifier.padding(top = 24.dp),
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

/** Two-button confirmation dialog; [destructive] tints the confirm action with the error color. */
@Composable
fun SettingsConfirmDialog(
    show: Boolean,
    title: String,
    message: String,
    confirmLabel: String,
    dismissLabel: String,
    destructive: Boolean = false,
    loading: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (!show) return
    Dialog(onDismissRequest = { if (!loading) onDismiss() }) {
        WuyuGlassScene(Modifier.fillMaxWidth(), floating = true) {
            AlertDialogContent(
                title = { Text(title) },
                text = { Text(message) },
                confirmButton = {
                    TextButton(onClick = onConfirm, enabled = !loading) {
                        if (loading) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text(confirmLabel, color = if (destructive) MaterialTheme.colorScheme.error
                                else LocalContentColor.current)
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss, enabled = !loading) { Text(dismissLabel) }
                },
            )
        }
    }
}

/**
 * Back guard shared by the detail screens' creation mode: while [guardActive] (a savable but
 * unsaved draft), every back attempt — scaffold back button or system gesture — opens a
 * confirm-discard dialog instead of leaving; otherwise back passes straight through. Returns the
 * guarded callback to hand to [SettingsScaffold]'s onBack. Dialog copy defaults to the
 * creation wording; override the labels for other guard kinds (e.g. discarding edits).
 */
@Composable
fun rememberCreationBackGuard(
    guardActive: Boolean,
    onBack: () -> Unit,
    dialogTitle: String = stringResource(R.string.agent_discard_creation_title),
    dialogMessage: String = stringResource(R.string.agent_discard_creation_message),
    confirmLabel: String = stringResource(R.string.agent_discard_creation_confirm),
): () -> Unit {
    var showDiscard by remember { mutableStateOf(false) }
    BackHandler(enabled = guardActive) { showDiscard = true }
    SettingsConfirmDialog(
        show = showDiscard,
        title = dialogTitle,
        message = dialogMessage,
        confirmLabel = confirmLabel,
        dismissLabel = stringResource(R.string.dialog_cancel),
        destructive = true,
        onConfirm = {
            showDiscard = false
            onBack()
        },
        onDismiss = { showDiscard = false },
    )
    return { if (guardActive) showDiscard = true else onBack() }
}

/** Compact list action button with a leading icon that swaps to a progress spinner while loading. */
@Composable
fun SettingsListActionButton(
    label: String,
    icon: ImageVector,
    loading: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.size(8.dp))
        Text(label)
    }
}

/** Horizontal wrapper for paired list actions, applying content padding and the bottom inset. */
@Composable
fun SettingsActionRow(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = SETTINGS_CONTENT_BOTTOM_INSET),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** Full-height editor sheet: scrolling body content plus a fixed bottom action bar. */
@Composable
fun SettingsEditorSheet(
    show: Boolean,
    title: String,
    onDismiss: () -> Unit,
    bottomBar: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!show) return
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                content = content,
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 8.dp),
            ) {
                bottomBar()
            }
        }
    }
}
