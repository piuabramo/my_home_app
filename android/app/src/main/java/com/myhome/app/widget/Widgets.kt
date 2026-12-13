package com.myhome.app.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.updateAll
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.myhome.app.data.ApiException
import com.myhome.app.data.HomeRepository
import java.util.concurrent.TimeUnit

object Widgets {
    private const val PERIODIC = "widget_refresh"
    private const val NOW = "widget_refresh_now"

    suspend fun updateAll(context: Context) {
        SensorsWidget().updateAll(context)
        ActionsWidget().updateAll(context)
        VoltageWidget().updateAll(context)
        SolarWidget().updateAll(context)
    }

    suspend fun hasAny(context: Context): Boolean {
        val m = GlanceAppWidgetManager(context)
        return listOf(SensorsWidget::class.java, ActionsWidget::class.java,
                      VoltageWidget::class.java, SolarWidget::class.java)
            .any { m.getGlanceIds(it).isNotEmpty() }
    }

    /** Aggiornamento ogni 15 minuti (il minimo consentito da Android) più uno subito. */
    fun schedule(context: Context) {
        val wm = WorkManager.getInstance(context)
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        wm.enqueueUniquePeriodicWork(
            PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).setConstraints(net).build(),
        )
        wm.enqueueUniqueWork(
            NOW, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<RefreshWorker>().setConstraints(net).build(),
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
    }
}

class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!Widgets.hasAny(applicationContext)) {
            Widgets.cancel(applicationContext)
            return Result.success()
        }
        try {
            HomeRepository.get(applicationContext).refresh(maxAgeMillis = 30_000)
        } catch (_: ApiException) {
            // L'errore viene mostrato nel widget; riproverà al prossimo giro
        }
        Widgets.updateAll(applicationContext)
        return Result.success()
    }
}

/** Pulsante "aggiorna" dei widget. */
class RefreshCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        try {
            HomeRepository.get(context).refresh(maxAgeMillis = 0)
        } catch (_: ApiException) {
        }
        Widgets.updateAll(context)
    }
}
