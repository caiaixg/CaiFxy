package com.carunit.hotspot;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

public class HotspotWidget extends AppWidgetProvider {

    public static final String ACTION_TOGGLE = "com.carunit.hotspot.ACTION_TOGGLE";
    public static final String ACTION_REFRESH = "com.carunit.hotspot.ACTION_REFRESH";

    @Override
    public void onReceive(final Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_TOGGLE.equals(action)) {
            final PendingResult pendingResult = goAsync();
            new Thread(new Runnable() {
                public void run() {
                    try {
                        HotspotController controller = HotspotController.get(context);
                        boolean enable = controller.getState() != HotspotController.STATE_ENABLED;
                        controller.apply(context, enable);
                        updateAll(context);
                    } finally {
                        pendingResult.finish();
                    }
                }
            }, "widget-toggle").start();
            return;
        }
        super.onReceive(context, intent);
        if (ACTION_REFRESH.equals(action)) {
            updateAll(context);
        }
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        updateWidgets(context, manager, appWidgetIds);
    }

    private static void updateAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        ComponentName component = new ComponentName(context, HotspotWidget.class);
        updateWidgets(context, manager, manager.getAppWidgetIds(component));
    }

    private static void updateWidgets(Context context, AppWidgetManager manager, int[] ids) {
        if (ids == null || ids.length == 0) {
            return;
        }
        boolean enabled = HotspotController.get(context).getState() == HotspotController.STATE_ENABLED;
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget);
        views.setTextViewText(R.id.widgetText, context.getString(
                enabled ? R.string.widget_on : R.string.widget_off));
        Intent click = new Intent(context, HotspotWidget.class);
        click.setAction(ACTION_TOGGLE);
        PendingIntent pendingIntent = PendingIntent.getBroadcast(context, 0, click,
                PendingIntent.FLAG_UPDATE_CURRENT);
        views.setOnClickPendingIntent(R.id.widgetRoot, pendingIntent);
        manager.updateAppWidget(ids, views);
    }
}
