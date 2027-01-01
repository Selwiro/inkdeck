package ink.inkdeck.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ink.inkdeck.MainViewModel
import ink.inkdeck.R
import ink.inkdeck.data.SyncEngine
import ink.inkdeck.data.SyncRequired
import ink.inkdeck.data.SyncState

/** 手动 AnkiWeb 同步页（二期）。e-ink：无动画，状态用静态文字展示。 */
@Composable
fun SyncScreen(
    viewModel: MainViewModel,
    engine: SyncEngine,
    onBack: () -> Unit,
) {
    val state = engine.state
    val auth = engine.auth
    var username by remember { mutableStateOf(auth?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }

    LaunchedEffect(state) {
        if (state is SyncState.Success) {
            viewModel.invalidateSearch()
            if (state.collectionReplaced) viewModel.resetAfterCollectionChange()
        }
    }
    LaunchedEffect(auth) {
        // 登录成功或退出后都不再把密码留在内存/输入框中。
        password = ""
    }

    InkPageScaffold(
        title = stringResource(R.string.sync_title),
        onBack = onBack,
    ) {
        Spacer(Modifier.height(inkDp(16.dp)))
        if (auth == null) {
            LoginSection(
                state = state,
                username = username,
                password = password,
                onUsername = { username = it },
                onPassword = { password = it },
                onLogin = { engine.login(username, password) },
            )
        } else {
            LoggedInSection(
                authName = auth.username ?: "AnkiWeb",
                state = state,
                mediaProgress = engine.mediaProgress,
                serverMessage = engine.serverMessage,
                onSync = engine::sync,
                onAbort = engine::abort,
                onLogout = engine::logout,
                onUpload = { engine.confirmFullSync(upload = true) },
                onDownload = { engine.confirmFullSync(upload = false) },
                onReset = engine::resetMessage,
            )
        }
    }
}

@Composable
private fun LoginSection(
    state: SyncState,
    username: String,
    password: String,
    onUsername: (String) -> Unit,
    onPassword: (String) -> Unit,
    onLogin: () -> Unit,
) {
    InkSectionTitle(stringResource(R.string.sync_login_hint))
    Spacer(Modifier.height(inkDp(12.dp)))
    InkText(text = stringResource(R.string.sync_email), size = 14.sp)
    Spacer(Modifier.height(inkDp(4.dp)))
    SyncTextField(value = username, onValueChange = onUsername)
    Spacer(Modifier.height(inkDp(8.dp)))
    InkText(text = stringResource(R.string.sync_password), size = 14.sp)
    Spacer(Modifier.height(inkDp(4.dp)))
    SyncTextField(value = password, onValueChange = onPassword, password = true)
    Spacer(Modifier.height(inkDp(16.dp)))
    val busy = state is SyncState.LoggingIn
    InkPrimaryButton(
        label = stringResource(if (busy) R.string.sync_logging_in else R.string.sync_login),
        onClick = onLogin,
        modifier = Modifier.fillMaxWidth(),
        enabled = !busy && username.isNotBlank() && password.isNotEmpty(),
    )
    if (state is SyncState.Failed) {
        Spacer(Modifier.height(inkDp(12.dp)))
        InkText(
            text = syncFailureText(state.message),
            size = 16.sp,
        )
    }
}

@Composable
private fun SyncTextField(
    value: String,
    onValueChange: (String) -> Unit,
    password: Boolean = false,
) {
    val ink = LocalInkColors.current.ink
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        textStyle = TextStyle(color = ink, fontSize = 18.sp),
        cursorBrush = SolidColor(ink),
        modifier = Modifier
            .fillMaxWidth()
            .border(width = 1.dp, color = ink)
            .padding(horizontal = inkDp(12.dp), vertical = inkDp(10.dp)),
    )
}

@Composable
private fun LoggedInSection(
    authName: String,
    state: SyncState,
    mediaProgress: ink.inkdeck.data.MediaSyncSnapshot?,
    serverMessage: String?,
    onSync: () -> Unit,
    onAbort: () -> Unit,
    onLogout: () -> Unit,
    onUpload: () -> Unit,
    onDownload: () -> Unit,
    onReset: () -> Unit,
) {
    InkText(text = stringResource(R.string.sync_logged_in_as, authName), size = 18.sp)
    Spacer(Modifier.height(inkDp(8.dp)))
    if (state is SyncState.FullSyncRequired) {
        InkText(
            text = stringResource(R.string.sync_full_required),
            size = 20.sp,
            weight = androidx.compose.ui.text.font.FontWeight.Bold,
        )
        Spacer(Modifier.height(inkDp(6.dp)))
        InkText(text = stringResource(R.string.sync_full_warning), size = 14.sp)
        if (state.serverMessage.isNotBlank()) {
            Spacer(Modifier.height(inkDp(6.dp)))
            InkText(
                text = stringResource(R.string.sync_server_message, state.serverMessage),
                size = 14.sp,
            )
        }
        Spacer(Modifier.height(inkDp(12.dp)))
        when (state.required) {
            SyncRequired.FULL_UPLOAD -> InkPrimaryButton(
                label = stringResource(R.string.sync_upload),
                onClick = onUpload,
                modifier = Modifier.fillMaxWidth(),
            )
            SyncRequired.FULL_DOWNLOAD -> InkPrimaryButton(
                label = stringResource(R.string.sync_download),
                onClick = onDownload,
                modifier = Modifier.fillMaxWidth(),
            )
            else -> Column {
                InkPrimaryButton(
                    label = stringResource(R.string.sync_upload),
                    onClick = onUpload,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(inkDp(8.dp)))
                InkOutlineButton(
                    label = stringResource(R.string.sync_download),
                    onClick = onDownload,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Spacer(Modifier.height(inkDp(8.dp)))
        InkOutlineButton(
            label = stringResource(R.string.sync_logout),
            onClick = onLogout,
            modifier = Modifier.fillMaxWidth(),
        )
        return
    }

    val syncing = state is SyncState.Syncing || state is SyncState.SyncingMedia
    when (state) {
        SyncState.Idle -> InkText(text = stringResource(R.string.sync_idle), size = 16.sp)
        SyncState.Syncing -> InkText(text = stringResource(R.string.sync_syncing), size = 18.sp)
        SyncState.SyncingMedia -> {
            InkText(text = stringResource(R.string.sync_syncing_media), size = 18.sp)
            if (mediaProgress != null) {
                Spacer(Modifier.height(inkDp(6.dp)))
                InkText(
                    text = stringResource(
                        R.string.sync_media_progress,
                        mediaProgress.checked, mediaProgress.added, mediaProgress.removed,
                    ),
                    size = 16.sp,
                )
            }
        }
        is SyncState.Success -> InkText(text = state.message, size = 18.sp)
        is SyncState.Failed -> InkText(
            text = syncFailureText(state.message),
            size = 16.sp,
        )
        else -> Unit
    }
    if (serverMessage != null && state !is SyncState.Syncing && state !is SyncState.SyncingMedia) {
        Spacer(Modifier.height(inkDp(6.dp)))
        InkText(
            text = stringResource(R.string.sync_server_message, serverMessage),
            size = 14.sp,
        )
    }
    Spacer(Modifier.height(inkDp(12.dp)))
    if (syncing) {
        InkOutlineButton(
            label = stringResource(R.string.sync_cancel),
            onClick = onAbort,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        if (state is SyncState.Failed) {
            InkOutlineButton(
                label = stringResource(R.string.sync_dismiss),
                onClick = onReset,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(inkDp(8.dp)))
        }
        InkPrimaryButton(
            label = stringResource(R.string.sync_now),
            onClick = onSync,
            modifier = Modifier.fillMaxWidth(),
            enabled = state !is SyncState.Success || state.collectionReplaced.not(),
        )
        Spacer(Modifier.height(inkDp(8.dp)))
        InkOutlineButton(
            label = stringResource(R.string.sync_logout),
            onClick = onLogout,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}


@Composable
private fun syncFailureText(message: String): String {
    val res = when (message.substringBefore(':', missingDelimiterValue = "")) {
        "NETWORK_ERROR" -> R.string.sync_error_network
        "SYNC_AUTH_ERROR" -> R.string.sync_error_auth
        "SYNC_SERVER_MESSAGE" -> R.string.sync_error_server
        "SYNC_OTHER_ERROR" -> R.string.sync_error_other
        "INTERRUPTED" -> R.string.sync_error_interrupted
        "IO_ERROR", "OS_ERROR" -> R.string.sync_error_network
        else -> null
    }
    return if (res != null) stringResource(res) else stringResource(R.string.sync_failed, message)
}
