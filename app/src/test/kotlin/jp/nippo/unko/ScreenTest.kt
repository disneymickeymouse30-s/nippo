package jp.nippo.unko

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import jp.nippo.unko.ui.AppTheme
import jp.nippo.unko.ui.HistoryScreen
import jp.nippo.unko.ui.HomeScreen
import jp.nippo.unko.ui.SettingsScreen
import jp.nippo.unko.ui.SetupScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = ApplicationProvider.getApplicationContext<App>()

    private fun shot(name: String) {
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        val view = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(bitmap)) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `待機中は開始だけ押せる`() {
        rule.mainClock.autoAdvance = false
        rule.setContent { AppTheme { androidx.compose.material3.Surface { HomeScreen({}, {}, {}) } } }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("運行開始").assertIsEnabled()
        rule.onNodeWithText("運行終了").assertIsNotEnabled()
        shot("home")
    }

    @Test fun `電池の設定が未完了なら、開始の前に確かめる`() {
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
        context.prefs.forceStoppedAt = 1_798_329_600_000
        rule.mainClock.autoAdvance = false
        rule.setContent { AppTheme { androidx.compose.material3.Surface { HomeScreen({}, {}, {}) } } }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("強制停止されました", substring = true).assertExists()
        shot("home-stopped")
        rule.onNodeWithText("運行開始").performClick()
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("電池の設定が済んでいません").assertExists()
        assert(shadowOf(context as android.app.Application).nextStartedService == null)
    }

    @Test fun `準備画面`() {
        rule.setContent { AppTheme { androidx.compose.material3.Surface { SetupScreen {} } } }
        rule.onNodeWithText("位置情報").assertExists()
        shot("setup")
    }

    @Test fun `設定を選ぶと保存される`() {
        rule.setContent { AppTheme { androidx.compose.material3.Surface { SettingsScreen({}, {}, {}) } } }
        rule.onNodeWithText("10分").performClick()
        rule.waitForIdle()
        assert(context.prefs.stopMinutes == 10)
        shot("settings")
    }

    @Test fun `動作記録の一覧`() {
        val t = 1_798_329_600_000
        context.db.log(LogLine(t, "運行開始 [画面オン・電池80%]"))
        context.db.log(LogLine(t + 60_000, "Google 30件(使用30) 誤差4〜9m [画面オフ・電池80%]"))
        context.db.log(LogLine(t + 75_000, "端末のGPSを直接利用(Googleから使える位置が届かない)"))
        rule.setContent { AppTheme { androidx.compose.material3.Surface { jp.nippo.unko.ui.LogScreen {} } } }
        rule.waitUntil(5000) { rule.onAllNodes(androidx.compose.ui.test.hasText("運行開始", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        shot("log")
    }

    /** 時刻、停車、記録なしを含む運行を2件作る。 */
    private fun seedTrips(): Trip {
        val start = 1_798_329_600_000
        repeat(2) { n ->
            val trip = context.db.startTrip(start + n * 86_400_000L, 5, 30)
            var x = 0.0
            for (i in 0..5400) {
                val t = i * 2L
                if (t !in 1500..4000 && t !in 7000..7900) x += 22
                if (t in 8800..9100) continue
                context.db.addPoint(trip.id, jp.nippo.core.Fix(trip.startedAt + t * 1000, 35.0, 139.0 + x / 91_000, 8f))
            }
            context.db.finishTrip(trip, trip.startedAt + 10_800_000)
        }
        return context.db.allTrips().first()
    }

    private fun history(name: String) {
        seedTrips()
        rule.setContent { AppTheme { androidx.compose.material3.Surface { HistoryScreen({}, {}) } } }
        rule.waitUntil(5000) { rule.onAllNodes(androidx.compose.ui.test.hasText("停車 ", substring = true)).fetchSemanticsNodes().size == 2 }
        shot(name)
    }

    private fun timeline(name: String) {
        val trip = seedTrips()
        val result = context.db.compute(trip, 0)
        rule.setContent { AppTheme { androidx.compose.material3.Surface { jp.nippo.unko.ui.Timeline(result, 0) {} } } }
        rule.onNodeWithText("停車1").assertExists()
        shot(name)
    }

    @Test fun `履歴の一覧`() = history("history")
    @Test fun `運行の時系列`() = timeline("timeline")

    @Test @Config(qualifiers = "+night") fun `暗い画面の履歴`() = history("history-dark")
    @Test @Config(qualifiers = "+night") fun `暗い画面の時系列`() = timeline("timeline-dark")
}
