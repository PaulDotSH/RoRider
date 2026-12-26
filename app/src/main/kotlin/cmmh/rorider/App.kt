// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        db = Db(this)
        Insights.start()
    }

    companion object {
        lateinit var settings: SettingsStore private set
        lateinit var db: Db private set
    }
}
