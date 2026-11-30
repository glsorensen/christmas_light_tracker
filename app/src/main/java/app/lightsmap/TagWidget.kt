package app.lightsmap

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews

/** Home-screen widget with a big TAG button and a smaller ⭐ button. */
class TagWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.widget_tag).apply {
            setOnClickPendingIntent(
                R.id.widget_tag,
                TrackingService.servicePending(context, TrackingService.ACTION_TAG, 10, "widget"),
            )
            setOnClickPendingIntent(
                R.id.widget_star,
                TrackingService.servicePending(context, TrackingService.ACTION_STAR, 11, "widget"),
            )
        }
        ids.forEach { manager.updateAppWidget(it, views) }
    }
}
