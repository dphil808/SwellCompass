package com.kauai.swellcompass

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object WidgetPlaybackController {

    private val isPlaying = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val renderExecutor = Executors.newSingleThreadExecutor()

    // Fast playback settings: jump 3 hours per frame every 320ms (~3.1 fps) across 72 hours (24 frames ≈ 7.7 sec)
    private const val STEP_HOURS = 3
    private const val MAX_PLAY_FRAMES = 24
    private const val FRAME_INTERVAL_MS = 320L

    private var frames: List<HourlyFrame> = emptyList()
    private var startIdx: Int = 0
    private var stepCount: Int = 0

    fun isActive(): Boolean = isPlaying.get()

    fun toggle(context: Context) {
        val appCtx = context.applicationContext
        if (isPlaying.get()) {
            stopAndResetToNow(appCtx)
        } else {
            start(appCtx)
        }
    }

    private fun start(context: Context) {
        if (!isPlaying.compareAndSet(false, true)) return
        renderExecutor.execute {
            frames = ForecastRepository.loadCachedOrFallback(context)
            startIdx = ForecastRepository.getCurrentFrameIndex(frames)
            stepCount = 0
            mainHandler.post { scheduleNextFrame(context) }
        }
    }

    private fun scheduleNextFrame(context: Context) {
        if (!isPlaying.get()) return
        val idx = startIdx + (stepCount * STEP_HOURS)
        if (frames.isEmpty() || idx >= frames.size || stepCount >= MAX_PLAY_FRAMES) {
            stopAndResetToNow(context)
            return
        }

        val frame = frames[idx]
        val offsetHours = stepCount * STEP_HOURS
        val tag = if (offsetHours == 0) "NOW" else "+${offsetHours}H"

        renderExecutor.execute {
            if (!isPlaying.get()) return@execute
            SwellCompassWidgetProvider.pushFrameToAllWidgets(
                context = context,
                frame = frame,
                prefixTag = tag,
                playing = true
            )
            stepCount++
            if (isPlaying.get()) {
                mainHandler.postDelayed({ scheduleNextFrame(context) }, FRAME_INTERVAL_MS)
            }
        }
    }

    fun stopAndResetToNow(context: Context) {
        isPlaying.set(false)
        mainHandler.removeCallbacksAndMessages(null)
        renderExecutor.execute {
            val cached = ForecastRepository.loadCachedOrFallback(context)
            if (cached.isNotEmpty()) {
                val nowIdx = ForecastRepository.getCurrentFrameIndex(cached)
                SwellCompassWidgetProvider.pushFrameToAllWidgets(
                    context = context,
                    frame = cached[nowIdx],
                    prefixTag = "NOW",
                    playing = false
                )
            }
        }
    }
}
