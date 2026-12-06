package com.kauai.swellcompass

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class WidgetRefreshWorker(
    context: Context,
    params: WorkerParameters
) : Worker(context, params) {

    override fun doWork(): Result {
        val frames = ForecastRepository.fetchAndCacheLiveForecast(applicationContext)
        if (frames.isNotEmpty() && !WidgetPlaybackController.isActive()) {
            val nowIdx = ForecastRepository.getCurrentFrameIndex(frames)
            SwellCompassWidgetProvider.pushFrameToAllWidgets(
                context = applicationContext,
                frame = frames[nowIdx],
                prefixTag = "NOW",
                playing = false
            )
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "SwellCompassPeriodicRefresh"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(30, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
