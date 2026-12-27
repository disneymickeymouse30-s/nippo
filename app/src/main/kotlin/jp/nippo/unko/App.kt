package jp.nippo.unko

import android.app.Application

class App : Application() {
    val db by lazy { Db(this) }
    val prefs by lazy { Prefs(this) }
}

val android.content.Context.app get() = applicationContext as App
