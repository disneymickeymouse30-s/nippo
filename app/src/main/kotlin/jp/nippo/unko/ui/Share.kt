package jp.nippo.unko.ui

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import jp.nippo.unko.Sheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 書き出すファイルの置き場所。前回のものは消す。 */
fun exportFile(context: Context, name: String) =
    File(File(context.cacheDir, "export").apply { deleteRecursively(); mkdirs() }, name)

private fun uriOf(context: Context, file: File) = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

fun sendFile(context: Context, file: File, mime: String, title: String) {
    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uriOf(context, file))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, title))
}

fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

private const val PDF = "application/pdf"

private fun openPdf(context: Context, file: File) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uriOf(context, file), PDF).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    } catch (_: ActivityNotFoundException) {
        toast(context, "PDFを開けるアプリがありません")
    }
}

private fun savePdf(context: Context, file: File) {
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
        put(MediaStore.MediaColumns.MIME_TYPE, PDF)
    }
    val resolver = context.contentResolver
    val saved = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ?.let { resolver.openOutputStream(it) }?.use { file.inputStream().use { f -> f.copyTo(it) } } != null
    toast(context, if (saved) "「ダウンロード」に保存しました" else "保存できませんでした")
}

/** PDFを作り、できたら使い道を選んでもらう。 */
@Composable
fun PdfDialog(name: String, make: suspend () -> Sheet, onClose: () -> Unit) {
    val context = LocalContext.current
    val file by produceState<File?>(null) {
        value = withContext(Dispatchers.IO) { exportFile(context, "$name.pdf").apply { make().writePdf(this) } }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(name) },
        text = {
            val pdf = file
            if (pdf == null) {
                Text("PDFを作成しています")
            } else {
                Column {
                    Choice("開く") { openPdf(context, pdf) }
                    Choice("送る") { sendFile(context, pdf, PDF, "送り先を選ぶ") }
                    Choice("この端末に保存") { savePdf(context, pdf) }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("閉じる") } },
    )
}

@Composable
private fun Choice(label: String, onClick: () -> Unit) =
    TextButton(onClick, Modifier.fillMaxWidth()) { Text(label, Modifier.fillMaxWidth(), fontSize = 18.sp, textAlign = TextAlign.Start) }
