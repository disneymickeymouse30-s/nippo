package jp.nippo.unko.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import jp.nippo.unko.Readiness
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

val StartGreen = Color(0xFF1B7F3B)
val FinishRed = Color(0xFFB3261E)
val RouteBlue = Color(0xFF0B5CAD)
val StopOrange = Color(0xFFC25700)

private val Light = lightColorScheme(
    primary = RouteBlue,
    background = Color(0xFFFCFCFD), surface = Color(0xFFFCFCFD), surfaceContainer = Color(0xFFF1F4F8),
    surfaceContainerHigh = Color(0xFFF1F4F8), surfaceContainerHighest = Color(0xFFECF0F5),
    secondaryContainer = Color(0xFFD3E4F8), onSecondaryContainer = Color(0xFF0A2A4A),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF9CCAFF),
    background = Color(0xFF111418), surface = Color(0xFF111418), surfaceContainer = Color(0xFF1D2126),
    surfaceContainerHigh = Color(0xFF1D2126), surfaceContainerHighest = Color(0xFF252A30),
    secondaryContainer = Color(0xFF1E4468), onSecondaryContainer = Color(0xFFD3E4F8),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)

@Composable
fun TopBar(title: String, onBack: () -> Unit, action: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onBack) { Text("‹ 戻る") }
        Text(
            title,
            Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        action()
    }
}

/** 1秒ごとに更新される現在時刻。 */
@Composable
fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    return now
}

/** 設定画面から戻るたびに読み直す。 */
@Composable
fun rememberReadiness(): Readiness {
    val context = LocalContext.current
    var r by remember { mutableStateOf(Readiness.of(context)) }
    LifecycleResumeEffect(Unit) {
        r = Readiness.of(context)
        onPauseOrDispose { }
    }
    return r
}

private fun format(pattern: String, ms: Long) =
    DateTimeFormatter.ofPattern(pattern, Locale.JAPAN).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))

fun date(ms: Long) = format("M月d日(E)", ms)
fun clock(ms: Long) = format("H:mm", ms)
fun fileStamp(ms: Long) = format("yyyyMMdd-HHmm", ms)
fun km(m: Double) = String.format(Locale.US, "%.1fkm", m / 1000)

fun duration(ms: Long): String {
    val min = ms / 60_000
    return if (min < 60) "${min}分" else "${min / 60}時間${min % 60}分"
}

fun stopwatch(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
}
