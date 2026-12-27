package jp.nippo.unko.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.compose.ui.unit.sp

@SuppressLint("BatteryLife") // 画面オフ中の継続記録がこのアプリの中心機能のため
@Composable
fun SetupScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val ready = rememberReadiness()

    // 一度拒否されるとダイアログが出なくなるため、その場合はアプリの設定画面を開く。
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.none { it }) openAppSettings(context)
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("記録の準備", Modifier.semantics { heading() }, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("画面を消しても記録を続けるための設定です。上から順に進めてください。")

        Step(
            "1. 位置情報", ready.location, "必須",
            "通った道を記録します。「正確な位置情報」をオンにして許可してください。", "許可する",
        ) {
            request.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
        Step(
            "2. 通知", ready.notification, "必須",
            "記録中であることと、記録が止まったことをお知らせします。", "許可する",
        ) {
            if (Build.VERSION.SDK_INT >= 33) request.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
        Step(
            "3. 電池の最適化を外す", ready.battery, "必須",
            "スリープ中に記録が止まるのを防ぎます。", "設定する",
        ) {
            open(context, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()))
        }
        Step(
            "4. 位置情報を「常に許可」", ready.background, "推奨",
            "端末が再起動しても、自動で記録を再開できます。記録するのは運行開始から運行終了までの間だけです。", "設定する",
            enabled = ready.location,
        ) {
            request.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
        }
        Text(
            "機種によっては、メーカー独自の省電力機能がアプリを止めることがあります。" +
                "記録が途切れる場合は、端末の設定でこのアプリの電池使用を「制限なし」にしてください。",
            style = MaterialTheme.typography.bodySmall,
        )
        if (ready.complete) {
            Button(onDone, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("準備完了", fontSize = 18.sp) }
        } else {
            OutlinedButton(onDone, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("あとで設定する", fontSize = 18.sp) }
        }
    }
}

@Composable
private fun Step(
    title: String, done: Boolean, level: String, text: String, action: String,
    enabled: Boolean = true, onClick: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                if (done) "✓ 設定済み" else "未設定($level)",
                color = if (done) StartGreen else MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold,
            )
            if (!done) {
                Text(text)
                Button(onClick, enabled = enabled) { Text(action) }
            }
        }
    }
}

private fun openAppSettings(context: Context) =
    open(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))

private fun open(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}
