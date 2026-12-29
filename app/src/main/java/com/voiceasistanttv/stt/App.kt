package com.voiceasistanttv.stt

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Lang.init(this)
        Config.init(this)
        ImageLoader.resolver = contentResolver
        TvSearch.debugLog = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }
}
