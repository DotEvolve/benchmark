package net.dotevolve.benchmark

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import net.dotevolve.benchmark.work.ScheduledBenchmarkWorker
import net.dotevolve.benchmark.work.SyncBenchmarksWorker

class BenchmarkApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        FirebaseApp.initializeApp(this)
        val firebaseAppCheck = FirebaseAppCheck.getInstance()
        firebaseAppCheck.installAppCheckProviderFactory(
            PlayIntegrityAppCheckProviderFactory.getInstance()
        )
        ScheduledBenchmarkWorker.syncScheduleFromPreferences(this)
        Thread({
            SyncBenchmarksWorker.enqueueIfPending(applicationContext)
        }, "SyncPendingInit").start()
    }
}
