package com.oazy.council;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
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
          q.put(name, new JSONObject().put("p", x.optString("markPx", "")).put("o", x.optString("prevDayPx", "")).put("x", u.optBoolean("isDelisted", false)));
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

  private static String post(String json) throws Exception {
    HttpURLConnection h = (HttpURLConnection) new URL(API).openConnection();
    try {
      h.setConnectTimeout(12000); h.setReadTimeout(20000); h.setDoOutput(true);
      h.setRequestMethod("POST"); h.setRequestProperty("Content-Type", "application/json");
      h.setRequestProperty("User-Agent", "OazyResearch/3 (Android widget)");
      try (OutputStream o = h.getOutputStream()) { o.write(json.getBytes(StandardCharsets.UTF_8)); }
      if (h.getResponseCode() != 200) throw new Exception("HTTP " + h.getResponseCode());
      try (InputStream in = h.getInputStream()) {
        ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toString("UTF-8");
      }
    } finally { h.disconnect(); }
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
    if (!m.has("bg")) {
      try (InputStream in = c.getAssets().open("www/logos/" + m.optString("logo", sym) + ".webp")) { logo = BitmapFactory.decodeStream(in); } catch (Exception ignored) {}
    }
    if (logo != null) {
      BitmapShader sh = new BitmapShader(logo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
      Matrix mx = new Matrix(); mx.setScale(s / (float) logo.getWidth(), s / (float) logo.getHeight()); sh.setLocalMatrix(mx);
      p.setShader(sh); cv.drawRoundRect(box, r, r, p);
    } else {
      int bg = parse(m.optString("bg", ""), hashColor(sym));
      p.setShader(new LinearGradient(0, 0, s * 0.8f, s, bg, mix(bg, Color.rgb(7, 8, 13), 0.55f), Shader.TileMode.CLAMP));
      cv.drawRoundRect(box, r, r, p);
      p.setShader(null);
      String g = m.optString("g", "");
      if (g.isEmpty()) g = sym.startsWith("k") && sym.length() > 1 && Character.isUpperCase(sym.charAt(1)) ? sym.substring(1, 2) : sym.substring(0, Math.min(sym.length(), sym.length() <= 3 ? sym.length() : 1));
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
