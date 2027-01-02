package jp.nippo.unko

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import jp.nippo.unko.ui.AppTheme
import jp.nippo.unko.ui.DetailScreen
import jp.nippo.unko.ui.HistoryScreen
import jp.nippo.unko.ui.HomeScreen
import jp.nippo.unko.ui.LogScreen
import jp.nippo.unko.ui.MonthScreen
import jp.nippo.unko.ui.SettingsScreen
import jp.nippo.unko.ui.SetupScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.YearMonth

private enum class Screen { HOME, SETUP, HISTORY, MONTH, DETAIL, SETTINGS, LOG }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize()) {
                    var screen by rememberSaveable { mutableStateOf(if (app.prefs.setupSeen) Screen.HOME else Screen.SETUP) }
                    var setupFrom by rememberSaveable { mutableStateOf(Screen.HOME) }
                    var tripId by rememberSaveable { mutableStateOf(0L) }
                    var month by rememberSaveable { mutableStateOf(YearMonth.now()) }
                    val back = {
                        screen = when (screen) {
                            Screen.DETAIL, Screen.MONTH -> Screen.HISTORY
                            Screen.SETUP -> setupFrom
                            Screen.LOG -> Screen.SETTINGS
                            else -> Screen.HOME
                        }
                    }
                    val leaveSetup = {
                        app.prefs.setupSeen = true
                        back()
                    }
                    BackHandler(screen != Screen.HOME) { if (screen == Screen.SETUP) leaveSetup() else back() }
                    when (screen) {
                        Screen.HOME -> HomeScreen(
                            onHistory = { screen = Screen.HISTORY },
                            onSettings = { screen = Screen.SETTINGS },
                            onSetup = { setupFrom = Screen.HOME; screen = Screen.SETUP },
                        )
                        Screen.SETUP -> SetupScreen(onDone = leaveSetup)
                        Screen.HISTORY -> HistoryScreen(
                            onBack = back,
                            onOpen = { tripId = it; screen = Screen.DETAIL },
                            onMonth = { month = it; screen = Screen.MONTH },
                        )
                        Screen.MONTH -> MonthScreen(month, onBack = back)
                        Screen.DETAIL -> DetailScreen(tripId, onBack = back)
                        Screen.SETTINGS -> SettingsScreen(
                            onBack = back,
                            onSetup = { setupFrom = Screen.SETTINGS; screen = Screen.SETUP },
                            onLog = { screen = Screen.LOG },
                        )
                        Screen.LOG -> LogScreen(onBack = back)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 記録中のまま止まっていたら、開いた時点で再開する。
        lifecycleScope.launch {
            val active = withContext(Dispatchers.IO) { app.db.activeTrip() }
            if (active != null && RecordingService.state.value == null) RecordingService.resume(this@MainActivity)
        }
    }
}
