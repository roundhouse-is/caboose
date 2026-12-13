package app.caboose.automation

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.caboose.ui.C
import app.caboose.ui.CabooseTheme
import app.caboose.ui.Lamp
import app.caboose.ui.OutlineButton
import app.caboose.ui.Stencil
import app.caboose.ui.T

/** The full flavor carries the screen lane scaffold. It is off: this only explains and opens Android's own switch. */
object ScreenLane {
    const val available = true

    @Composable
    fun SettingsRow() {
        val ctx = LocalContext.current
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { ctx.startActivity(Intent(ctx, ScreenConsentActivity::class.java)) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(C.text3)
            Text("Screen control", style = T.bold, color = C.text, modifier = Modifier.weight(1f))
            Stencil("Off")
        }
    }
}

/** Plain-words consent for the screen lane. Nothing here turns anything on: Android asks the user to do that. */
class ScreenConsentActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CabooseTheme("system") {
                Column(Modifier.fillMaxSize().background(C.bg).systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Stencil("Screen control", color = C.text)
                    Text("Caboose can use other apps for you by looking at the screen and tapping and typing. It is slower than apps that offer a direct link, and it can make mistakes.", style = T.body, color = C.text)
                    Text("While it works, it can read text and buttons on the screen of an app you allow. It does not read password fields. It does not watch apps you have not allowed.", style = T.body, color = C.text)
                    Text("It never submits, buys, posts or sends without your OK, and it stops when you tap Stop.", style = T.body, color = C.text)
                    Text("Android does not let Caboose control Chrome or Firefox directly. For most web tasks Caboose uses its own browser. Your sign-ins in Chrome and Firefox are not shared with it.", style = T.body, color = C.text)
                    Text("This version only declares the service. It is off and does nothing yet. On Android 13 and later, open Caboose in App info, tap the menu and choose Allow restricted settings before you can switch it on.", style = T.small, color = C.text2)
                    OutlineButton("Open Accessibility settings", Modifier.fillMaxWidth()) { open(this@ScreenConsentActivity) }
                }
            }
        }
    }

    private fun open(ctx: Context) { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
}
