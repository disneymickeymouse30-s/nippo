package jp.nippo.unko.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp

/** 名前を1つ入力してもらう。前後の空白は除き、空のままでは確定できない。 */
@Composable
fun NameDialog(
    title: String,
    initial: String,
    hint: String,
    action: String,
    onClose: () -> Unit,
    extra: @Composable ColumnScope.() -> Unit = {},
    onSave: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    val name = text.trim()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(text, { text = it.replace('\n', ' ').take(30) }, placeholder = { Text(hint) }, singleLine = true)
                extra()
            }
        },
        confirmButton = { TextButton({ onSave(name) }, enabled = name.isNotEmpty()) { Text(action) } },
        dismissButton = { TextButton(onClose) { Text("やめる") } },
    )
}
