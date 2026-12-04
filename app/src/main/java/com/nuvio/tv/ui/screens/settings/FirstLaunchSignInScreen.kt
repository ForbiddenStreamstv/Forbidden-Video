package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.collectAsState
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.fvaccount.ForbiddenAccount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Forbidden Video: full-screen sign-in shown when the app opens and this TV isn't signed in.
 * "Not now" hides it until the app is next opened.
 */
@Composable
fun FirstLaunchSignInScreen(
    account: ForbiddenAccount,
    scope: CoroutineScope,
) {
    val state by account.state.collectAsState()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val usernameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val site = account.siteUrl.removePrefix("https://").removePrefix("http://")
    val green = Color(0xFF7BC13A)
    val canSubmit = !state.busy && username.isNotBlank() && password.isNotEmpty()
    val submit = { if (canSubmit) scope.launch { account.signIn(username, password) } }

    LaunchedEffect(Unit) {
        repeat(3) { withFrameNanos { } }
        runCatching { usernameFocus.requestFocus() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF16230E), Color(0xFF0A0D08)),
                    radius = 1400f
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 96.dp),
            horizontalArrangement = Arrangement.spacedBy(80.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Image(
                    painter = painterResource(R.drawable.app_logo_wordmark),
                    contentDescription = "Forbidden Video",
                    modifier = Modifier.width(420.dp)
                )
                Text(
                    "PLUG IN THE REVOLUTION",
                    color = green,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.4.sp
                )
                Text(
                    "Sign in with your Forbidden Video account to load your addons on this TV.",
                    color = Color(0xFF9AA890),
                    fontSize = 17.sp,
                    lineHeight = 26.sp,
                    modifier = Modifier.width(420.dp)
                )
            }

            Column(
                modifier = Modifier
                    .width(500.dp)
                    .background(Color(0xFF141A10), RoundedCornerShape(24.dp))
                    .border(1.dp, Color(0xFF222C1B), RoundedCornerShape(24.dp))
                    .padding(start = 36.dp, end = 36.dp, top = 34.dp, bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("Sign in", color = Color(0xFFEEF3E8), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                AccountTextField(
                    label = "Username",
                    value = username,
                    onValueChange = { username = it.take(32) },
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next,
                    onIme = { runCatching { passwordFocus.requestFocus() } },
                    modifier = Modifier.focusRequester(usernameFocus)
                )
                AccountTextField(
                    label = "Password",
                    value = password,
                    onValueChange = { password = it.take(128) },
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                    password = true,
                    onIme = { submit() },
                    modifier = Modifier.focusRequester(passwordFocus)
                )
                Button(
                    onClick = { submit() },
                    enabled = canSubmit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(top = 4.dp),
                    colors = ButtonDefaults.colors(
                        containerColor = green,
                        contentColor = Color(0xFF0A0D08),
                        focusedContainerColor = Color(0xFF9BE05A),
                        focusedContentColor = Color(0xFF0A0D08),
                        disabledContainerColor = Color(0xFF2A3520),
                        disabledContentColor = Color(0xFF9AA890)
                    )
                ) {
                    Text(
                        if (state.busy) "Signing in…" else "Sign in",
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                state.message?.let {
                    Text(it, color = Color(0xFFFF8A80), fontSize = 15.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                }
                Text(
                    "No account? Make one free at\n$site",
                    color = Color(0xFF9AA890),
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(2.dp))
                Button(
                    onClick = { account.skipSignIn() },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    colors = ButtonDefaults.colors(
                        containerColor = Color.Transparent,
                        contentColor = Color(0xFF9AA890),
                        focusedContainerColor = Color(0xFF1A2214),
                        focusedContentColor = Color(0xFFEEF3E8)
                    )
                ) {
                    Text("Not now", fontSize = 15.sp)
                }
            }
        }
    }
}
