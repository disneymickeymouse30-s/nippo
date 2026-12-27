package jp.nippo.unko

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ScreenTest {
    @get:Rule val rule = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<App>()

    private fun shot(name: String) {
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `待機中は開始だけ押せる`() {
        rule.mainClock.autoAdvance = false
        rule.setContent { AppTheme { androidx.compose.material3.Surface { HomeScreen({}, {}, {}) } } }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("運行開始").assertIsEnabled()
        rule.onNodeWithText("運行終了").assertIsNotEnabled()
        shot("home")
    }

    @Test fun `準備画面`() {
        rule.setContent { AppTheme { androidx.compose.material3.Surface { SetupScreen {} } } }
        rule.onNodeWithText("1. 位置情報").assertExists()
        shot("setup")
    }

    @Test fun `設定を選ぶと保存される`() {
        rule.setContent { AppTheme { androidx.compose.material3.Surface { SettingsScreen({}, {}) } } }
        rule.onNodeWithText("10分").performClick()
        rule.waitForIdle()
        assert(context.prefs.stopMinutes == 10)
        shot("settings")
    }

    @Test fun `履歴の一覧`() {
        val start = 1_800_000_000_000
        val trip = context.db.startTrip(start, 5, 30)
        context.db.finishTrip(trip, start + 3_600_000)
        rule.setContent { AppTheme { androidx.compose.material3.Surface { HistoryScreen({}, {}) } } }
        rule.waitUntil(5000) { rule.onAllNodes(androidx.compose.ui.test.hasText("走行 1時間0分", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        shot("history")
    }
}
