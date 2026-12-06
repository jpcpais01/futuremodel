package com.oazy.council;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONObject;

import java.util.Date;

/* The Hyperliquid watchlist on the home screen. Refreshes itself every few minutes while the phone is awake
   (it never wakes the phone up for it), and whenever the refresh button is pressed. */
public class WatchWidget extends AppWidgetProvider {
  static final String REFRESH = "com.oazy.council.watch.REFRESH";
  static final String TICK = "com.oazy.council.watch.TICK";
  static final String ROW = "com.oazy.council.watch.ROW";
  private static volatile long busySince;

  @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
    draw(c);
    schedule(c);
    // Read prices through our own broadcast, which keeps the app alive until the read finishes.
    // (also draws an open chart that is not in memory yet, e.g. after the phone restarted)
    if (stale(c) || (!Watch.openCoin(c).isEmpty() && Watch.cachedCandles(Watch.openCoin(c), Watch.range(c)) == null))
      c.sendBroadcast(new Intent(c, WatchWidget.class).setAction(REFRESH));
  }

  @Override public void onEnabled(Context c) { schedule(c); }
  @Override public void onDisabled(Context c) { ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).cancel(tick(c)); }

  @Override public void onReceive(Context c, Intent i) {
    super.onReceive(c, i);
    String a = i.getAction();
    if (ROW.equals(a)) {
      // A row (open or close its chart) or one of its range buttons was tapped.
      String coin = i.getStringExtra("coin"), range = i.getStringExtra("range");
      if (coin == null) return;
      android.content.SharedPreferences.Editor e = Watch.prefs(c).edit();
      if (range != null) e.putString("open", coin).putString("range", range);
      else e.putString("open", coin.equals(Watch.openCoin(c)) ? "" : coin);
      e.commit();
      // Build the finished list (reading the chart first, off the main thread), then swap it in at once.
      final Context app = c.getApplicationContext();
      final PendingResult pr = goAsync();
      new Thread(() -> { try { rows(app, true); } finally { pr.finish(); } }, "watch-row").start();
      return;
    }
    if (REFRESH.equals(a) || TICK.equals(a)) {
      if (ids(c).length == 0) return;
      fetch(c, goAsync());
    }
  }

  /* Was the last good read longer ago than the chosen interval? */
  private static boolean stale(Context c) {
    long t = Watch.cache(c).optLong("t", 0);
    return System.currentTimeMillis() - t > Watch.every(c) * 60_000L - 30_000L;
  }

  static void fetch(Context c, PendingResult pr) {
    final Context app = c.getApplicationContext();
    if (System.currentTimeMillis() - busySince < 45_000L) { if (pr != null) pr.finish(); return; }
    busySince = System.currentTimeMillis();
    new Thread(() -> {
      try { Watch.refresh(app); } finally {
        busySince = 0;
        header(app);
        rows(app, true);
        if (pr != null) pr.finish();
      }
    }, "watch-refresh").start();
  }

  static int[] ids(Context c) { return AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, WatchWidget.class)); }

  /* Re-reads the list and redraws every widget; called after the settings are saved. */
  static void changed(Context c) {
    schedule(c);
    draw(c);
    fetch(c, null);
  }

  static void schedule(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    long every = Watch.every(c) * 60_000L;
    am.cancel(tick(c));
    // ELAPSED_REALTIME (not _WAKEUP): runs only while the phone is awake, so it costs no battery while it sleeps.
    am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + every, every, tick(c));
  }

  private static int flags() { return PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0); }
  private static PendingIntent tick(Context c) {
    return PendingIntent.getBroadcast(c, 2, new Intent(c, WatchWidget.class).setAction(TICK), flags());
  }

  /* The header opens the app the widget belongs to (the full app, or the list editor in the standalone one). */
  private static Intent home(Context c) {
    Intent i = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
    if (i == null) i = new Intent(c, WatchSettings.class);
    return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
  }

  static final boolean INLINE = Build.VERSION.SDK_INT >= 31;

  /* Puts the rows in. On Android 12+ the finished list is handed over in one piece, which the launcher swaps
     without reloading or moving the list; older phones read rows from WatchService. */
  static void rows(Context c, boolean net) {
    AppWidgetManager m = AppWidgetManager.getInstance(c);
    for (int id : ids(c)) {
      if (INLINE) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.watch_widget);
        v.setRemoteAdapter(R.id.w_list, WatchService.items(c, id, net));
        m.partiallyUpdateAppWidget(id, v);
      } else m.notifyAppWidgetViewDataChanged(new int[] { id }, R.id.w_list);
    }
  }

  /* Where a market sits in the list (group headings count as rows). */
  static int rowIndex(Context c, String coin) {
    org.json.JSONArray gs = Watch.config(c).optJSONArray("groups");
    int n = 0;
    for (int i = 0; gs != null && i < gs.length(); i++) {
      JSONObject g = gs.optJSONObject(i); if (g == null) continue;
      org.json.JSONArray it = g.optJSONArray("items");
      if (it == null || it.length() == 0) continue;
      if (!g.optString("name", "").isEmpty()) n++;
      for (int j = 0; j < it.length(); j++, n++) if (coin.equals(it.optString(j))) return n;
    }
    return -1;
  }

  /* Only the "Updated" line: a partial update, so the list keeps its scroll position. */
  static void header(Context c) {
    AppWidgetManager m = AppWidgetManager.getInstance(c);
    for (int id : ids(c)) {
      RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.watch_widget);
      v.setTextViewText(R.id.w_sub, subtitle(c));
      m.partiallyUpdateAppWidget(id, v);
    }
  }

  static String subtitle(Context c) {
    JSONObject cache = Watch.cache(c);
    long t = cache.optLong("t", 0);
    boolean off = "offline".equals(cache.optString("err"));
    if (t == 0) return off ? "No connection" : "Hyperliquid";
    return "Updated " + DateFormat.getTimeFormat(c).format(new Date(t)) + (off ? " \u00b7 offline" : "");
  }

  static void draw(Context c) {
    AppWidgetManager m = AppWidgetManager.getInstance(c);
    int[] ids = ids(c);
    if (ids.length == 0) return;
    JSONObject cache = Watch.cache(c);
    long t = cache.optLong("t", 0);
    String when = t == 0 ? "" : DateFormat.getTimeFormat(c).format(new Date(t));
    String sub;
    if (t == 0) sub = "offline".equals(cache.optString("err")) ? "No connection" : "Hyperliquid";
    else sub = "Updated " + when + ("offline".equals(cache.optString("err")) ? " · offline" : "");
    boolean empty = Watch.coins(Watch.config(c)).isEmpty();

    for (int id : ids) {
      RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.watch_widget);
      v.setTextViewText(R.id.w_sub, sub);

      if (INLINE) v.setRemoteAdapter(R.id.w_list, WatchService.items(c, id, false));
      else {
        Intent svc = new Intent(c, WatchService.class).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        svc.setData(Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME)));
        v.setRemoteAdapter(R.id.w_list, svc);
      }
      v.setEmptyView(R.id.w_list, R.id.w_empty);
      v.setTextViewText(R.id.w_empty, empty ? "Your watchlist is empty.\nTap the gear to add markets." : "Loading prices…");

      v.setOnClickPendingIntent(R.id.w_refresh, PendingIntent.getBroadcast(c, 1, new Intent(c, WatchWidget.class).setAction(REFRESH), flags()));
      v.setOnClickPendingIntent(R.id.w_settings, PendingIntent.getActivity(c, 3, new Intent(c, WatchSettings.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags()));
      v.setOnClickPendingIntent(R.id.w_brand, PendingIntent.getActivity(c, 4, home(c), flags()));
      // Tapping a row opens its chart; each row and range button fills in its market (and range).
      int mut = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
      v.setPendingIntentTemplate(R.id.w_list, PendingIntent.getBroadcast(c, 5, new Intent(c, WatchWidget.class).setAction(ROW), PendingIntent.FLAG_UPDATE_CURRENT | mut));
      m.updateAppWidget(id, v);
    }
  }
}
