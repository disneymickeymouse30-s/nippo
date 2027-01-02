package jp.nippo.unko

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {
    val db by lazy { Db(this) }
    val prefs by lazy { Prefs(this) }
    val addressBook by lazy { AddressBook(this, db) }

    /** 画面を閉じても続ける処理に使う。 */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}

val android.content.Context.app get() = applicationContext as App
