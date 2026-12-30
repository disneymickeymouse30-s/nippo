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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import jp.nippo.unko.R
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
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
    ) {
        Text("記録の準備", Modifier.padding(top = 20.dp).semantics { heading() }, fontSize = 28.sp, fontWeight = FontWeight.Light)
        Caption("画面を消しても記録を続けるための設定です。上から順に進めてください。", Modifier.padding(top = 6.dp, bottom = 12.dp))

        Step(
            1, "位置情報", ready.location, "必須",
            "通った道を記録します。「正確な位置情報」をオンにして許可してください。", "許可する",
        ) {
            request.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
        Step(
            2, "通知", ready.notification, "必須",
            "記録中であることと、記録が止まったことをお知らせします。", "許可する",
        ) {
            if (Build.VERSION.SDK_INT >= 33) request.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
        Step(
            3, "電池の最適化を外す", ready.battery, "必須",
            "スリープ中に記録が止まるのを防ぎます。", "設定する",
        ) {
            open(context, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()))
        }
        Step(
            4, "位置情報を「常に許可」", ready.background, "推奨",
            "端末が再起動しても、自動で記録を再開できます。記録するのは運行開始から運行終了までの間だけです。", "設定する",
            enabled = ready.location,
        ) {
            request.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
        }
        Column(Modifier.padding(vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("メーカー独自の省電力機能", fontSize = 18.sp, fontWeight = FontWeight.Medium)
            Caption(
                "上の設定が済んでいても、機種によっては画面を消したあとにアプリを強制停止することがあります。" +
                    "止められると、アプリを開くまで記録できません。次の設定も確かめてください(名前は機種で異なります)。",
            )
            Caption(makerSteps(Build.MANUFACTURER))
            OutlinedButton({ openAppSettings(context) }, shape = RoundedCornerShape(10.dp)) { Text("このアプリの設定を開く") }
        }
        if (ready.complete) {
            Button(onDone, Modifier.fillMaxWidth().heightIn(min = 60.dp), shape = RoundedCornerShape(14.dp)) { Text("準備完了", fontSize = 18.sp) }
        } else {
            OutlinedButton(onDone, Modifier.fillMaxWidth().heightIn(min = 60.dp), shape = RoundedCornerShape(14.dp)) { Text("あとで設定する", fontSize = 18.sp) }
        }
    }
}

internal fun makerSteps(maker: String): String {
    val common = "・電池の使用を「制限なし」にする\n・「自動起動」や「バックグラウンドでの実行」があれば許可する"
    return if (maker.lowercase() in listOf("nubia", "zte")) {
        "$common\n・端末の「設定」→「バッテリー」→「アプリの最適化」で、このアプリを手動の管理に変え、制限をすべて外す"
    } else {
        "$common\n・「スリープ中のアプリ」などの一覧があれば、このアプリを外す"
    }
}

@Composable
private fun Step(
    number: Int, title: String, done: Boolean, level: String, text: String, action: String,
    enabled: Boolean = true, onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
        Box(
            Modifier.size(32.dp).background(if (done) scheme.primary else Color.Transparent, CircleShape)
                .border(1.dp, if (done) scheme.primary else scheme.outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (done) Icon(painterResource(R.drawable.ic_check), null, tint = scheme.onPrimary) else Text("$number")
        }
        Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Medium)
                Text(
                    if (done) "設定済み" else level, fontSize = 14.sp,
                    color = if (done) scheme.primary else if (level == "必須") scheme.error else scheme.onSurfaceVariant,
                )
            }
            if (!done) {
                Caption(text)
                Button(onClick, enabled = enabled, shape = RoundedCornerShape(10.dp)) { Text(action) }
            }
        }
    }
    HorizontalDivider(color = scheme.outlineVariant)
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
