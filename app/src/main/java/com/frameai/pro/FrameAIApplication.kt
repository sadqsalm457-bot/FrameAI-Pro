package com.frameai.pro

import android.app.Application
import com.frameai.pro.gl.FilmLookCatalog

/**
 * Application entry point. Pre-warms lightweight LUT metadata without blocking startup.
 */
class FrameAIApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Touch catalog metadata early so UI filter strip renders instantaneously.
        FilmLookCatalog.allLooks
    }
}
