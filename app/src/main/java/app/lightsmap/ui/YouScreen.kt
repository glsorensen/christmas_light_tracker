package app.lightsmap.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lightsmap.AppState
import app.lightsmap.Auth
import app.lightsmap.BuildConfig
import app.lightsmap.Cloud
import app.lightsmap.Db
import app.lightsmap.Exporter
import app.lightsmap.Geo
import app.lightsmap.Share
import app.lightsmap.Sync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun YouScreen(bottomInset: Dp) {
    val context = LocalContext.current
    val lib = rememberLibrary()
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomInset + 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("You", fontSize = 32.sp, fontWeight = FontWeight.Black)

        if (!mapsConfigured) {
            Card("Map not set up") {
                Text("This build has no Google Maps key. Add the MAPS_API_KEY secret in GitHub and rebuild.", color = Muted)
            }
        }

        CloudCard()

        val user by Auth.user.collectAsState()
        if (Share.available && user != null) ShareCard()

        if (lib != null && lib.seasons.isNotEmpty()) {
            Card("Seasons") {
                lib.seasons.forEach { s ->
                    val t = lib.totals(s)
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text("$s", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("${t.drives} drives · ${Geo.miles(t.metres)} mi · ${t.lights} lights · ${t.stars} ⭐", color = Muted)
                    }
                }
            }
        }

        Card("Export") {
            Text("GeoJSON (tags + routes) and a CSV with Google Maps links.", color = Muted, fontSize = 14.sp)
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = { context.startActivity(Exporter.shareIntent(context)) }, modifier = Modifier.fillMaxWidth()) {
                Text("Export everything")
            }
        }

        Text("Lights Map ${BuildConfig.VERSION_NAME}", color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun CloudCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val user by Auth.user.collectAsState()
    val status by Sync.status.collectAsState()
    val version by AppState.version.collectAsState()
    var pending by remember { mutableIntStateOf(0) }
    LaunchedEffect(version, status) { pending = withContext(Dispatchers.IO) { Db.get(context).pendingCount() } }

    Card("Cloud backup") {
        when {
            !Cloud.configured -> Text(
                "Not set up in this build. Add SUPABASE_URL and SUPABASE_ANON_KEY secrets in GitHub and rebuild. " +
                    "Everything is still saved on this phone.",
                color = Muted,
            )
            user == null -> SignInForm()
            else -> {
                Text(user!!.email, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                val line = when {
                    status.running -> "Syncing…"
                    status.error != null -> "Sync problem: ${status.error}"
                    pending > 0 -> "$pending changes waiting to upload"
                    status.lastSync > 0 -> "All backed up · last sync ${ago(status.lastSync)}"
                    else -> "Not synced yet"
                }
                Text(line, color = if (status.error != null) TagRed else Muted, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { Sync.schedule(context, now = true) }, enabled = !status.running) { Text("Sync now") }
                    TextButton(onClick = { Auth.signOut(context) }) { Text("Sign out", color = Muted) }
                }
            }
        }
    }
}

@Composable
private fun ShareCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    fun io(block: () -> String?) {
        loading = true; error = null
        scope.launch {
            try {
                token = withContext(Dispatchers.IO) { block() }
            } catch (e: Exception) {
                error = Cloud.message(e)
            }
            loading = false
        }
    }
    LaunchedEffect(Unit) { io { Share.current(context) } }

    Card("Share your map") {
        Text(
            "A secret link to a web map of the houses you've tagged, with ⭐ must-sees highlighted. " +
                "Your routes and times stay private. Anyone with the link can view it; no app needed.",
            color = Muted, fontSize = 14.sp,
        )
        Spacer(Modifier.height(12.dp))
        error?.let { Text(it, color = TagRed, fontSize = 14.sp); Spacer(Modifier.height(8.dp)) }
        val t = token
        when {
            loading -> Text("…", color = Muted)
            t == null -> Button(
                onClick = { io { Share.create(context) } },
                colors = ButtonDefaults.buttonColors(containerColor = Orange),
            ) { Text("Create share link") }
            else -> {
                Text(Share.link(t), fontSize = 13.sp, color = Gold)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "Christmas lights worth seeing 🎄 ${Share.link(t)}")
                            }
                            context.startActivity(Intent.createChooser(send, "Share map"))
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Orange),
                    ) { Text("Share link") }
                    TextButton(onClick = { io { Share.revoke(context); null } }) { Text("Stop sharing", color = Muted) }
                }
            }
        }
    }
}

@Composable
private fun SignInForm() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun go(create: Boolean) {
        busy = true; message = null
        scope.launch {
            message = withContext(Dispatchers.IO) {
                try {
                    if (create) {
                        if (Auth.signUp(context, email.trim(), password)) null
                        else "Check your email to confirm the account, then sign in."
                    } else {
                        Auth.signIn(context, email.trim(), password); null
                    }
                } catch (e: Exception) {
                    Cloud.message(e)
                }
            }
            busy = false
            if (Auth.user.value != null) Sync.schedule(context)
        }
    }

    Text("Sign in to back up your tags and routes and restore them on a new phone.", color = Muted, fontSize = 14.sp)
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(
        email, { email = it }, Modifier.fillMaxWidth(), label = { Text("Email") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    message?.let { Spacer(Modifier.height(8.dp)); Text(it, color = Gold, fontSize = 14.sp) }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            onClick = { go(create = false) },
            enabled = !busy && email.isNotBlank() && password.length >= 6,
            colors = ButtonDefaults.buttonColors(containerColor = Orange),
        ) { Text("Sign in") }
        OutlinedButton(onClick = { go(create = true) }, enabled = !busy && email.isNotBlank() && password.length >= 6) {
            Text("Create account")
        }
    }
}

@Composable
private fun Card(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(CardBg, RoundedCornerShape(20.dp)).padding(18.dp),
    ) {
        Text(title, fontSize = 13.sp, color = Muted, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

private fun ago(ts: Long): String {
    val mins = (System.currentTimeMillis() - ts) / 60_000
    return when {
        mins < 1 -> "just now"
        mins < 60 -> "$mins min ago"
        mins < 60 * 24 -> "${mins / 60} h ago"
        else -> "${mins / (60 * 24)} d ago"
    }
}
