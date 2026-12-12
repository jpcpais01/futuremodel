package com.oazy.council;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;

/* Serves the widget's pictures (market tiles and charts) to the home screen by address. The rows then carry only
   a short link instead of the image itself, so the launcher can swap the whole list in one step, without
   reloading rows one by one (which made the list flicker and jump). Read-only; only files this app drew. */
public class WatchProvider extends ContentProvider {
  /* "<app id>.watch", so the full app and the standalone widget app can both be installed. */
  static String authority(Context c) { return c.getPackageName() + ".watch"; }

  static File dir(Context c) { File d = new File(c.getCacheDir(), "watch"); d.mkdirs(); return d; }

  /* Saves a picture once under its name and returns its address. */
  static Uri put(Context c, String name, Bitmap b) {
    File f = new File(dir(c), name);
    if (!f.exists()) {
      File tmp = new File(dir(c), name + ".tmp");
      try (FileOutputStream o = new FileOutputStream(tmp)) { b.compress(Bitmap.CompressFormat.PNG, 100, o); } catch (Exception ignored) {}
      tmp.renameTo(f);
    }
    return uri(c, name);
  }
  static boolean has(Context c, String name) { return new File(dir(c), name).exists(); }
  static Uri uri(Context c, String name) { return Uri.parse("content://" + authority(c) + "/" + name); }

  /* Old charts are dropped a few minutes after they are replaced. */
  static void prune(Context c, String prefix, String keep) {
    File[] fs = dir(c).listFiles(); if (fs == null) return;
    long now = System.currentTimeMillis();
    for (File f : fs) if (f.getName().startsWith(prefix) && !f.getName().equals(keep) && now - f.lastModified() > 180_000L) f.delete();
  }

  @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    String name = uri.getLastPathSegment();
    if (!"r".equals(mode) || name == null || !name.matches("[A-Za-z0-9_.\\-]+\\.png")) throw new FileNotFoundException();
    File f = new File(dir(getContext()), name);
    if (!f.exists()) throw new FileNotFoundException();
    return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
  }
  @Override public String getType(Uri uri) { return "image/png"; }
  @Override public boolean onCreate() { return true; }
  @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
  @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
  @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
  @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
