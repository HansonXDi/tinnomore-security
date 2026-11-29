package com.tinnomore

import android.app.Application
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.remote.ApiRuntime
import com.tinnomore.data.remote.ApiSyncWorker

class TinNoMoreApplication : Application() {
    val database: AppDatabase by lazy { AppDatabase.getDatabase(this) }
    override fun onCreate() {
        super.onCreate()
        ApiRuntime.initialize(this)
        ApiSyncWorker.periodic(this)
    }
}
