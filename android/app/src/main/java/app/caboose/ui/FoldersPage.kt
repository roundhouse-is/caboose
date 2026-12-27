package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** All folders, in the order that matters: those that need the person, those with new mail, the rest open, then closed. */
@Composable
fun FoldersPage(onBack: () -> Unit) {
    val snack = remember { SnackbarHostState() }
    Box(Modifier.fillMaxSize().background(C.bg)) {
        Column(Modifier.fillMaxSize()) {
            ScreenBar("Folders", calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) }) {
                TextAction("New folder", C.text) { newFolder() }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 24.dp)) {
                FolderShelf(home = false, snack = snack)
            }
        }
        PassingMessage(snack, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
    }
}
