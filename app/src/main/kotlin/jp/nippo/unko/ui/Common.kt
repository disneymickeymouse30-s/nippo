package jp.nippo.unko.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import jp.nippo.unko.R
import jp.nippo.unko.Readiness
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 地図の上に描く色。経路は、地図の高速道路の緑と紛れない濃紺。地点は画面の開始・停車・終了と同じ系統。 */
val RouteColor = Color(0xFF1B2E6E)
val StartColor = Color(0xFF17605D)
val StopColor = Color(0xFFB0762A)
val EndColor = Color(0xFF93423A)

// 墨色を基調に、primary=走行、tertiary=停車、error=終了と注意 の3色だけを使う。
private val Light = lightColorScheme(
    primary = Color(0xFF1D5F5C), onPrimary = Color.White,
    tertiary = Color(0xFF86591A), onTertiary = Color.White,
    error = Color(0xFF93423A), onError = Color.White,
    errorContainer = Color(0xFFF1E3E0), onErrorContainer = Color(0xFF5C241E),
    background = Color(0xFFF5F6F6), onBackground = Color(0xFF1C2B33),
    surface = Color(0xFFF5F6F6), onSurface = Color(0xFF1C2B33), onSurfaceVariant = Color(0xFF5B6870),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFE9ECED),
    secondaryContainer = Color(0xFF1C2B33), onSecondaryContainer = Color.White,
    outline = Color(0xFFB4BDC1), outlineVariant = Color(0xFFDCE1E3),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF86BFB8), onPrimary = Color(0xFF0B2B29),
    tertiary = Color(0xFFDDB273), onTertiary = Color(0xFF33210A),
    error = Color(0xFFD9958B), onError = Color(0xFF3A120D),
    errorContainer = Color(0xFF402520), onErrorContainer = Color(0xFFF2D5D0),
    background = Color(0xFF12191D), onBackground = Color(0xFFE3E8EA),
    surface = Color(0xFF12191D), onSurface = Color(0xFFE3E8EA), onSurfaceVariant = Color(0xFF9BA8AF),
    surfaceContainer = Color(0xFF1B2429), surfaceContainerHigh = Color(0xFF1F292F), surfaceContainerHighest = Color(0xFF263138),
    secondaryContainer = Color(0xFFE3E8EA), onSecondaryContainer = Color(0xFF12191D),
    outline = Color(0xFF4A5860), outlineVariant = Color(0xFF2A353B),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)

/** 桁がそろう数字。時刻と集計に使う。 */
fun figures(size: TextUnit, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontSize = size, fontWeight = weight, fontFeatureSettings = "tnum", lineHeight = size * 1.35f)

@Composable
fun TopBar(title: String, onBack: () -> Unit, action: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), "戻る") }
        Text(
            title,
            Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() },
            fontSize = 20.sp, fontWeight = FontWeight.Medium,
        )
        action()
    }
}

/** 補助的な見出しと単位。 */
@Composable
fun Caption(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)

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
fun day(ms: Long) = format("d", ms)
fun weekday(ms: Long) = format("E", ms)
fun clock(ms: Long) = format("H:mm", ms)
fun stamp(ms: Long) = format("M/d H:mm:ss", ms)
fun stampMinute(ms: Long) = format("yyyy/M/d H:mm", ms)
fun fullDate(d: LocalDate): String = DateTimeFormatter.ofPattern("yyyy年M月d日(E)", Locale.JAPAN).format(d)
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
