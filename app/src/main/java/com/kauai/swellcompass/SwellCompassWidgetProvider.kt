package com.kauai.swellcompass

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.util.Locale
import java.util.concurrent.Executors

class SwellCompassWidgetProvider : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetRefreshWorker.schedule(context.applicationContext)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val appCtx = context.applicationContext
        WidgetRefreshWorker.schedule(appCtx)
        ioExecutor.execute {
            val frames = ForecastRepository.fetchAndCacheLiveForecast(appCtx)
            if (frames.isNotEmpty() && !WidgetPlaybackController.isActive()) {
                val nowIdx = ForecastRepository.getCurrentFrameIndex(frames)
                pushFrameToAllWidgets(
                    context = appCtx,
                    frame = frames[nowIdx],
                    prefixTag = "NOW",
                    playing = false
                )
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_TOGGLE_PLAY -> {
                WidgetPlaybackController.toggle(context.applicationContext)
            }
            ACTION_REFRESH -> {
                val appCtx = context.applicationContext
                ioExecutor.execute {
                    val frames = ForecastRepository.fetchAndCacheLiveForecast(appCtx)
                    if (frames.isNotEmpty()) {
                        val nowIdx = ForecastRepository.getCurrentFrameIndex(frames)
                        pushFrameToAllWidgets(
                            context = appCtx,
                            frame = frames[nowIdx],
                            prefixTag = "NOW",
                            playing = false
                        )
                    }
                }
            }
        }
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetPlaybackController.stopAndResetToNow(context.applicationContext)
    }

    companion object {
        const val ACTION_TOGGLE_PLAY = "com.kauai.swellcompass.ACTION_TOGGLE_PLAY"
        const val ACTION_REFRESH = "com.kauai.swellcompass.ACTION_REFRESH"

        private val ioExecutor = Executors.newSingleThreadExecutor()

        fun pushFrameToAllWidgets(
            context: Context,
            frame: HourlyFrame,
            prefixTag: String,
            playing: Boolean
        ) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, SwellCompassWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return

            val compassBmp = CompassBitmapRenderer.render(context, frame, 420)
            val topSwell = frame.swells.maxByOrNull { it.heightFt * it.periodS }
            val swellSummary = if (topSwell != null) {
                "${ForecastRepository.degToCompass(topSwell.fromDeg)} ${topSwell.heightFt}ft @ ${topSwell.periodS}s"
            } else {
                "Flat / Calm"
            }
            val windSummary = "Wind: ${ForecastRepository.degToCompass(frame.windFromDeg)} ${frame.windSpeedMph}mph"
            val tideArrow = if (frame.tideRising) "▲" else "▼"
            val tideSummary = String.format(Locale.US, "Tide: %.1fft %s", frame.tideHeightFt, tideArrow)

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPending = PendingIntent.getActivity(
                context, 100, openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val playIntent = Intent(context, SwellCompassWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_PLAY
            }
            val playPending = PendingIntent.getBroadcast(
                context, 101, playIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val refreshIntent = Intent(context, SwellCompassWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPending = PendingIntent.getBroadcast(
                context, 102, refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            for (widgetId in ids) {
                val views = RemoteViews(context.packageName, R.layout.widget_swell_compass)
                views.setImageViewBitmap(R.id.widgetCompassImage, compassBmp)
                views.setTextViewText(R.id.widgetDateText, if (prefixTag == "NOW") frame.dateLabel else "$prefixTag ${frame.dateLabel}")
                views.setTextViewText(R.id.widgetTimeText, frame.timeLabel)
                views.setTextViewText(R.id.widgetSwellText, swellSummary)
                views.setTextViewText(R.id.widgetWindText, windSummary)
                views.setTextViewText(R.id.widgetTideText, tideSummary)

                if (playing) {
                    views.setInt(R.id.widgetPlayBtn, "setBackgroundResource", R.drawable.widget_stop_btn_bg)
                    views.setImageViewResource(R.id.widgetPlayIcon, R.drawable.ic_stop)
                    views.setTextViewText(R.id.widgetPlayLabel, "STOP")
                } else {
                    views.setInt(R.id.widgetPlayBtn, "setBackgroundResource", R.drawable.widget_play_btn_bg)
                    views.setImageViewResource(R.id.widgetPlayIcon, R.drawable.ic_play)
                    views.setTextViewText(R.id.widgetPlayLabel, "PLAY")
                }

                views.setOnClickPendingIntent(R.id.widgetCompassImage, openAppPending)
                views.setOnClickPendingIntent(R.id.widgetPlayBtn, playPending)
                views.setOnClickPendingIntent(R.id.widgetDateTimeBox, refreshPending)

                manager.updateAppWidget(widgetId, views)
            }
        }
    }
}
