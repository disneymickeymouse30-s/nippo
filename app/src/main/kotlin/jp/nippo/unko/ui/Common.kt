package jp.nippo.unko.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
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

// 墨色を基調に、primary=走行、tertiary=停車、error=終了と注意 の3色だけを使う。情報は白い角丸のカードにまとめる。
private val Light = lightColorScheme(
    primary = Color(0xFF1B625E), onPrimary = Color.White,
    primaryContainer = Color(0xFFE1EFED), onPrimaryContainer = Color(0xFF0F4744),
    tertiary = Color(0xFF8C5D17), onTertiary = Color.White,
    error = Color(0xFF9C4439), onError = Color.White,
    errorContainer = Color(0xFFF6E5E2), onErrorContainer = Color(0xFF5C241E),
    background = Color(0xFFF0F2F4), onBackground = Color(0xFF16232B),
    surface = Color(0xFFF0F2F4), onSurface = Color(0xFF16232B), onSurfaceVariant = Color(0xFF5A676F),
    surfaceContainerLow = Color.White, surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFE8EBED),
    secondaryContainer = Color(0xFF16232B), onSecondaryContainer = Color.White,
    outline = Color(0xFFB2BCC1), outlineVariant = Color(0xFFE3E7E9),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF8ACBC2), onPrimary = Color(0xFF062B28),
    primaryContainer = Color(0xFF173B39), onPrimaryContainer = Color(0xFFBFE9E3),
    tertiary = Color(0xFFE2B677), onTertiary = Color(0xFF33210A),
    error = Color(0xFFE39C91), onError = Color(0xFF3A120D),
    errorContainer = Color(0xFF43251F), onErrorContainer = Color(0xFFF4D6D1),
    background = Color(0xFF0D1417), onBackground = Color(0xFFE5EAEC),
    surface = Color(0xFF0D1417), onSurface = Color(0xFFE5EAEC), onSurfaceVariant = Color(0xFF9EABB2),
    surfaceContainerLow = Color(0xFF172025), surfaceContainer = Color(0xFF172025),
    surfaceContainerHigh = Color(0xFF1C262C), surfaceContainerHighest = Color(0xFF243036),
    secondaryContainer = Color(0xFFE5EAEC), onSecondaryContainer = Color(0xFF0D1417),
    outline = Color(0xFF47555D), outlineVariant = Color(0xFF263238),
)

/** 状態を大きく出すパネルの色。濃紺から青緑。 */
private val HeroLight = listOf(Color(0xFF131F28), Color(0xFF1E4E50))
private val HeroDark = listOf(Color(0xFF18272F), Color(0xFF1D4A4B))

/** パネルの上で使う色。 */
val HeroTeal = Color(0xFF7CD6C8)
val HeroAmber = Color(0xFFF2C27D)
val HeroRed = Color(0xFFFF9E90)
val HeroMuted = Color(0xFFB4C4CA)

val CardShape = RoundedCornerShape(18.dp)
val ButtonShape = RoundedCornerShape(18.dp)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    // ダイアログの見出しが1文字だけ次の行に落ちないよう、標準より小さくする。
    val type = Typography().run { copy(headlineSmall = headlineSmall.copy(fontSize = 20.sp, lineHeight = 28.sp)) }
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = type, content = content)
}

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

/** 白い角丸のカード。 */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier.fillMaxWidth(), CardShape, MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 1.dp) {
        Column(Modifier.padding(padding), content = content)
    }
}

/** 濃紺から青緑のパネル。アプリのアイコンと同じ「道と2つの地点」を薄く描く。中の文字は白。 */
@Composable
fun HeroPanel(
    modifier: Modifier = Modifier,
    arrangement: Arrangement.Vertical = Arrangement.Top,
    routeFrom: Float = 0.93f, // 飾りの道の下端。下に数字があるパネルでは上に寄せる
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = if (isSystemInDarkTheme()) HeroDark else HeroLight
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Column(
            modifier.clip(RoundedCornerShape(28.dp)).background(Brush.linearGradient(colors)).drawBehind { drawRoute(routeFrom) }.padding(24.dp),
            verticalArrangement = arrangement, content = content,
        )
    }
}

private fun DrawScope.drawRoute(bottom: Float) {
    val top = 0.1f
    fun at(x: Float, up: Float) = Offset(size.width * x, size.height * (bottom - (bottom - top) * up))
    val from = at(0.66f, 0f)
    val to = at(0.9f, 1f)
    val c1 = at(0.62f, 0.4f)
    val c2 = at(0.99f, 0.55f)
    val path = Path().apply {
        moveTo(from.x, from.y)
        cubicTo(c1.x, c1.y, c2.x, c2.y, to.x, to.y)
    }
    val dashes = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 8.dp.toPx()))
    drawPath(path, Color.White.copy(alpha = 0.22f), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = dashes))
    drawCircle(HeroTeal.copy(alpha = 0.6f), 5.dp.toPx(), from)
    drawCircle(HeroAmber.copy(alpha = 0.7f), 5.dp.toPx(), to)
    drawCircle(Color.White.copy(alpha = 0.14f), 10.dp.toPx(), to, style = Stroke(1.5.dp.toPx()))
}

/** アイコンの付いた、小さな丸いボタン。 */
@Composable
fun PillButton(
    label: String,
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primaryContainer,
    content: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    onClick: () -> Unit,
) {
    Surface(onClick, modifier, shape = CircleShape, color = color, contentColor = content) {
        Row(Modifier.heightIn(min = 38.dp).padding(start = 11.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), null, Modifier.size(16.dp))
            Text(label, Modifier.padding(start = 5.dp), fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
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
