package com.oazy.council;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/* The watchlist editor, opened by the widget's gear (and when a widget is first placed on older phones).
   It is a page in the app's own style; it reads Hyperliquid directly and hands the finished list back here. */
public class WatchSettings extends Activity {
  static final String HOST = "app.oazy.local";
  private WebView web;
  private int widgetId = AppWidgetManager.INVALID_APPWIDGET_ID;

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    Bundle x = getIntent().getExtras();
    if (x != null) widgetId = x.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
    // Placing the widget always succeeds, even if this screen is closed without saving: it starts with a ready-made list.
    if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId));

    web = new WebView(this);
    web.setBackgroundColor(Color.rgb(7, 8, 13));
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setAllowFileAccess(false);
    s.setAllowContentAccess(false);
    web.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
        Uri u = r.getUrl();
        if (HOST.equals(u.getHost())) return false;
        if ("https".equals(u.getScheme())) { try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {} }
        return true;
      }
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
        Uri u = r.getUrl();
        return HOST.equals(u.getHost()) ? asset(u.getPath()) : null;
      }
    });
    web.addJavascriptInterface(new Bridge(), "Watch");
    FrameLayout root = new FrameLayout(this);
    root.setBackgroundColor(Color.rgb(7, 8, 13));
    root.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    root.setOnApplyWindowInsetsListener((View vv, WindowInsets in) -> {
      if (Build.VERSION.SDK_INT >= 30) {
        android.graphics.Insets b = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
        vv.setPadding(b.left, b.top, b.right, b.bottom);
      } else {
        vv.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
      }
      return in;
    });
    setContentView(root);
    if (Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
    web.loadUrl("https://" + HOST + "/watch/index.html");
  }

  private WebResourceResponse asset(String path) {
    if (path == null || path.isEmpty() || path.equals("/")) path = "/watch/index.html";
    if (path.contains("..")) return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new HashMap<>(), new ByteArrayInputStream(new byte[0]));
    try {
      InputStream in = getAssets().open("www" + path);
      Map<String, String> h = new HashMap<>(); h.put("Cache-Control", "no-cache");
      String m = path.endsWith(".html") ? "text/html" : path.endsWith(".js") ? "text/javascript" : path.endsWith(".css") ? "text/css" : path.endsWith(".json") ? "application/json"
        : path.endsWith(".webp") ? "image/webp" : path.endsWith(".png") ? "image/png" : path.endsWith(".woff2") ? "font/woff2" : path.endsWith(".svg") ? "image/svg+xml" : "application/octet-stream";
      return new WebResourceResponse(m, m.startsWith("text/") || m.endsWith("json") ? "utf-8" : null, 200, "OK", h, in);
    } catch (Exception e) { return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new HashMap<>(), new ByteArrayInputStream(new byte[0])); }
  }

  /* When the widget was just placed, draw it now even if nothing was changed here. */
  @Override public void finish() {
    if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) { WatchWidget.changed(getApplicationContext()); widgetId = AppWidgetManager.INVALID_APPWIDGET_ID; }
    super.finish();
  }

  @SuppressWarnings("deprecation")
  @Override public void onBackPressed() { back(); }
  private void back() {
    web.evaluateJavascript("window.wBack ? String(window.wBack()) : 'false'", (r) -> { if (!"\"true\"".equals(r)) finish(); });
  }

  /* What the page may do: read the list and the last prices, save the list, and close. */
  final class Bridge {
    @JavascriptInterface public String config() { return Watch.config(WatchSettings.this).toString(); }
    @JavascriptInterface public String cache() { return Watch.cache(WatchSettings.this).toString(); }
    /* The app's and the widget's names, as the phone shows them in its widget list. */
    @JavascriptInterface public String names() {
      return getApplicationInfo().loadLabel(getPackageManager()) + "|" + getString(R.string.watch_label);
    }
    @JavascriptInterface public boolean placed() { return WatchWidget.ids(WatchSettings.this).length > 0; }
    @JavascriptInterface public boolean save(String json) {
      boolean ok = Watch.saveConfig(WatchSettings.this, json);
      if (ok) WatchWidget.changed(getApplicationContext());
      return ok;
    }
    @JavascriptInterface public void close() { runOnUiThread(WatchSettings.this::finish); }
    @JavascriptInterface public void openUrl(String url) {
      if (url != null && url.startsWith("https://")) runOnUiThread(() -> { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {} });
    }
  }
}
