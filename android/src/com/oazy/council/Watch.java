package com.oazy.council;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.util.Calendar;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/* The watchlist behind the home-screen widget. Prices come from Hyperliquid's free public API (no account, no key).
   A market is named the way Hyperliquid names it: "BTC" on the main exchange, "xyz:NVDA" on a HIP-3 exchange. */
final class Watch {
  static final String API = "https://api.hyperliquid.xyz/info";
  static final String DEFAULT = "{\"every\":15,\"groups\":["
    + "{\"name\":\"Crypto\",\"items\":[\"BTC\",\"ETH\",\"SOL\",\"HYPE\"]},"
    + "{\"name\":\"Indices\",\"items\":[\"xyz:SP500\",\"xyz:XYZ100\",\"xyz:SMH\",\"xyz:DRAM\"]},"
    + "{\"name\":\"Stocks\",\"items\":[\"xyz:MSTR\",\"xyz:NVDA\",\"xyz:TSLA\"]}]}";

  private Watch() {}

  static SharedPreferences prefs(Context c) { return c.getSharedPreferences("watch", Context.MODE_PRIVATE); }

  static JSONObject config(Context c) {
    try { return new JSONObject(prefs(c).getString("config", DEFAULT)); } catch (Exception e) { try { return new JSONObject(DEFAULT); } catch (Exception x) { return new JSONObject(); } }
  }

  /* Only keeps what the widget understands, so a bad page can never break it. */
  static boolean saveConfig(Context c, String json) {
    try {
      JSONObject in = new JSONObject(json), out = new JSONObject();
      int every = in.optInt("every", 15); if (every != 5 && every != 15 && every != 30 && every != 60) every = 15;
      out.put("every", every);
      JSONArray gs = new JSONArray(), src = in.optJSONArray("groups");
      for (int i = 0; src != null && i < src.length() && i < 30; i++) {
        JSONObject g = src.optJSONObject(i); if (g == null) continue;
        JSONArray items = new JSONArray(), si = g.optJSONArray("items");
        for (int j = 0; si != null && j < si.length() && j < 80; j++) {
          String coin = si.optString(j, "");
          if (coin.matches("[A-Za-z0-9]{1,12}:?[A-Za-z0-9]{0,24}") && !coin.isEmpty()) items.put(coin);
        }
        String name = g.optString("name", "").replaceAll("[\\p{Cntrl}]", "").trim();
        if (name.length() > 28) name = name.substring(0, 28);
        gs.put(new JSONObject().put("name", name).put("items", items));
      }
      out.put("groups", gs);
      prefs(c).edit().putString("config", out.toString()).apply();
      return true;
    } catch (Exception e) { return false; }
  }

  static int every(Context c) { return config(c).optInt("every", 15); }

  /* Every market in the list, in order, once. */
  static Set<String> coins(JSONObject cfg) {
    Set<String> s = new LinkedHashSet<>();
    JSONArray gs = cfg.optJSONArray("groups");
    for (int i = 0; gs != null && i < gs.length(); i++) {
      JSONArray it = gs.optJSONObject(i) == null ? null : gs.optJSONObject(i).optJSONArray("items");
      for (int j = 0; it != null && j < it.length(); j++) s.add(it.optString(j));
    }
    return s;
  }

  // ---------------------------------------------------------------- prices

  static JSONObject cache(Context c) {
    try { return new JSONObject(prefs(c).getString("cache", "{}")); } catch (Exception e) { return new JSONObject(); }
  }

  /* Reads the latest prices. One request per exchange in the list. Keeps the old prices for anything that fails. */
  static boolean refresh(Context c) {
    JSONObject cfg = config(c), cache = cache(c);
    JSONObject q = cache.optJSONObject("q"); if (q == null) q = new JSONObject();
    Set<String> dexes = new LinkedHashSet<>();
    for (String coin : coins(cfg)) dexes.add(dex(coin));
    boolean ok = !dexes.isEmpty(), any = false;
    for (String dex : dexes) {
      try {
        String body = post(dex.isEmpty() ? "{\"type\":\"metaAndAssetCtxs\"}" : "{\"type\":\"metaAndAssetCtxs\",\"dex\":" + JSONObject.quote(dex) + "}");
        JSONArray r = new JSONArray(body);
        JSONArray uni = r.getJSONObject(0).getJSONArray("universe"), ctx = r.getJSONArray(1);
        Set<String> want = coins(cfg);
        for (int i = 0; i < uni.length() && i < ctx.length(); i++) {
          JSONObject u = uni.getJSONObject(i), x = ctx.getJSONObject(i);
          String name = u.optString("name");
          if (!want.contains(name)) continue;
          JSONObject prev = q.optJSONObject(name);
          JSONObject e = new JSONObject().put("p", x.optString("markPx", "")).put("o", x.optString("prevDayPx", "")).put("x", u.optBoolean("isDelisted", false));
          long now = System.currentTimeMillis(), close = lastClose(c, name, now);
          if (close > 0) {
            // The day's change is measured from the previous session's close, like a broker shows it.
            // Same close as last time: reuse its price instead of asking again.
            String base = prev != null && prev.optLong("s") == close ? prev.optString("b", null) : closePrice(name, close);
            if (base != null) e.put("o", base).put("b", base).put("s", close);
            // Outside the regular session the row shows the session's own result, and the move since its close
            // (pre-market, after hours or overnight) on a smaller line.
            long shut = closeOf(c, name, sessionOpen(c, name, now));
            if (base != null && shut > 0 && shut <= now) {
              String reg = prev != null && prev.optLong("rs") == shut ? prev.optString("r", null) : closePrice(name, shut);
              if (reg != null) e.put("r", reg).put("rs", shut).put("e", phase(c, name, now));
            }
          }
          q.put(name, e);
        }
        any = true;
      } catch (Exception e) { ok = false; }
    }
    try {
      if (any) cache.put("t", System.currentTimeMillis());
      cache.put("q", q).put("err", ok ? "" : (any ? "partial" : "offline"));
      prefs(c).edit().putString("cache", cache.toString()).apply();
    } catch (Exception ignored) {}
    return ok;
  }

  static String post(String json) throws Exception {
    HttpURLConnection h = (HttpURLConnection) new URL(API).openConnection();
    try {
      h.setConnectTimeout(12000); h.setReadTimeout(20000); h.setDoOutput(true);
      h.setRequestMethod("POST"); h.setRequestProperty("Content-Type", "application/json");
      h.setRequestProperty("User-Agent", "Watchlist/1 (Android widget)");
      try (OutputStream o = h.getOutputStream()) { o.write(json.getBytes(StandardCharsets.UTF_8)); }
      if (h.getResponseCode() != 200) throw new Exception("HTTP " + h.getResponseCode());
      try (InputStream in = h.getInputStream()) {
        ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toString("UTF-8");
      }
    } finally { h.disconnect(); }
  }


  // ---------------------------------------------------------------- trading sessions

  /* US exchange holidays (NYSE), when there is no session to measure "today" from. */
  private static final Set<String> US_HOLIDAYS = new java.util.HashSet<>(java.util.Arrays.asList(
    "2026-01-01", "2026-01-19", "2026-02-16", "2026-04-03", "2026-05-25", "2026-06-19", "2026-07-03", "2026-09-07", "2026-11-26", "2026-12-25",
    "2027-01-01", "2027-01-18", "2027-02-15", "2027-03-26", "2027-05-31", "2027-06-18", "2027-07-05", "2027-09-06", "2027-11-25", "2027-12-24",
    "2028-01-17", "2028-02-21", "2028-04-14", "2028-05-29", "2028-06-19", "2028-07-04", "2028-09-04", "2028-11-23", "2028-12-25"));

  /* Half days, when New York closes at 13:00. */
  private static final Set<String> US_EARLY = new java.util.HashSet<>(java.util.Arrays.asList(
    "2026-11-27", "2026-12-24", "2027-11-26", "2028-07-03", "2028-11-24"));

  /* Stocks, ETFs and indices count "today" from their exchange's last open; crypto, commodities and FX trade
     around the clock and keep Hyperliquid's 24-hour change. Returns 0 for those. */
  static long sessionOpen(Context c, String coin, long now) {
    if (dex(coin).isEmpty()) return 0;
    JSONObject m = meta(c, coin);
    String kind = m.optString("k", "s");
    if (!kind.equals("s") && !kind.equals("i")) return 0;
    String tz = m.optString("tz", "America/New_York"), at = m.optString("open", "09:30");
    boolean us = tz.equals("America/New_York");
    int hh = Integer.parseInt(at.substring(0, 2)), mm = Integer.parseInt(at.substring(3, 5));
    Calendar k = Calendar.getInstance(java.util.TimeZone.getTimeZone(tz));
    k.setTimeInMillis(now);
    for (int back = 0; back < 12; back++) {
      Calendar d = (Calendar) k.clone();
      d.add(Calendar.DAY_OF_MONTH, -back);
      d.set(Calendar.HOUR_OF_DAY, hh); d.set(Calendar.MINUTE, mm); d.set(Calendar.SECOND, 0); d.set(Calendar.MILLISECOND, 0);
      int dow = d.get(Calendar.DAY_OF_WEEK);
      if (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY) continue;
      String day = String.format(Locale.ROOT, "%04d-%02d-%02d", d.get(Calendar.YEAR), d.get(Calendar.MONTH) + 1, d.get(Calendar.DAY_OF_MONTH));
      if (us && US_HOLIDAYS.contains(day)) continue;
      if (d.getTimeInMillis() <= now) return d.getTimeInMillis();
    }
    return 0;
  }

  /* The close of the session before the current one (the latest open). Closes: New York 16:00, Tokyo/Seoul/India 15:30. */
  static long lastClose(Context c, String coin, long now) {
    long open = sessionOpen(c, coin, now);
    if (open == 0) return 0;
    return closeOf(c, coin, sessionOpen(c, coin, open - 1));
  }

  /* Pre-market before the open on a trading day (from 04:00), after hours until 20:00, overnight the rest. */
  static String phase(Context c, String coin, long now) {
    JSONObject m = meta(c, coin);
    String tz = m.optString("tz", "America/New_York"), at = m.optString("open", "09:30");
    Calendar k = Calendar.getInstance(java.util.TimeZone.getTimeZone(tz));
    k.setTimeInMillis(now);
    int mins = k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE);
    int open = Integer.parseInt(at.substring(0, 2)) * 60 + Integer.parseInt(at.substring(3, 5));
    Calendar t = (Calendar) k.clone();
    t.set(Calendar.HOUR_OF_DAY, open / 60); t.set(Calendar.MINUTE, open % 60); t.set(Calendar.SECOND, 0); t.set(Calendar.MILLISECOND, 0);
    boolean tradingToday = sessionOpen(c, coin, t.getTimeInMillis()) == t.getTimeInMillis();
    boolean us = tz.equals("America/New_York");
    if (tradingToday && mins < open) return !us || mins >= 4 * 60 ? "pre" : "night";
    if (tradingToday && (!us || mins < 20 * 60)) return "post";
    return us ? "night" : "post";
  }

  /* The close of the session that opened at the given moment. */
  static long closeOf(Context c, String coin, long before) {
    if (before == 0) return 0;
    JSONObject m = meta(c, coin);
    String tz = m.optString("tz", "America/New_York"), at = m.optString("close", tz.equals("America/New_York") ? "16:00" : "15:30");
    Calendar k = Calendar.getInstance(java.util.TimeZone.getTimeZone(tz));
    k.setTimeInMillis(before);
    String day = String.format(Locale.ROOT, "%04d-%02d-%02d", k.get(Calendar.YEAR), k.get(Calendar.MONTH) + 1, k.get(Calendar.DAY_OF_MONTH));
    if (tz.equals("America/New_York") && US_EARLY.contains(day)) at = "13:00";
    k.set(Calendar.HOUR_OF_DAY, Integer.parseInt(at.substring(0, 2))); k.set(Calendar.MINUTE, Integer.parseInt(at.substring(3, 5)));
    return k.getTimeInMillis();
  }

  /* The price at a close: the close of the last 1-minute candle before that moment. */
  static String closePrice(String coin, long close) {
    try {
      JSONArray a = new JSONArray(post("{\"type\":\"candleSnapshot\",\"req\":{\"coin\":" + JSONObject.quote(coin) + ",\"interval\":\"1m\",\"startTime\":" + (close - 30 * 60_000L) + ",\"endTime\":" + (close - 1) + "}}"));
      for (int i = a.length() - 1; i >= 0; i--) { JSONObject x = a.getJSONObject(i); if (x.getLong("t") < close) return x.getString("c"); }
      return null;
    } catch (Exception e) { return null; }
  }

  // ---------------------------------------------------------------- names

  static String dex(String coin) { int i = coin.indexOf(':'); return i < 0 ? "" : coin.substring(0, i); }
  static String sym(String coin) { int i = coin.indexOf(':'); return i < 0 ? coin : coin.substring(i + 1); }
  private static String key(String coin) { return dex(coin).isEmpty() ? coin : "@" + sym(coin); }

  private static JSONObject markets;
  static synchronized JSONObject markets(Context c) {
    if (markets != null) return markets;
    try (InputStream in = c.getAssets().open("www/watch/markets.json")) {
      ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
      while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
      markets = new JSONObject(b.toString("UTF-8"));
    } catch (Exception e) { markets = new JSONObject(); }
    return markets;
  }
  static JSONObject meta(Context c, String coin) { JSONObject m = markets(c).optJSONObject(key(coin)); return m == null ? new JSONObject() : m; }

  static String name(Context c, String coin) {
    String n = meta(c, coin).optString("n", "");
    if (!n.isEmpty()) return n;
    String d = dex(coin);
    return d.isEmpty() ? "Hyperliquid perp" : d.toUpperCase(Locale.ROOT) + " market";
  }

  // ---------------------------------------------------------------- numbers

  static final String MINUS = "−";

  static int decimals(String px, double v) {
    int d = 0, dot = px.indexOf('.');
    if (dot >= 0) { String f = px.substring(dot + 1).replaceAll("0+$", ""); d = f.length(); }
    int min = Math.abs(v) >= 1 ? 2 : Math.abs(v) >= 0.01 ? 4 : 6;
    return Math.min(Math.max(d, min), 8);
  }

  static String num(double v, int dec, boolean sign) {
    NumberFormat f = NumberFormat.getNumberInstance(Locale.getDefault());
    f.setMinimumFractionDigits(dec); f.setMaximumFractionDigits(dec); f.setGroupingUsed(true);
    String s = f.format(Math.abs(v));
    if (v < 0 && !s.matches("[0.,\\s  ]+")) return MINUS + s;
    return sign && v > 0 ? "+" + s : s;
  }


  // ---------------------------------------------------------------- charts

  static final String[] RANGES = { "1D", "1W", "1M", "3M", "YTD" };
  static final String[] RANGE_LABELS = { "Today", "1W", "1M", "3M", "YTD" };

  static String openCoin(Context c) { return prefs(c).getString("open", ""); }
  static String range(Context c) { String r = prefs(c).getString("range", "1D"); for (String x : RANGES) if (x.equals(r)) return r; return "1D"; }

  private static long startOfToday() {
    Calendar k = Calendar.getInstance(); k.set(Calendar.HOUR_OF_DAY, 0); k.set(Calendar.MINUTE, 0); k.set(Calendar.SECOND, 0); k.set(Calendar.MILLISECOND, 0);
    return k.getTimeInMillis();
  }
  private static long startOfYear() {
    Calendar k = Calendar.getInstance(); k.set(Calendar.DAY_OF_YEAR, 1); k.set(Calendar.HOUR_OF_DAY, 0); k.set(Calendar.MINUTE, 0); k.set(Calendar.SECOND, 0); k.set(Calendar.MILLISECOND, 0);
    return k.getTimeInMillis();
  }
  /* Where a range starts, and the candle size that gives it a readable number of candles. */
  static long rangeStart(Context c, String coin, String r) {
    long now = System.currentTimeMillis();
    if ("1D".equals(r)) { long o = sessionOpen(c, coin, now); if (o > 0) return o; }
    switch (r) {
      case "1W": return now - 7L * 86_400_000L;
      case "1M": return now - 30L * 86_400_000L;
      case "3M": return now - 91L * 86_400_000L;
      case "YTD": return startOfYear();
      default: return startOfToday();
    }
  }
  static String interval(Context c, String coin, String r) {
    if ("1D".equals(r)) { long o = rangeStart(c, coin, r), span = System.currentTimeMillis() - o; return span < 3 * 3_600_000L ? "5m" : span < 30 * 3_600_000L ? "15m" : "30m"; }
    switch (r) {
      case "1W": return "1h";
      case "1M": return "4h";
      case "3M": case "YTD": return "1d";
      default: return System.currentTimeMillis() - startOfToday() < 3 * 3_600_000L ? "5m" : "15m";
    }
  }

  private static final Map<String, Object[]> CANDLES = new HashMap<>();   // coin|range -> {fetchedAt, double[][]}

  /* Only what is already in memory; never touches the network (safe on the main thread). */
  static double[][] cachedCandles(String coin, String r) {
    synchronized (CANDLES) { Object[] hit = CANDLES.get(coin + "|" + r); return hit == null ? null : (double[][]) hit[1]; }
  }

  private static String safe(String coin) { return coin.replace(':', '_').replaceAll("[^A-Za-z0-9_]", ""); }

  /* A market's tile, saved once and handed to the home screen as a link. */
  static android.net.Uri tileUri(Context c, String coin, int px) {
    String name = "t_" + safe(coin) + "_" + px + "_v2.png";
    return WatchProvider.has(c, name) ? WatchProvider.uri(c, name) : WatchProvider.put(c, name, tile(c, coin, px));
  }

  /* A chart picture named after what it shows, so an unchanged chart keeps the same link and is not redrawn. */
  static android.net.Uri chartUri(Context c, String coin, String r, double[][] k, int w, int h, float d) {
    long sig = 17;
    if (k != null) { sig = sig * 31 + k.length; if (k.length > 0) { double[] x = k[k.length - 1]; sig = sig * 31 + (long) x[0]; sig = sig * 31 + Double.doubleToLongBits(x[4]); sig = sig * 31 + Double.doubleToLongBits(k[0][1]); } }
    String prefix = "c_" + safe(coin) + "_" + r + "_";
    String name = prefix + w + "x" + h + "_" + Long.toHexString(sig) + ".png";
    if (WatchProvider.has(c, name)) return WatchProvider.uri(c, name);
    android.net.Uri u = WatchProvider.put(c, name, chart(c, k, w, h, d));
    WatchProvider.prune(c, "c_", name);
    return u;
  }

  /* Candles as {time, open, high, low, close}, read from Hyperliquid and kept for a minute or five. */
  static double[][] candles(Context c, String coin, String r) {
    String k = coin + "|" + r;
    long ttl = "1D".equals(r) ? 60_000L : 300_000L;
    synchronized (CANDLES) {
      Object[] hit = CANDLES.get(k);
      if (hit != null && System.currentTimeMillis() - (Long) hit[0] < ttl) return (double[][]) hit[1];
    }
    try {
      long now = System.currentTimeMillis();
      String body = post("{\"type\":\"candleSnapshot\",\"req\":{\"coin\":" + JSONObject.quote(coin) + ",\"interval\":\"" + interval(c, coin, r) + "\",\"startTime\":" + rangeStart(c, coin, r) + ",\"endTime\":" + now + "}}");
      JSONArray a = new JSONArray(body);
      double[][] out = new double[a.length()][];
      for (int i = 0; i < a.length(); i++) {
        JSONObject x = a.getJSONObject(i);
        out[i] = new double[] { x.getLong("t"), x.getDouble("o"), x.getDouble("h"), x.getDouble("l"), x.getDouble("c") };
      }
      synchronized (CANDLES) { CANDLES.put(k, new Object[] { now, out }); }
      return out;
    } catch (Exception e) {
      synchronized (CANDLES) { Object[] hit = CANDLES.get(k); return hit == null ? null : (double[][]) hit[1]; }
    }
  }

  /* The chart's card, drawn like the app's glass panels: a faint light gradient, a violet glow in the corner,
     a lit top edge and a soft rim. Corners stay transparent so it sits on the widget's own background. */
  static void glass(Canvas cv, int w, int h, float d) {
    float r = 14 * d; RectF box = new RectF(0, 0, w, h);
    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    p.setShader(new LinearGradient(0, 0, w * 0.35f, h, 0x17ffffff, 0x06ffffff, Shader.TileMode.CLAMP)); cv.drawRoundRect(box, r, r, p);
    p.setShader(new android.graphics.RadialGradient(w * 0.12f, 0, Math.max(w, h) * 0.6f, 0x268b7bff, 0x008b7bff, Shader.TileMode.CLAMP)); cv.drawRoundRect(box, r, r, p);
    p.setShader(new android.graphics.RadialGradient(w, h, Math.max(w, h) * 0.5f, 0x12ffd76a, 0x00ffd76a, Shader.TileMode.CLAMP)); cv.drawRoundRect(box, r, r, p);
    p.setShader(null); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Math.max(1, d * 0.8f));
    p.setShader(new LinearGradient(0, 0, 0, h, 0x2effffff, 0x0affffff, Shader.TileMode.CLAMP));
    float i = p.getStrokeWidth() / 2; cv.drawRoundRect(new RectF(i, i, w - i, h - i), r - i, r - i, p);
  }

  /* A candle chart in the app's colours: faint grid, price scale on the right, last price marked. */
  static Bitmap chart(Context c, double[][] k, int w, int h, float d) {
    Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    Canvas cv = new Canvas(out);
    glass(cv, w, h, d);
    if (k == null || k.length == 0) return out;
    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    double hi = -Double.MAX_VALUE, lo = Double.MAX_VALUE;
    for (double[] x : k) { hi = Math.max(hi, x[2]); lo = Math.min(lo, x[3]); }
    if (hi <= lo) { hi = lo * 1.001 + 1e-9; lo = lo * 0.999; }
    double pad = (hi - lo) * 0.08; hi += pad; lo -= pad;
    float axis = 52 * d, top = 8 * d, bottom = h - 8 * d, left = 6 * d, right = w - axis;
    final double H = hi, L = lo;
    java.util.function.DoubleUnaryOperator y = (v) -> top + (H - v) / (H - L) * (bottom - top);
    // grid + labels
    p.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    p.setTextSize(9.5f * d);
    int dec = decimals(String.valueOf(k[k.length - 1][4]), k[k.length - 1][4]);
    if ((hi - lo) > 100) dec = Math.min(dec, 0); else if ((hi - lo) > 5) dec = Math.min(dec, 2);
    Paint grid = new Paint(); grid.setColor(0x14ffffff); grid.setStrokeWidth(Math.max(1, d * 0.6f));
    grid.setPathEffect(new DashPathEffect(new float[] { 3 * d, 4 * d }, 0));
    for (int i = 0; i <= 3; i++) {
      double v = lo + pad + (hi - lo - 2 * pad) * i / 3.0;
      float yy = (float) y.applyAsDouble(v);
      cv.drawLine(left, yy, right, yy, grid);
      p.setColor(0xff6d7286);
      // leave room for the last-price tag
      if (Math.abs(yy - (float) y.applyAsDouble(k[k.length - 1][4])) > 15 * d) cv.drawText(num(v, Math.max(dec, 0), false), right + 6 * d, yy + 3.5f * d, p);
    }
    // a soft glow under the closes, in the colour of the move
    int n = k.length;
    {
      float st = (right - left) / Math.max(n, 1);
      android.graphics.Path area = new android.graphics.Path();
      area.moveTo(left + st * 0.5f, bottom);
      for (int i = 0; i < n; i++) area.lineTo(left + st * (i + 0.5f), (float) y.applyAsDouble(k[i][4]));
      area.lineTo(left + st * (n - 0.5f), bottom); area.close();
      int mc = k[n - 1][4] >= k[0][1] ? 0x3ddc97 : 0xff5c7a;
      Paint ap = new Paint(Paint.ANTI_ALIAS_FLAG);
      ap.setShader(new LinearGradient(0, top, 0, bottom, 0x30000000 | mc, 0x00000000 | mc, Shader.TileMode.CLAMP));
      cv.drawPath(area, ap);
    }
    // candles
    float step = (right - left) / Math.max(n, 1), body = Math.max(1f, step * 0.64f), wick = Math.max(1f, d * 0.7f);
    p.setStyle(Paint.Style.FILL);
    for (int i = 0; i < n; i++) {
      double[] x = k[i];
      boolean up = x[4] >= x[1];
      p.setColor(up ? 0xff3ddc97 : 0xffff5c7a);
      float cx = left + step * (i + 0.5f);
      cv.drawRect(cx - wick / 2, (float) y.applyAsDouble(x[2]), cx + wick / 2, (float) y.applyAsDouble(x[3]), p);
      float a = (float) y.applyAsDouble(Math.max(x[1], x[4])), b = (float) y.applyAsDouble(Math.min(x[1], x[4]));
      if (b - a < wick) b = a + wick;
      cv.drawRect(cx - body / 2, a, cx + body / 2, b, p);
    }
    // last price
    double last = k[n - 1][4], first = k[0][1];
    int col = last >= first ? 0xff3ddc97 : 0xffff5c7a;
    float ly = (float) y.applyAsDouble(last);
    Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG); dash.setColor(col); dash.setAlpha(150); dash.setStrokeWidth(Math.max(1, d * 0.8f));
    dash.setPathEffect(new DashPathEffect(new float[] { 2 * d, 3 * d }, 0));
    cv.drawLine(left, ly, right, ly, dash);
    String lbl = num(last, Math.abs(last) >= 1000 ? 0 : Math.abs(last) >= 1 ? 2 : Math.min(6, decimals(String.valueOf(last), last)), false);
    p.setTextSize(9.5f * d); p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    float tw = p.measureText(lbl), bh = 15 * d;
    float by = Math.max(0, Math.min(h - bh, ly - bh / 2));
    p.setColor(col); cv.drawRoundRect(new RectF(right + 2 * d, by, Math.min(w - 1, right + 2 * d + tw + 8 * d), by + bh), 4 * d, 4 * d, p);
    p.setColor(0xff07080d); cv.drawText(lbl, right + 6 * d, by + bh / 2 + 3.4f * d, p);
    return out;
  }

  // ---------------------------------------------------------------- tiles

  private static final Map<String, Bitmap> TILES = new HashMap<>();
  private static Typeface heavy;

  private static Typeface heavy(Context c) {
    if (heavy == null) {
      try { if (Build.VERSION.SDK_INT >= 26) heavy = c.getResources().getFont(R.font.outfit_heavy); } catch (Exception ignored) {}
      if (heavy == null) heavy = Typeface.create("sans-serif", Typeface.BOLD);
    }
    return heavy;
  }

  /* The market's tile, drawn the way the app draws its logos: a rounded square with a faint rim. */
  static synchronized Bitmap tile(Context c, String coin, int s) {
    String k = coin + "@" + s;
    Bitmap cached = TILES.get(k); if (cached != null) return cached;
    JSONObject m = meta(c, coin);
    String sym = sym(coin);
    Bitmap out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
    Canvas cv = new Canvas(out);
    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    float r = s * 0.28f; RectF box = new RectF(0, 0, s, s);
    Bitmap logo = null;
    // Our own designed icons first, then Hyperliquid's market icon, then the app's company logos.
    java.util.List<String> paths = new java.util.ArrayList<>();
    if (m.has("icon")) paths.add("www/watch/" + m.optString("icon"));
    paths.add("www/watch/coins/" + coin.replace(':', '_') + ".webp");
    if (!dex(coin).isEmpty()) paths.add("www/watch/coins/xyz_" + sym + ".webp");
    paths.add("www/logos/" + m.optString("logo", sym) + ".webp");
    for (String path : paths) {
      if (logo != null) break;
      try (InputStream in = c.getAssets().open(path)) { logo = BitmapFactory.decodeStream(in); } catch (Exception ignored) {}
    }
    if (logo != null) {
      p.setColor(0xff11131c); cv.drawRoundRect(box, r, r, p);
      BitmapShader sh = new BitmapShader(logo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
      Matrix mx = new Matrix(); mx.setScale(s / (float) logo.getWidth(), s / (float) logo.getHeight()); sh.setLocalMatrix(mx);
      p.setShader(sh); cv.drawRoundRect(box, r, r, p);
    } else {
      int bg = parse(m.optString("bg", ""), hashColor(sym));
      p.setShader(new LinearGradient(0, 0, s * 0.8f, s, bg, mix(bg, Color.rgb(7, 8, 13), 0.55f), Shader.TileMode.CLAMP));
      cv.drawRoundRect(box, r, r, p);
      p.setShader(new android.graphics.RadialGradient(s * 0.25f, s * 0.08f, s * 0.9f, 0x40ffffff, 0x00ffffff, Shader.TileMode.CLAMP));
      cv.drawRoundRect(box, r, r, p);
      p.setShader(null);
      String g = m.optString("g", "");
      if (g.isEmpty()) g = sym.startsWith("k") && sym.length() > 1 && Character.isUpperCase(sym.charAt(1)) ? sym.substring(1, 2) : sym.length() <= 3 ? sym : sym.substring(0, 2);
      p.setColor(parse(m.optString("fg", ""), Color.WHITE));
      p.setTypeface(heavy(c));
      p.setTextSize(s * (g.length() == 1 ? 0.5f : g.length() == 2 ? 0.38f : 0.3f));
      p.setTextAlign(Paint.Align.CENTER);
      Rect tb = new Rect(); p.getTextBounds(g, 0, g.length(), tb);
      cv.drawText(g, s / 2f, s / 2f - tb.exactCenterY(), p);
    }
    p.setShader(null); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Math.max(1f, s / 64f)); p.setColor(Color.argb(26, 255, 255, 255));
    float h = p.getStrokeWidth() / 2; cv.drawRoundRect(new RectF(h, h, s - h, s - h), r - h, r - h, p);
    TILES.put(k, out);
    return out;
  }

  private static int parse(String hex, int fallback) { try { return hex.isEmpty() ? fallback : Color.parseColor(hex); } catch (Exception e) { return fallback; } }
  private static int mix(int a, int b, float t) {
    return Color.rgb((int) (Color.red(a) * (1 - t) + Color.red(b) * t), (int) (Color.green(a) * (1 - t) + Color.green(b) * t), (int) (Color.blue(a) * (1 - t) + Color.blue(b) * t));
  }
  private static final int[] PALETTE = { 0xff8b7bff, 0xff2f7bff, 0xff22b39a, 0xffe9473b, 0xfff7a536, 0xff6d5cff, 0xff3aa0ff, 0xffd96b2b, 0xff1fa36a, 0xffc23b3b };
  private static int hashColor(String s) { return PALETTE[Math.abs(s.hashCode()) % PALETTE.length]; }
}
