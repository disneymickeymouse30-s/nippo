package jp.nippo.unko

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.test.core.app.ApplicationProvider
import jp.nippo.unko.ui.AppTheme
import jp.nippo.unko.ui.HistoryScreen
import jp.nippo.unko.ui.HomeScreen
import jp.nippo.unko.ui.Loaded
import jp.nippo.unko.ui.MonthScreen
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

    /** 自動で進まない時計を、操作の結果が画面に出て落ち着くまで進める。 */
    private fun settle() = repeat(3) {
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
        rule.mainClock.advanceTimeBy(500)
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
            val trip = context.db.startTrip(start + n * 86_400_000L, 5, 30, if (n == 0) "2tトラック" else "ハイエース")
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
        rule.setContent { AppTheme { androidx.compose.material3.Surface { HistoryScreen({}, {}, {}) } } }
        rule.waitUntil(5000) { rule.onAllNodes(androidx.compose.ui.test.hasText("停車 ", substring = true)).fetchSemanticsNodes().size == 2 }
        shot(name)
    }

    private fun waitForRows(count: Int) = rule.waitUntil(5000) {
        rule.onAllNodes(androidx.compose.ui.test.hasText("停車 ", substring = true)).fetchSemanticsNodes().size == count
    }

    @Test fun `履歴を選んで削除できる`() {
        val newest = seedTrips()
        val oldest = context.db.allTrips().last()
        context.db.addPlace("本社倉庫", jp.nippo.core.LatLng(35.0, 139.0))
        context.db.saveAddress(newest.id, 1, "神奈川県海老名市")
        val active = context.db.startTrip(newest.startedAt + 86_400_000, 5, 30)
        var back = 0
        rule.setContent { AppTheme { androidx.compose.material3.Surface { HistoryScreen({ back++ }, {}, {}) } } }
        waitForRows(2)

        // 選ぶまでは削除できない。記録中の運行は選べない。
        rule.onNodeWithText("選んで削除").performClick()
        rule.onNodeWithText("削除する運行を選んでください").assertIsNotEnabled()
        rule.onNodeWithText("運行終了すると削除できます").assertExists()
        shot("history-select-none")
        rule.onNodeWithText("この月を選択").performClick()
        rule.onNodeWithText("2件を選択").assertExists()
        rule.onNodeWithText("この月を解除").performClick()
        rule.onNodeWithText("0件を選択").assertExists()

        // 1件だけ選んで消す。測位と住所も消え、もう1件は残る。
        rule.onAllNodes(androidx.compose.ui.test.hasText("停車 ", substring = true))[0].performClick()
        rule.onNodeWithText("1件を選択").assertExists()
        shot("history-select-one")
        rule.onNodeWithText("1件を削除").performClick()
        rule.onNodeWithText("1件の運行を削除しますか?").assertExists()
        shot("history-delete-confirm")
        rule.onNodeWithText("やめる").performClick()
        assert(context.db.allTrips().size == 3)
        rule.onNodeWithText("1件を削除").performClick()
        rule.onNodeWithText("削除する").performClick()
        rule.waitUntil(5000) { context.db.allTrips().size == 2 }
        waitForRows(1)
        assert(context.db.trip(newest.id) == null && context.db.trip(oldest.id) != null)
        assert(context.db.points(newest.id).isEmpty() && context.db.addresses(newest.id).isEmpty())
        assert(context.db.points(oldest.id).isNotEmpty())

        // 長押しでも選べる。戻る操作は、画面を閉じずに選ぶのをやめる。
        rule.onAllNodes(androidx.compose.ui.test.hasText("停車 ", substring = true))[0].performTouchInput { longClick() }
        rule.onNodeWithText("1件を選択").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText("履歴").assertExists()
        assert(back == 0)

        // すべて選んで消しても、記録中の運行と登録した地点は残る。
        rule.onNodeWithText("選んで削除").performClick()
        rule.onNodeWithText("すべて選択").performClick()
        rule.onNodeWithText("1件を削除").performClick()
        rule.onNodeWithText("削除する").performClick()
        rule.waitUntil(5000) { context.db.allTrips().map { it.id } == listOf(active.id) }
        rule.waitUntil(5000) { rule.onAllNodes(androidx.compose.ui.test.hasText("選んで削除")).fetchSemanticsNodes().isEmpty() }
        assert(context.db.places().map { it.name } == listOf("本社倉庫"))
    }

    @Test fun `車種を並べ替えると、初期値は変えずに、プルダウンの順が変わる`() {
        context.prefs.vehicles = listOf("2tトラック", "ハイエース", "軽バン")
        var home by androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            AppTheme { androidx.compose.material3.Surface { if (home) HomeScreen({}, {}, {}) else SettingsScreen({}, {}, {}) } }
        }
        rule.onNodeWithContentDescription("2tトラックを上へ").assertIsNotEnabled()
        rule.onNodeWithContentDescription("軽バンを下へ").assertIsNotEnabled()
        rule.onNodeWithContentDescription("軽バンを上へ").performClick()
        rule.onNodeWithContentDescription("軽バンを上へ").performClick()
        rule.onNodeWithContentDescription("2tトラックを下へ").performClick()
        rule.waitForIdle()
        assert(context.prefs.vehicles == listOf("軽バン", "ハイエース", "2tトラック")) { context.prefs.vehicles }
        assert(context.prefs.vehicle == "2tトラック")
        shot("settings-order")

        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { home = true }
        settle()
        rule.onNodeWithText("2tトラック").performClick()
        settle()
        val tops = listOf("軽バン", "ハイエース", "2tトラック").map {
            rule.onAllNodes(androidx.compose.ui.test.hasText(it)).fetchSemanticsNodes().last().positionInRoot.y
        }
        assert(tops == tops.sorted()) { tops }
        shot("home-vehicle-order")
    }

    /** 停車1は登録した地点、停車2はSA、終了地点は住所だけがわかる運行。 */
    private fun loaded(): Loaded {
        val trip = seedTrips()
        val result = context.db.compute(trip, 0)
        val stops = result.segments.filter { it.type == jp.nippo.core.SegmentType.STOP }
        context.db.addPlace("本社倉庫", stops[0].startPos!!)
        context.db.saveAddress(trip.id, spotKey(result.segments.first().startPos!!), "神奈川県横浜市鶴見区鶴見中央4丁目30-25")
        context.db.saveAddress(trip.id, spotKey(stops[1].startPos!!), "静岡県御殿場市深沢2373-5")
        return Loaded(trip, result, context.addressBook.names(trip.id), 0, addressing = false)
    }

    private fun timeline(name: String) {
        val data = loaded()
        rule.setContent { AppTheme { androidx.compose.material3.Surface { jp.nippo.unko.ui.Timeline(data, onName = {}) {} } } }
        rule.onNodeWithText("停車1").assertExists()
        rule.onNodeWithText("地点名を変更").assertExists()
        shot(name)
    }

    @Test fun `履歴の一覧`() = history("history")
    @Test fun `運行の時系列`() = timeline("timeline")

    @Test @Config(qualifiers = "+night") fun `暗い画面の履歴`() = history("history-dark")
    @Test @Config(qualifiers = "+night") fun `暗い画面の時系列`() = timeline("timeline-dark")

    @Test @Config(qualifiers = "+night") fun `暗い画面のトップ`() {
        context.prefs.vehicles = listOf("2tトラック", "ハイエース")
        rule.mainClock.autoAdvance = false
        rule.setContent { AppTheme { androidx.compose.material3.Surface { HomeScreen({}, {}, {}) } } }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("運行開始").assertIsEnabled()
        shot("home-dark")
    }

    @Test fun `月の集計`() {
        seedTrips()
        rule.setContent { AppTheme { androidx.compose.material3.Surface { MonthScreen(java.time.YearMonth.of(2026, 12)) {} } } }
        rule.waitUntil(5000) { rule.onAllNodes(androidx.compose.ui.test.hasText("車種別")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("2日").assertExists()
        shot("month")
    }

    @Test fun `車種を登録し、スタート画面で選べる`() {
        context.prefs.vehicles = listOf("2tトラック", "ハイエース", "軽バン")
        rule.mainClock.autoAdvance = false
        rule.setContent { AppTheme { androidx.compose.material3.Surface { HomeScreen({}, {}, {}) } } }
        settle()
        shot("home-vehicle")
        rule.onNodeWithText("2tトラック").performClick()
        settle()
        shot("home-vehicle-open")
        rule.onNodeWithText("ハイエース").performClick()
        settle()
        assert(context.prefs.vehicle == "ハイエース")
        rule.onNodeWithText("ハイエース").assertExists()
        rule.onNodeWithText("2tトラック").assertDoesNotExist()
    }

    /** 車種の追加は文字の入力を伴うので、エミュレーターで確かめる(scripts/e2e.py)。 */
    @Test fun `設定で車種の初期値を選び、削除できる`() {
        context.prefs.vehicles = listOf("2tトラック", "ハイエース")
        rule.setContent { AppTheme { androidx.compose.material3.Surface { SettingsScreen({}, {}, {}) } } }
        assert(context.prefs.vehicle == "2tトラック")
        rule.onNodeWithText("ハイエース").performClick()
        rule.waitForIdle()
        assert(context.prefs.vehicle == "ハイエース")
        shot("settings-vehicle")
        rule.onAllNodes(androidx.compose.ui.test.hasText("削除"))[1].performClick()
        rule.waitForIdle()
        assert(context.prefs.vehicles == listOf("2tトラック") && context.prefs.vehicle == "2tトラック")
    }

    @Test fun `SAに停車している間は、スタート画面にSAの名前が出る`() {
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
        val trip = context.db.startTrip(System.currentTimeMillis() - 800_000, 5, 30)
        // 西から3km走ってきて、海老名SA(下り)で8分止まっている。
        for (i in 0..390) {
            val rest = 3000 - minOf(i, 150) * 20.0
            context.db.addPoint(trip.id, jp.nippo.core.Fix(trip.startedAt + i * 2000L, 35.4306, 139.4008 - rest / 90_700, 8f))
        }
        val service = org.robolectric.Robolectric.buildService(RecordingService::class.java).create().get()
        service.onStartCommand(null, 0, 1)
        rule.waitUntil(20_000) { RecordingService.state.value != null }
        rule.setContent { AppTheme { androidx.compose.material3.Surface { HomeScreen({}, {}, {}) } } }
        rule.waitUntil(5000) { rule.onAllNodes(androidx.compose.ui.test.hasText("海老名SA(下り)")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("停車中").assertExists()
        shot("home-rest-area")

        RecordingService.finish(context, System.currentTimeMillis())
        service.onStartCommand(shadowOf(context as android.app.Application).nextStartedService, 0, 2)
        rule.waitUntil(20_000) { RecordingService.state.value == null }
    }

    @Test fun `終了すると、スタート画面が初期状態に戻る`() {
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
        context.prefs.vehicles = listOf("2tトラック", "ハイエース")
        context.prefs.vehicle = "ハイエース"
        val service = org.robolectric.Robolectric.buildService(RecordingService::class.java).create().get()
        RecordingService.start(context)
        service.onStartCommand(shadowOf(context as android.app.Application).nextStartedService, 0, 1)
        rule.waitUntil(20_000) { RecordingService.state.value != null }
        context.prefs.forceStoppedAt = 1_798_329_600_000
        rule.mainClock.autoAdvance = false
        rule.setContent { AppTheme { androidx.compose.material3.Surface { HomeScreen({}, {}, {}) } } }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("ハイエース", substring = true).assertExists()
        rule.onNodeWithText("運行開始").assertIsNotEnabled()
        shot("home-recording")

        rule.onNodeWithText("運行終了").performClick()
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("終了する").performClick()
        service.onStartCommand(shadowOf(context as android.app.Application).nextStartedService, 0, 2)
        // 終わった直後に、途切れた記録と間違えた表示が一瞬でも出ないことを1コマずつ確かめる。
        repeat(60) {
            rule.mainClock.advanceTimeByFrame()
            Thread.sleep(5)
            rule.onNodeWithText("記録が止まっています").assertDoesNotExist()
        }
        rule.onNodeWithText("待機中").assertExists()
        rule.onNodeWithText("2tトラック").assertExists()
        rule.onNodeWithText("強制停止されました", substring = true).assertDoesNotExist()
        rule.onNodeWithText("運行開始").assertIsEnabled()
        rule.onNodeWithText("運行終了").assertIsNotEnabled()
        shot("home-finished")
    }
}
