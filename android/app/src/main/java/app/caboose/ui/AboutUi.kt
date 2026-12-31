package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.speech.EarCan
import app.caboose.speech.PhoneEar
import app.caboose.BuildConfig
import app.caboose.agent.Telemetry
import app.caboose.agent.TurnStats
import app.caboose.computer.ComputerSwitch
import app.caboose.forms.FormSay
import app.caboose.scan.ScanWords

/** The last answer in figures, for someone looking into speed or cost. The only place that counts in tokens. */
internal fun diagnostics(t: TurnStats): List<Pair<String, String>> = listOf(
    "Model" to t.model,
    "Read" to "${t.prompt} tokens" + if (t.room > 0) ", ${t.prompt * 100L / t.room}% of what fits" else "",
    "Read before" to "${if (t.prompt > 0) t.cached * 100 / t.prompt else 0}%",
    "Tools offered" to "${t.tools}, ${t.tier.name.lowercase()} set, picked by ${t.plan}",
)

/** The address of `site/privacy/index.html`. Google Play wants the policy linked in the app too. */
internal const val PRIVACY_URL = "https://caboose.roundhouse.is/privacy/"

/** Settings, About: the version, what the server offers, and the figures of the last answer. */
@Composable
fun AboutSection(caps: CapsReport) {
    val ctx = LocalContext.current
    Text("Caboose ${BuildConfig.VERSION_NAME}", style = T.bold, color = C.text)
    Text("Chats, About me and files are stored on this phone only.", style = T.small, color = C.text2)
    TextAction("Privacy policy") { browse(ctx, PRIVACY_URL) }
    Section("Your server", modifier = Modifier.padding(top = 14.dp))
    caps.lines().forEach { Text(it, style = T.small, color = C.text2) }
    val last by Telemetry.last.collectAsStateWithLifecycle()
    if (PhoneEar.can != EarCan.No) {
        Section("Listening on this phone", modifier = Modifier.padding(top = 14.dp))
        Text("Parakeet TDT 0.6B v3 by NVIDIA, CC BY 4.0, in the smaller int8 files of the sherpa-onnx project. It runs on sherpa-onnx, Apache 2.0, with ONNX Runtime, MIT.", style = T.small, color = C.text2)
        TextAction("Parakeet licence") { browse(ctx, "https://creativecommons.org/licenses/by/4.0/") }
        TextAction("sherpa-onnx licence") { browse(ctx, "https://github.com/k2-fsa/sherpa-onnx/blob/v2.0.4/LICENSE") }
        TextAction("ONNX Runtime licence") { browse(ctx, "https://github.com/microsoft/onnxruntime/blob/main/LICENSE") }
    }
    Section("Reading bills on this phone", modifier = Modifier.padding(top = 14.dp))
    Text("Printed words are read by Tesseract, Apache 2.0, which uses Leptonica, BSD. Codes are read and drawn by ZXing, Apache 2.0.", style = T.small, color = C.text2)
    TextAction("Tesseract licence") { browse(ctx, "https://github.com/tesseract-ocr/tesseract/blob/main/LICENSE") }
    TextAction("Leptonica licence") { browse(ctx, "http://www.leptonica.org/about-the-license.html") }
    TextAction("ZXing licence") { browse(ctx, "https://github.com/zxing/zxing/blob/master/LICENSE") }
    if (ComputerSwitch.on) LineCredits()
    Section(ScanWords.ABOUT_SECTION, modifier = Modifier.padding(top = 14.dp))
    Text(ScanWords.ABOUT_BODY, style = T.small, color = C.text2)
    TextAction(ScanWords.TERMS_LABEL) { browse(ctx, ScanWords.TERMS_URL) }
    Section(FormSay.ON_DEVICE_ABOUT_SECTION, modifier = Modifier.padding(top = 14.dp))
    Text(FormSay.ON_DEVICE_ABOUT_BODY, style = T.small, color = C.text2)
    TextAction(FormSay.ON_DEVICE_TERMS_LABEL) { browse(ctx, ScanWords.TERMS_URL) }
    Section("The last answer, in figures", modifier = Modifier.padding(top = 14.dp))
    last?.let { t ->
        diagnostics(t).forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(k, style = T.small, color = C.text2, modifier = Modifier.weight(0.4f))
                Text(v, style = T.mono, color = C.text, modifier = Modifier.weight(0.6f))
            }
        }
    } ?: Text("Nothing sent since the app was opened.", style = T.small, color = C.text2)
}
