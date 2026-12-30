package jp.nippo.unko.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import jp.nippo.unko.Diagnostics
import jp.nippo.unko.LogLine
import jp.nippo.unko.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun LogScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lines by produceState<List<LogLine>?>(null) {
        while (true) {
            value = withContext(Dispatchers.IO) { context.app.db.logs() }
            delay(5_000)
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar("動作記録", onBack) {
            TextButton(onClick = { scope.launch { share(context) } }, enabled = !lines.isNullOrEmpty()) { Text("共有", fontSize = 16.sp) }
        }
        LazyColumn(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Caption(
                    "記録が途切れたときに原因を調べるためのものです。運行中だけ、この端末の中に14日分残します。" +
                        "場所がわかる情報は含みません。\n\n${Diagnostics.device(context)}",
                    Modifier.padding(bottom = 8.dp),
                )
            }
            if (lines?.isEmpty() == true) item { Text("まだ記録はありません", fontSize = 16.sp) }
            items(lines.orEmpty()) {
                Row {
                    Text(stamp(it.timeMs), Modifier.padding(end = 12.dp), style = figures(14.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(it.text, fontSize = 14.sp)
                }
            }
        }
    }
}

private suspend fun share(context: Context) {
    val file = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "export").apply { deleteRecursively(); mkdirs() }
        val body = context.app.db.logs().asReversed().joinToString("\n") { "${stamp(it.timeMs)} ${it.text}" }
        File(dir, "unko-log-${fileStamp(System.currentTimeMillis())}.txt").apply { writeText("${Diagnostics.device(context)}\n\n$body\n") }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "共有先を選ぶ"))
}
