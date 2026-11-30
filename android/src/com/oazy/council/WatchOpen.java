package com.oazy.council;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/* A widget row was tapped: open that market's page on Hyperliquid and step aside. */
public class WatchOpen extends Activity {
  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    String coin = getIntent().getStringExtra("coin");
    if (coin != null && coin.matches("[A-Za-z0-9]{1,12}:?[A-Za-z0-9]{0,24}")) {
      try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://app.hyperliquid.xyz/trade/" + Uri.encode(coin, ":")))); } catch (Exception ignored) {}
    }
    finish();
    overridePendingTransition(0, 0);
  }
}
