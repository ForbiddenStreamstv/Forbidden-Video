package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Text
import com.nuvio.tv.core.fvaccount.ForbiddenAccount
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ForbiddenAccountViewModel @Inject constructor(
    val account: ForbiddenAccount
) : ViewModel() {
    val state = account.state
    fun signIn(user: String, pass: String) = viewModelScope.launch { account.signIn(user, pass) }
    fun sync() = viewModelScope.launch { account.syncNow() }
    fun signOut() = account.signOut()
}

/** Forbidden Video: Settings → Account. Username + password for the Forbidden Video website. */
@Composable
internal fun ForbiddenAccountSettingsContent(
    initialFocusRequester: FocusRequester?,
    viewModel: ForbiddenAccountViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val site = viewModel.account.siteUrl.removePrefix("https://").removePrefix("http://")

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        SettingsDetailHeader(
            title = "Account",
            subtitle = if (state.signedIn) "Signed in as ${state.username}"
            else "Sign in to load the addons from your Forbidden Video account"
        )
        SettingsGroupCard(modifier = Modifier.fillMaxWidth()) {
            if (!viewModel.account.isConfigured) {
                Text(
                    "The account website hasn't been connected to this build yet.",
                    color = NuvioTheme.colors.TextSecondary
                )
            } else if (state.signedIn) {
                SettingsActionRow(
                    title = "Sync addons now",
                    subtitle = "Load the addon list from $site",
                    trailingIcon = Icons.Default.Sync,
                    enabled = !state.busy,
                    onClick = { viewModel.sync() },
                    modifier = initialFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier
                )
                SettingsActionRow(
                    title = "Sign out",
                    subtitle = state.username,
                    trailingIcon = Icons.AutoMirrored.Filled.Logout,
                    enabled = !state.busy,
                    onClick = { viewModel.signOut() }
                )
            } else {
                var username by remember { mutableStateOf("") }
                var password by remember { mutableStateOf("") }
                val passwordFocus = remember { FocusRequester() }
                AccountTextField(
                    label = "Username",
                    value = username,
                    onValueChange = { username = it.take(32) },
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next,
                    onIme = { runCatching { passwordFocus.requestFocus() } },
                    modifier = initialFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier
                )
                AccountTextField(
                    label = "Password",
                    value = password,
                    onValueChange = { password = it.take(128) },
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                    password = true,
                    onIme = {
                        if (username.isNotBlank() && password.isNotEmpty()) viewModel.signIn(username, password)
                    },
                    modifier = Modifier.focusRequester(passwordFocus)
                )
                SettingsActionRow(
                    title = if (state.busy) "Signing in…" else "Sign in",
                    subtitle = "Use your Forbidden Video username and password",
                    trailingIcon = Icons.AutoMirrored.Filled.Login,
                    enabled = !state.busy && username.isNotBlank() && password.isNotEmpty(),
                    onClick = { viewModel.signIn(username, password) }
                )
            }
            state.message?.let {
                Text(it, color = NuvioTheme.colors.Secondary, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

@Composable
internal fun AccountTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    keyboardType: KeyboardType,
    imeAction: ImeAction,
    onIme: () -> Unit,
    modifier: Modifier = Modifier,
    password: Boolean = false
) {
    var focused by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = NuvioTheme.colors.TextSecondary, fontSize = 14.sp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .border(
                    width = 2.dp,
                    color = if (focused) NuvioTheme.colors.Secondary else NuvioTheme.colors.Border,
                    shape = RoundedCornerShape(12.dp)
                )
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = NuvioTheme.colors.TextPrimary, fontSize = 20.sp),
                cursorBrush = SolidColor(NuvioTheme.colors.Secondary),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
                keyboardActions = KeyboardActions(onNext = { onIme() }, onDone = { onIme() }),
                modifier = modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
            )
        }
    }
}
