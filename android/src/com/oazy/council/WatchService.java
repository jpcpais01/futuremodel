package com.oazy.council;

import android.content.Context;
import android.content.Intent;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/* Builds the widget's rows: a small heading for each group, then one row per market. */
public class WatchService extends RemoteViewsService {
  @Override public RemoteViewsFactory onGetViewFactory(Intent intent) { return new Rows(getApplicationContext()); }

  static final class Row { final String group, coin; Row(String g, String c) { group = g; coin = c; } }

  static final class Rows implements RemoteViewsFactory {
    private final Context c;
    private final List<Row> rows = new ArrayList<>();
    private JSONObject quotes = new JSONObject();
    private String when = "";
    private int tilePx;

    Rows(Context c) { this.c = c; }

    @Override public void onCreate() { tilePx = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 38, c.getResources().getDisplayMetrics()); }
    @Override public void onDestroy() {}

    @Override public void onDataSetChanged() {
      rows.clear();
      JSONObject cfg = Watch.config(c), cache = Watch.cache(c);
      JSONObject q = cache.optJSONObject("q"); quotes = q == null ? new JSONObject() : q;
      long t = cache.optLong("t", 0);
      when = t == 0 ? "" : DateFormat.getTimeFormat(c).format(new Date(t));
      JSONArray gs = cfg.optJSONArray("groups");
      for (int i = 0; gs != null && i < gs.length(); i++) {
        JSONObject g = gs.optJSONObject(i); if (g == null) continue;
        JSONArray it = g.optJSONArray("items");
        if (it == null || it.length() == 0) continue;
        String name = g.optString("name", "");
        if (!name.isEmpty()) rows.add(new Row(name, null));
        for (int j = 0; j < it.length(); j++) rows.add(new Row(null, it.optString(j)));
      }
    }

    @Override public int getCount() { return rows.size(); }
    @Override public int getViewTypeCount() { return 2; }
    @Override public long getItemId(int i) { return i; }
    @Override public boolean hasStableIds() { return false; }
    @Override public RemoteViews getLoadingView() { return null; }

    @Override public RemoteViews getViewAt(int i) {
      if (i >= rows.size()) return null;
      Row r = rows.get(i);
      if (r.coin == null) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.watch_group);
        v.setTextViewText(R.id.g_name, r.group.toUpperCase());
        v.setViewVisibility(R.id.g_gap, i == 0 ? View.GONE : View.VISIBLE);
        return v;
      }
      RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.watch_row);
      String coin = r.coin;
      v.setImageViewBitmap(R.id.r_tile, Watch.tile(c, coin, tilePx));
      v.setTextViewText(R.id.r_sym, Watch.sym(coin));
      v.setTextViewText(R.id.r_name, Watch.name(c, coin) + (when.isEmpty() ? "" : " · " + when));
      JSONObject q = quotes.optJSONObject(coin);
      double px = q == null ? Double.NaN : parse(q.optString("p")), prev = q == null ? Double.NaN : parse(q.optString("o"));
      if (Double.isNaN(px)) {
        v.setTextViewText(R.id.r_px, "—");
        v.setTextViewText(R.id.r_chg, "");
        v.setTextViewText(R.id.r_pct, "");
        v.setViewVisibility(R.id.r_pct, View.GONE);
      } else {
        int dec = Watch.decimals(q.optString("p"), px);
        v.setTextViewText(R.id.r_px, Watch.num(px, dec, false));
        v.setViewVisibility(R.id.r_pct, View.VISIBLE);
        if (Double.isNaN(prev) || prev <= 0) {
          v.setTextViewText(R.id.r_chg, ""); v.setTextViewText(R.id.r_pct, "—");
          v.setInt(R.id.r_pct, "setBackgroundResource", R.drawable.watch_pill_flat);
          v.setTextColor(R.id.r_pct, 0xffa9adbd);
        } else {
          double ch = px - prev, pct = ch / prev * 100;
          boolean up = ch > 0, dn = ch < 0;
          int col = up ? 0xff3ddc97 : dn ? 0xffff5c7a : 0xffa9adbd;
          v.setTextViewText(R.id.r_chg, Watch.num(ch, dec, true));
          v.setTextColor(R.id.r_chg, col);
          v.setTextViewText(R.id.r_pct, Watch.num(pct, 2, true) + "%");
          v.setTextColor(R.id.r_pct, col);
          v.setInt(R.id.r_pct, "setBackgroundResource", up ? R.drawable.watch_pill_up : dn ? R.drawable.watch_pill_dn : R.drawable.watch_pill_flat);
        }
      }
      boolean last = i + 1 >= rows.size() || rows.get(i + 1).coin == null;
      v.setViewVisibility(R.id.r_line, last ? View.INVISIBLE : View.VISIBLE);
      v.setOnClickFillInIntent(R.id.r_root, new Intent().putExtra("coin", coin));
      return v;
    }

    private static double parse(String s) { try { return s == null || s.isEmpty() ? Double.NaN : Double.parseDouble(s); } catch (Exception e) { return Double.NaN; } }
  }
}
