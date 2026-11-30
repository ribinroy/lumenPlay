package com.ribin.lumenplay.mobile.signin

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.mobile.MobileApp
import com.ribin.lumenplay.mobile.ui.theme.Lumen
import kotlinx.coroutines.delay

class SignInViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as MobileApp).graph
    val plex = PlexSignIn(graph, viewModelScope)
    val jellyfin = JellyfinSignIn(graph, viewModelScope)
    val emby = EmbySignIn(graph, viewModelScope)
    val servers = graph.serverStore.servers
}

/**
 * First run / "Add a server": the three server marks, then one pane per server with the same
 * shape — code (or form) → waiting → signed in. On a phone the approving device is often the
 * phone itself, so the Plex pane opens plex.tv/link in the browser; the code stays on screen.
 */
@Composable
fun SignInScreen(onDone: () -> Unit, canClose: Boolean, vm: SignInViewModel = viewModel()) {
    var pane by rememberSaveable { mutableStateOf<ServerKind?>(null) }
    BackHandler(enabled = pane != null) {
        vm.plex.cancel(); vm.jellyfin.cancel(); vm.emby.reset()
        pane = null
    }
    Box(Modifier.fillMaxSize().background(Lumen.Bg).windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(48.dp)) {
                    if (pane != null || canClose) {
                        IconButton(onClick = {
                            if (pane != null) { vm.plex.cancel(); vm.jellyfin.cancel(); vm.emby.reset(); pane = null } else onDone()
                        }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Lumen.Text) }
                    }
                }
                when (pane) {
                    null -> Choose(onPick = { k ->
                        pane = k
                        when (k) {
                            ServerKind.PLEX -> vm.plex.start()
                            ServerKind.JELLYFIN -> vm.jellyfin.discover()
                            ServerKind.EMBY -> vm.emby.reset()
                        }
                    })
                    ServerKind.PLEX -> PlexPane(vm.plex, onDone)
                    ServerKind.JELLYFIN -> JellyfinPane(vm.jellyfin, onDone)
                    ServerKind.EMBY -> EmbyPane(vm.emby, onDone)
                }
            }
        }
    }
}

@Composable
private fun Choose(onPick: (ServerKind) -> Unit) {
    Spacer(Modifier.height(24.dp))
    Text("LumenPlay", style = MaterialTheme.typography.displaySmall, color = Lumen.Text)
    Text(
        "Connect your media servers. Everything you watch here stays in sync with them.",
        style = MaterialTheme.typography.bodyMedium, color = Lumen.Muted, modifier = Modifier.padding(top = 8.dp, bottom = 28.dp),
    )
    ServerTile(ServerKind.PLEX, "Plex", "Link with a code at plex.tv/link", onPick)
    ServerTile(ServerKind.JELLYFIN, "Jellyfin", "Quick Connect code", onPick)
    ServerTile(ServerKind.EMBY, "Emby", "User name and password", onPick)
}

@Composable
private fun ServerTile(kind: ServerKind, name: String, hint: String, onPick: (ServerKind) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).heightIn(min = 72.dp)
            .clip(RoundedCornerShape(16.dp)).background(Lumen.Card).border(1.dp, Lumen.Border, RoundedCornerShape(16.dp))
            .clickable { onPick(kind) }.padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Lumen.of(kind)), contentAlignment = Alignment.Center) {
            Text(name.take(1), style = MaterialTheme.typography.titleLarge, color = Lumen.OnLight)
        }
        Spacer(Modifier.width(16.dp))
        Column {
            Text(name, style = MaterialTheme.typography.titleMedium, color = Lumen.Text)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = Lumen.Muted)
        }
    }
}

@Composable
private fun PaneTitle(kind: ServerKind, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp, bottom = 16.dp)) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(Lumen.of(kind)))
        Spacer(Modifier.width(10.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium, color = Lumen.Text)
    }
}

@Composable
private fun PlexPane(flow: PlexSignIn, onDone: () -> Unit) {
    val st by flow.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    PaneTitle(ServerKind.PLEX, "Connect Plex")
    CodeStateView(st, onRetry = flow::start, onPick = flow::pick, onDone = onDone,
        howTo = "Open plex.tv/link on any device signed in to Plex — this phone works too — and enter this code.",
        extra = {
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PlexSignIn.LINK_URL))) } },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) { Text("Open plex.tv/link") }
        })
    Text(
        "LumenPlay only reads from your Plex server — it never changes anything on it.",
        style = MaterialTheme.typography.bodySmall, color = Lumen.Muted2, modifier = Modifier.padding(top = 24.dp),
    )
}

@Composable
private fun JellyfinPane(flow: JellyfinSignIn, onDone: () -> Unit) {
    val st by flow.state.collectAsStateWithLifecycle()
    val found by flow.found.collectAsStateWithLifecycle()
    val searching by flow.searching.collectAsStateWithLifecycle()
    var address by rememberSaveable { mutableStateOf("") }
    PaneTitle(ServerKind.JELLYFIN, "Connect Jellyfin")
    if (st == CodeState.Idle || st is CodeState.Error) {
        if (searching) Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Lumen.Accent)
            Text("  Looking for servers on this network…", style = MaterialTheme.typography.bodySmall, color = Lumen.Muted)
        }
        found.forEach { s ->
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp))
                    .background(Lumen.Card).clickable { flow.start(s.url) }.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s.name, style = MaterialTheme.typography.titleSmall, color = Lumen.Text)
                    Text(s.address, style = MaterialTheme.typography.labelSmall, color = Lumen.Muted)
                }
                Text("Connect", style = MaterialTheme.typography.labelLarge, color = Lumen.Accent)
            }
        }
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = address, onValueChange = { address = it }, singleLine = true,
            label = { Text("Server address") }, placeholder = { Text("192.168.0.20:8096") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Button(onClick = { flow.start(address) }, enabled = address.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Get a code") }
        (st as? CodeState.Error)?.let { Text(it.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp)) }
    } else {
        CodeStateView(st, onRetry = flow::retry, onPick = {}, onDone = onDone,
            howTo = "On a device signed in to Jellyfin, open your profile → Quick Connect and enter this code.")
    }
    // the password way, for the selected / typed server (also while a code is waiting)
    if (st !is CodeState.Success && st != CodeState.Loading) {
        PasswordOption(flow, server = flow.server ?: address)
    }
}

/**
 * "Use a password" (Jellyfin): user name + password against the chosen server. The password
 * lives only in this field and the one sign-in request; it is never stored.
 */
@Composable
private fun PasswordOption(flow: JellyfinSignIn, server: String) {
    val pw by flow.password.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    var user by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    Spacer(Modifier.height(20.dp))
    if (!open) {
        TextButton(onClick = { open = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Use a password instead") }
        return
    }
    Text("Sign in with a password", style = MaterialTheme.typography.titleMedium, color = Lumen.Text)
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(user, { user = it }, singleLine = true, label = { Text("User name") },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(password, { password = it }, singleLine = true, label = { Text("Password") },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(12.dp))
    Button(
        onClick = { flow.signInWithPassword(server, user, password) },
        enabled = pw != PasswordState.Loading && server.isNotBlank(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { if (pw == PasswordState.Loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Sign in") }
    if (server.isBlank()) Text("Pick a server or type its address above first.", style = MaterialTheme.typography.bodySmall, color = Lumen.Muted, modifier = Modifier.padding(top = 8.dp))
    (pw as? PasswordState.Error)?.let { Text(it.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp)) }
    Text("The password is used once to get a sign-in token and is never stored.",
        style = MaterialTheme.typography.bodySmall, color = Lumen.Muted2, modifier = Modifier.padding(top = 12.dp))
}

@Composable
private fun EmbyPane(flow: EmbySignIn, onDone: () -> Unit) {
    val st by flow.state.collectAsStateWithLifecycle()
    var address by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    PaneTitle(ServerKind.EMBY, "Connect Emby")
    when (val s = st) {
        is CodeState.Success -> Signed(s, onDone)
        else -> {
            OutlinedTextField(address, { address = it }, singleLine = true, label = { Text("Server address") }, placeholder = { Text("192.168.0.20:8096") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(user, { user = it }, singleLine = true, label = { Text("User name") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(password, { password = it }, singleLine = true, label = { Text("Password") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { flow.signIn(address, user, password) },
                enabled = st != CodeState.Loading, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) { if (st == CodeState.Loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Sign in") }
            (s as? CodeState.Error)?.let { Text(it.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp)) }
            Text("The password is used once to get a sign-in token and is never stored.",
                style = MaterialTheme.typography.bodySmall, color = Lumen.Muted2, modifier = Modifier.padding(top = 16.dp))
        }
    }
}

/** The shared code pane: loading → code tiles + countdown → pick a server → signed in / error. */
@Composable
private fun CodeStateView(
    st: CodeState,
    onRetry: () -> Unit,
    onPick: (ServerChoice) -> Unit,
    onDone: () -> Unit,
    howTo: String,
    extra: @Composable () -> Unit = {},
) {
    when (st) {
        CodeState.Idle, CodeState.Loading -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Lumen.Accent)
        }
        is CodeState.Code -> {
            Text(howTo, style = MaterialTheme.typography.bodyMedium, color = Lumen.Text2)
            Spacer(Modifier.height(20.dp))
            CodeTiles(st.code)
            Spacer(Modifier.height(12.dp))
            Countdown(st.expiresAtMs)
            extra()
        }
        is CodeState.PickServer -> {
            Text("Which server?", style = MaterialTheme.typography.titleMedium, color = Lumen.Text)
            st.servers.forEach { s ->
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp))
                        .background(Lumen.Card).clickable { onPick(s) }.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(s.name, style = MaterialTheme.typography.titleSmall, color = Lumen.Text)
                        Text(s.address, style = MaterialTheme.typography.labelSmall, color = Lumen.Muted)
                    }
                }
            }
        }
        is CodeState.Success -> Signed(st, onDone)
        is CodeState.Error -> {
            Text(st.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onRetry) { Text("Try again") }
        }
    }
}

@Composable
private fun CodeTiles(code: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        code.forEach { c ->
            Box(
                Modifier.size(width = 44.dp, height = 56.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x1FFFFFFF)),
                contentAlignment = Alignment.Center,
            ) { Text(c.toString(), style = MaterialTheme.typography.headlineMedium.copy(fontSize = 28.sp), color = Lumen.Text, textAlign = TextAlign.Center) }
        }
    }
}

@Composable
private fun Countdown(expiresAtMs: Long) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(expiresAtMs) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
    val left = ((expiresAtMs - now) / 1000).coerceAtLeast(0)
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = Lumen.Accent)
        Text("  Waiting for approval · code expires in ${left / 60}:${"%02d".format(left % 60)}", style = MaterialTheme.typography.bodySmall, color = Lumen.Muted)
    }
}

@Composable
private fun Signed(st: CodeState.Success, onDone: () -> Unit) {
    Text("Signed in", style = MaterialTheme.typography.titleLarge, color = Lumen.Text)
    Text(st.detail, style = MaterialTheme.typography.bodyMedium, color = Lumen.Muted, modifier = Modifier.padding(top = 4.dp))
    Spacer(Modifier.height(20.dp))
    Button(
        onClick = onDone,
        colors = ButtonDefaults.buttonColors(containerColor = Lumen.Text, contentColor = Lumen.OnLight),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { Text("Continue") }
}
