package app.caboose.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/**
 * The dialog of the app. Large text makes a question taller than a small phone, and the one of Material cuts what does not fit. Here the
 * title and the text scroll together above the buttons, so [text] has no scrolling of its own.
 */
@Composable
fun AlertDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier, dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null, containerColor: Color = C.surface) =
    androidx.compose.material3.AlertDialog(onDismissRequest, confirmButton, modifier, dismissButton, containerColor = containerColor, titleContentColor = C.text, textContentColor = C.text,
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(androidx.compose.ui.unit.Dp(12f))) { title?.invoke(); text?.invoke() } })
