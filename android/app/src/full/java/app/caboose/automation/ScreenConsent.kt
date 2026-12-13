package app.caboose.automation

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import app.caboose.data.Prefs
import app.caboose.ui.C
import app.caboose.ui.CabooseTheme
import app.caboose.ui.Field
import app.caboose.ui.Ic
import app.caboose.ui.IconBtn
import app.caboose.ui.Lamp
import app.caboose.ui.OutlineButton
import app.caboose.ui.Panel
import app.caboose.ui.PrimaryButton
import app.caboose.ui.Rule
import app.caboose.ui.ScreenBar
import app.caboose.ui.Segmented
import app.caboose.ui.Stencil
import app.caboose.ui.T
import app.caboose.ui.TextAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Settings, Screen control: the four steps until the service is on, then the allow-list. Only the user, in Android, can turn it on. */
class ScreenConsentActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val s by Prefs.get(this).flow.collectAsState()
            CabooseTheme(s.theme) { ScreenControl { finish() } }
        }
    }
}

private class Step(val title: String, val body: String)

private val steps = listOf(
    Step("Screen control, in plain words", "Caboose can use other apps for you by looking at the screen and tapping and typing. It is slower than apps that offer a direct link, and it can make mistakes. A ten-step task takes about 1 to 2 minutes."),
    Step("What it can see", "While it works, it can read text and buttons on the screen of an app you allow. That text is sent to your gateway as part of the task. It does not read password fields. It does not watch apps you have not allowed."),
    Step("What it will not do", "It never submits, buys, posts or sends without your OK, unless you choose Always for an app or turn on auto mode. It never opens Settings, password or banking apps, or Caboose itself. It stops when you tap Stop."),
    Step("Turn it on in Android", "Android asks you to switch this on yourself. On Android 13 and later, open Caboose in App info, tap the menu, and choose Allow restricted settings first. Then open Accessibility, choose Caboose, and switch it on."),
)

@Composable
private fun ScreenControl(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { ScreenStore.get(ctx) }
    val data by store.data.collectAsState()
    val on = ScreenHub.live.collectAsState().value != null
    var receipt by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar("Screen control", leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp).navigationBarsPadding().imePadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (!data.consented) Onboarding(on) { store.update { it.copy(consented = true) }; receipt = true }
            else {
                State(on, receipt)
                Apps(store, data)
            }
        }
    }
}

@Composable
private fun Onboarding(on: Boolean, done: () -> Unit) {
    val ctx = LocalContext.current
    var at by rememberSaveable { mutableIntStateOf(0) }
    val s = steps[at]
    Stencil("Step ${at + 1} of ${steps.size}")
    Text(s.title, style = T.bold, color = C.text)
    Text(s.body, style = T.body, color = C.text)
    if (at == 0) Honesty()
    if (at < steps.lastIndex) PrimaryButton("Next", Modifier.fillMaxWidth()) { at++ }
    else {
        OutlineButton("Open App info", Modifier.fillMaxWidth()) { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }
        OutlineButton("Open Accessibility settings", Modifier.fillMaxWidth()) { accessibility(ctx) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(if (on) C.green else C.amber); Text(if (on) "On in Android" else "Off in Android", style = T.monoB, color = C.text) }
        PrimaryButton("Finish", Modifier.fillMaxWidth(), enabled = on, onClick = done)
    }
    if (at > 0) TextAction("Back", C.text2) { at-- }
}

private fun accessibility(ctx: Context) = ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

@Composable
private fun Honesty() = Panel {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Android does not let Caboose control Chrome or Firefox directly.", style = T.bold, color = C.text)
        Text("There is no connection for it. Here is what Caboose does instead.", style = T.small, color = C.text2)
        Text("1. For most web tasks it uses its own browser. That is faster and shows exactly what it does.", style = T.small, color = C.text2)
        Text("2. If you need your own Chrome or Firefox, for your open tabs or your sign-ins there, it can use screen control: it looks at the screen and taps and types like a person would. This is slower and can miss.", style = T.small, color = C.text2)
        Text("3. Your Chrome and Firefox sign-ins and cookies are not shared with Caboose's browser.", style = T.small, color = C.text2)
    }
}

@Composable
private fun State(on: Boolean, receipt: Boolean) {
    val ctx = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Lamp(if (on) C.green else C.accent)
        Text(if (on) (if (receipt) "Screen control is on. Add the apps Caboose may use." else "Screen control is on") else "Screen control is off in Android. Turn it on to continue.", style = T.body, color = C.text, modifier = Modifier.weight(1f))
    }
    if (on) Text("A chat that started while it was off does not have it. Start a new chat to use it.", style = T.small, color = C.text3)
    OutlineButton("Open Accessibility settings", Modifier.fillMaxWidth()) { accessibility(ctx) }
}

@Composable
private fun Apps(store: ScreenStore, data: ScreenData) {
    var open by remember { mutableStateOf<String?>(null) }
    var gone by remember { mutableStateOf<AppRule?>(null) }
    var picking by remember { mutableStateOf(false) }
    Stencil("Apps Caboose may use")
    Text("Nothing runs in an app until you add it, or allow it when a task asks.", style = T.small, color = C.text2)
    data.apps.forEach { a ->
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { open = if (open == a.pkg) null else a.pkg }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppIcon(a.pkg)
            Column(Modifier.weight(1f)) {
                Text(a.label, style = T.bold, color = C.text)
                if (ScreenPolicy.isBrowser(a.pkg)) Text("Slower than Caboose's browser. Your sign-ins there stay there.", style = T.small, color = C.text3)
                if (a.trusted) Text("Submits, buys, posts and sends without asking.", style = T.small, color = C.amberText)
            }
            Stencil(a.mode.label, color = when (a.mode) { AppMode.Ask -> C.amberText; AppMode.Allowed -> C.green; AppMode.Off -> C.text3 })
        }
        if (open == a.pkg) {
            Segmented(AppMode.entries.map { it.label }, a.mode.label) { l -> store.update { d -> ScreenRules.mode(d, a.pkg, AppMode.entries.first { it.label == l }) } }
            Text(when (a.mode) {
                AppMode.Ask -> "Every task asks before it uses this app."
                AppMode.Allowed -> "Tasks start without asking. Submit, buy, post, send and delete still ask."
                AppMode.Off -> "Caboose behaves as if this app were not there."
            }, style = T.small, color = C.text2)
            if (a.trusted) OutlineButton("Ask before sending again", Modifier.fillMaxWidth()) { store.update { ScreenRules.trust(it, a.pkg, false) } }
            OutlineButton("Remove ${a.label}", Modifier.fillMaxWidth()) { gone = a; open = null; store.update { ScreenRules.remove(it, a.pkg) } }
        }
        Rule()
    }
    gone?.let { g ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Removed ${g.label}.", style = T.small, color = C.text2, modifier = Modifier.weight(1f))
            TextAction("Undo") { store.update { ScreenRules.put(it, g) }; gone = null }
        }
    }
    if (picking) Picker(data) { pkg, label -> picking = false; gone = null; if (pkg != null) store.update { ScreenRules.add(it, pkg, label) } }
    else OutlineButton("Add an app", Modifier.fillMaxWidth()) { picking = true }
    Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Stencil("Never available")
            Text("Settings, Caboose, password managers, banking and wallet apps, the Play Store payment screens.", style = T.small, color = C.text2)
            Text("Banking apps are found by name, so a bank with an unusual name may appear in the list. Do not add it.", style = T.small, color = C.text3)
        }
    }
    Honesty()
}

@Composable
private fun Picker(data: ScreenData, pick: (String?, String) -> Unit) {
    val ctx = LocalContext.current
    var q by remember { mutableStateOf("") }
    var all by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffect(Unit) { all = withContext(Dispatchers.IO) { ServiceDevice.installed(ctx).filterNot { ScreenPolicy.blocked(it.first, it.second, ctx.packageName) } } }
    Field(q, "Find an app") { q = it }
    all.filter { (p, l) -> data.apps.none { it.pkg == p } && l.contains(q.trim(), true) }.take(if (q.isBlank()) 200 else 40).forEach { (p, l) ->
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { pick(p, l) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppIcon(p); Text(l, style = T.body, color = C.text, modifier = Modifier.weight(1f))
        }
    }
    TextAction("Cancel", C.text2) { pick(null, "") }
}

@Composable
private fun AppIcon(pkg: String) {
    val ctx = LocalContext.current
    val bmp = remember(pkg) { runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull() }
    if (bmp != null) Image(bmp, null, Modifier.size(36.dp)) else Spacer(Modifier.size(36.dp))
}
