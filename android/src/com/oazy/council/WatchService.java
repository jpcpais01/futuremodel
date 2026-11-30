package com.oazy.council;

import android.content.Context;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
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
  @Override public RemoteViewsFactory onGetViewFactory(Intent intent) { return new Rows(getApplicationContext(), intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)); }

  static final class Row { final String group, coin; Row(String g, String c) { group = g; coin = c; } }

  /* The whole list, finished, for phones that take it in one piece (Android 12+). */
  static android.widget.RemoteViews.RemoteCollectionItems items(Context c, int widgetId, boolean net) {
    Rows r = new Rows(c, widgetId); r.onCreate(); r.net = net; r.onDataSetChanged();
    android.widget.RemoteViews.RemoteCollectionItems.Builder b = new android.widget.RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(2);
    for (int i = 0; i < r.getCount(); i++) b.addItem(r.getItemId(i), r.getViewAt(i));
    return b.build();
  }

  static final class Rows implements RemoteViewsFactory {
    boolean net = true;
    private final Context c;
    private final List<Row> rows = new ArrayList<>();
    private final List<Long> ids = new ArrayList<>();
    private JSONObject quotes = new JSONObject();
    private String when = "";
    private int tilePx;
    private final int widgetId;
    private String open = "", range = "1D";
    private double[][] candles;

    Rows(Context c, int widgetId) { this.c = c; this.widgetId = widgetId; }

    @Override public void onCreate() { tilePx = Math.min(160, (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 38, c.getResources().getDisplayMetrics())); }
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
      ids.clear();
      java.util.Map<String, Integer> seen = new java.util.HashMap<>();
      for (Row r : rows) {
        String k = r.coin == null ? "group:" + r.group : r.coin;
        int n = seen.containsKey(k) ? seen.get(k) + 1 : 0; seen.put(k, n);
        ids.add(((long) k.hashCode() << 8) ^ n);
      }
      // The open chart's candles are read here, off the main thread, so the row opens with its chart drawn.
      open = Watch.openCoin(c); range = Watch.range(c); candles = null;
      boolean listed = false; for (Row r : rows) if (open.equals(r.coin)) listed = true;
      if (!listed) open = "";
      if (!open.isEmpty()) candles = net ? Watch.candles(c, open, range) : Watch.cachedCandles(open, range);
    }

    @Override public int getCount() { return rows.size(); }
    @Override public int getViewTypeCount() { return 2; }
    // Stable ids let the list keep its place when a chart opens or changes range.
    @Override public long getItemId(int i) { return i < ids.size() ? ids.get(i) : i; }
    @Override public boolean hasStableIds() { return true; }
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
      v.setImageViewUri(R.id.r_tile, Watch.tileUri(c, coin, tilePx));   // a link, not the picture: rows stay tiny and swap in one step
      v.setTextViewText(R.id.r_sym, Watch.sym(coin));
      v.setTextViewText(R.id.r_name, Watch.name(c, coin) + (when.isEmpty() ? "" : " · " + when));
      JSONObject q = quotes.optJSONObject(coin);
      double live = q == null ? Double.NaN : parse(q.optString("p")), prev = q == null ? Double.NaN : parse(q.optString("o"));
      // Outside the regular session: the big numbers are the session's result, the small line the move since.
      double reg = q == null ? Double.NaN : parse(q.optString("r"));
      boolean ext = !Double.isNaN(reg) && reg > 0 && !Double.isNaN(live);
      double px = ext ? reg : live;
      v.setViewVisibility(R.id.r_ext, ext ? View.VISIBLE : View.GONE);
      if (ext) v.setTextViewText(R.id.r_ext, extLine(q.optString("e"), live, reg, Watch.decimals(q.optString("p"), live)));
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
      v.setOnClickFillInIntent(R.id.r_top, new Intent().putExtra("coin", coin));
      boolean isOpen = coin.equals(open);
      v.setViewVisibility(R.id.r_panel, isOpen ? View.VISIBLE : View.GONE);
      v.setInt(R.id.r_root, "setBackgroundResource", isOpen ? R.drawable.watch_row_open : 0);
      if (isOpen) panel(v, coin);
      return v;
    }

    private static final int[] RG = { R.id.r_rg0, R.id.r_rg1, R.id.r_rg2, R.id.r_rg3, R.id.r_rg4 };

    /* The chart under an opened row: a line about the range, the candles, and the range buttons. */
    private void panel(RemoteViews v, String coin) {
      for (int k = 0; k < RG.length; k++) {
        boolean on = Watch.RANGES[k].equals(range);
        v.setTextViewText(RG[k], Watch.RANGE_LABELS[k]);
        v.setTextColor(RG[k], on ? 0xff0b0c12 : 0xffa9adbd);
        v.setInt(RG[k], "setBackgroundResource", on ? R.drawable.watch_chip_on : R.drawable.watch_chip);
        v.setOnClickFillInIntent(RG[k], new Intent().putExtra("coin", coin).putExtra("range", Watch.RANGES[k]));
      }
      float dens = c.getResources().getDisplayMetrics().density, d = Math.min(dens, 3f);
      int wDp = 0;
      try { wDp = AppWidgetManager.getInstance(c).getAppWidgetOptions(widgetId).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH); } catch (Exception ignored) {}
      if (wDp < 160) wDp = 340;
      int w = (int) ((wDp - 32) * d), h = (int) (150 * d);
      if (candles == null || candles.length == 0) {
        v.setImageViewUri(R.id.r_chart, Watch.chartUri(c, coin, range, null, Math.max(w, 10), h, d));
        v.setViewVisibility(R.id.r_msg, View.VISIBLE);
        v.setTextViewText(R.id.r_msg, candles == null ? (net ? "Couldn't reach Hyperliquid. Tap \u21bb to try again." : "Loading chart\u2026") : "No trading in this range yet.");
        v.setTextViewText(R.id.r_info, Watch.RANGE_LABELS[java.util.Arrays.asList(Watch.RANGES).indexOf(range)]);
        return;
      }
      v.setViewVisibility(R.id.r_msg, View.GONE);
      v.setImageViewUri(R.id.r_chart, Watch.chartUri(c, coin, range, candles, w, h, d));
      double first = candles[0][1], lastPx = candles[candles.length - 1][4], hi = -Double.MAX_VALUE, lo = Double.MAX_VALUE;
      // Today's change for stocks and indices is against the previous close, the same as the row.
      JSONObject oq = quotes.optJSONObject(coin);
      if ("1D".equals(range) && oq != null && oq.has("b")) { double b = parse(oq.optString("b")); if (b > 0) first = b; }
      for (double[] x : candles) { hi = Math.max(hi, x[2]); lo = Math.min(lo, x[3]); }
      double pct = first > 0 ? (lastPx - first) / first * 100 : 0;
      String label = Watch.RANGE_LABELS[java.util.Arrays.asList(Watch.RANGES).indexOf(range)];
      int dec = Watch.decimals(String.valueOf(lastPx), lastPx);
      SpannableStringBuilder sb = new SpannableStringBuilder();
      sb.append(label).append("  ");
      int a = sb.length(); sb.append(Watch.num(pct, 2, true)).append("%");
      sb.setSpan(new ForegroundColorSpan(pct > 0 ? 0xff3ddc97 : pct < 0 ? 0xffff5c7a : 0xffa9adbd), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      sb.setSpan(new StyleSpan(Typeface.BOLD), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      sb.append("   High ").append(Watch.num(hi, dec, false)).append("   Low ").append(Watch.num(lo, dec, false));
      v.setTextViewText(R.id.r_info, sb);
    }

    /* "POST  182.40  +0.32%": a quiet label, the live price, and the move since the close in its colour. */
    private static CharSequence extLine(String phase, double live, double reg, int dec) {
      String label = "pre".equals(phase) ? "PRE" : "night".equals(phase) ? "NIGHT" : "POST";
      double pct = (live - reg) / reg * 100;
      int col = pct > 0 ? 0xff3ddc97 : pct < 0 ? 0xffff5c7a : 0xffa9adbd;
      SpannableStringBuilder sb = new SpannableStringBuilder();
      sb.append(label);
      sb.setSpan(new ForegroundColorSpan(0xff6d7186), 0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      sb.setSpan(new android.text.style.RelativeSizeSpan(0.86f), 0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      sb.append("  ");
      int a = sb.length(); sb.append(Watch.num(live, dec, false));
      sb.setSpan(new ForegroundColorSpan(0xffc9ccd8), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      sb.append("  ");
      a = sb.length(); sb.append(Watch.num(pct, 2, true)).append("%");
      sb.setSpan(new ForegroundColorSpan(col), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      return sb;
    }

    private static double parse(String s) { try { return s == null || s.isEmpty() ? Double.NaN : Double.parseDouble(s); } catch (Exception e) { return Double.NaN; } }
  }
}
