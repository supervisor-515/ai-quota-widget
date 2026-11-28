package com.quotapulse.app.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context

object WidgetUpdater {

    const val ACTION_REFRESH_WIDGET = "com.quotapulse.app.ACTION_REFRESH_WIDGET"

    fun updateAllWidgets(context: Context, isRefreshing: Boolean = false) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext)

        val allIds = manager.getAppWidgetIds(
            ComponentName(appContext, AllQuotaWidgetProvider::class.java)
        )
        allIds.forEach { id ->
            AllQuotaWidgetProvider.updateWidget(appContext, manager, id, isRefreshing)
        }

        val singleIds = manager.getAppWidgetIds(
            ComponentName(appContext, SingleProviderWidgetProvider::class.java)
        )
        singleIds.forEach { id ->
            SingleProviderWidgetProvider.updateWidget(appContext, manager, id, isRefreshing)
        }

        val compactThreeIds = manager.getAppWidgetIds(
            ComponentName(appContext, CompactThreeWidgetProvider::class.java)
        )
        compactThreeIds.forEach { id ->
            CompactThreeWidgetProvider.updateWidget(appContext, manager, id, isRefreshing)
        }
    }
}
