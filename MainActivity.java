package app.dgvoice;
import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.webkit.*;
import org.json.JSONObject;
import java.io.IOException;

public class MainActivity extends Activity {
  static WebView web;
  private ValueCallback<Uri[]> pick;
  private static volatile boolean folderMode;
  private Uri out;
  private CancellationSignal finger;
  private static final java.util.Map<String, java.util.ArrayDeque<Uri>> sources = new java.util.HashMap<>();
  private java.io.OutputStream stream;
  static MainActivity current;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    current = this;
    boolean fresh = web == null;
    if (fresh) web = new WebView(new MutableContextWrapper(this));
    else ((MutableContextWrapper) web.getContext()).setBaseContext(this);
    if (web.getParent() != null) ((android.view.ViewGroup) web.getParent()).removeView(web);
    setContentView(web);
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setMediaPlaybackRequiresUserGesture(false);
    web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
    if (fresh) web.addJavascriptInterface(new Bridge(), "DGNative");
    web.setWebViewClient(new WebViewClient() {
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
        Uri u = r.getUrl();
        if (!"dgvoice.local".equals(u.getHost())) return null;
        String p = u.getPath().substring(1);
        if (p.isEmpty()) p = "index.html";
        String type = p.endsWith(".html") ? "text/html" : p.endsWith(".js") ? "application/javascript"
            : p.endsWith(".png") ? "image/png" : p.endsWith(".jpg") ? "image/jpeg" : "application/json";
        try { return new WebResourceResponse(type, "UTF-8", getAssets().open(p)); }
        catch (IOException e) { return null; }
      }
    });
    web.setWebChromeClient(new WebChromeClient() {
      @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
        if (pick != null) pick.onReceiveValue(null);
        pick = cb;
        if (folderMode) {
          folderMode = false;
          startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 3);
          return true;
        }
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, 1);
        return true;
      }
    });
    if (fresh) web.loadUrl("https://dgvoice.local/index.html");
    startForegroundService(new Intent(this, ShakeService.class));
  }

  @Override protected void onActivityResult(int code, int result, Intent data) {
    if (pick == null) return;
    if (code == 3) {
      java.util.List<Uri> found = new java.util.ArrayList<>();
      if (result == RESULT_OK && data != null)
        walk(data.getData(), android.provider.DocumentsContract.getTreeDocumentId(data.getData()), found);
      for (Uri u : found) remember(u);
      pick.onReceiveValue(found.toArray(new Uri[0]));
      pick = null;
      return;
    }
    if (code != 1) return;
    Uri[] out = null;
    if (result == RESULT_OK && data != null) {
      ClipData c = data.getClipData();
      if (c != null) {
        out = new Uri[c.getItemCount()];
        for (int i = 0; i < out.length; i++) out[i] = c.getItemAt(i).getUri();
      } else if (data.getData() != null) out = new Uri[]{data.getData()};
    }
    if (out != null) for (Uri u : out) remember(u);
    pick.onReceiveValue(out);
    pick = null;
  }

  // Retient l'origine de chaque fichier choisi pour pouvoir le supprimer après vérification
  private void remember(Uri u) {
    try (android.database.Cursor c = getContentResolver().query(u, new String[]{"_display_name", "_size"}, null, null, null)) {
      if (c == null || !c.moveToFirst()) return;
      String key = c.getString(0) + "|" + c.getLong(1);
      synchronized (sources) { sources.computeIfAbsent(key, k -> new java.util.ArrayDeque<>()).add(u); }
    } catch (Exception ignored) { }
  }

  private void walk(Uri tree, String id, java.util.List<Uri> found) {
    Uri kids = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
    try (android.database.Cursor c = getContentResolver().query(kids, new String[]{"document_id", "mime_type"}, null, null, null)) {
      while (c != null && c.moveToNext()) {
        if ("vnd.android.document/directory".equals(c.getString(1))) walk(tree, c.getString(0), found);
        else if (c.getString(1).startsWith("audio/")) found.add(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)));
      }
    }
  }

  @Override public void onBackPressed() { moveTaskToBack(true); }

  @Override protected void onDestroy() {
    // La page reste vivante : la lecture et les secousses continuent
    if (current == this && web != null) {
      ((android.view.ViewGroup) web.getParent()).removeView(web);
      ((MutableContextWrapper) web.getContext()).setBaseContext(getApplicationContext());
      current = null;
    }
    super.onDestroy();
  }

  private SharedPreferences prefs() { return getSharedPreferences("shake", MODE_PRIVATE); }

  class Bridge {
    @JavascriptInterface public boolean deleteSource(String name, String size) {
      Uri u;
      synchronized (sources) {
        java.util.ArrayDeque<Uri> q = sources.get(name + "|" + size);
        u = q == null ? null : q.poll();
      }
      if (u == null) return false;
      try { return android.provider.DocumentsContract.deleteDocument(getContentResolver(), u); }
      catch (Exception e) { return false; }
    }
    @JavascriptInterface public void folder() { folderMode = true; }
    @JavascriptInterface public void track(String name) { ShakeService.title = name; }
    @JavascriptInterface public void playing(boolean on) {
      ShakeService.playing = on;
      runOnUiThread(() -> startService(new Intent(getApplicationContext(), ShakeService.class)));
    }
    @JavascriptInterface public void auth(String title, boolean credential) {
      runOnUiThread(() -> {
        final MainActivity a = current;
        if (a == null) { reply(false); return; }
        if (finger != null) { finger.cancel(); finger = null; }
        // Déverrouillage : le capteur écoute directement, sans fenêtre
        if (!credential && title.startsWith("Déverrouiller")) {
          android.hardware.fingerprint.FingerprintManager fm = a.getSystemService(android.hardware.fingerprint.FingerprintManager.class);
          if (fm == null || !fm.hasEnrolledFingerprints()) { reply(false); return; }
          final CancellationSignal signal = new CancellationSignal();
          finger = signal;
          fm.authenticate(null, signal, 0, new android.hardware.fingerprint.FingerprintManager.AuthenticationCallback() {
            @Override public void onAuthenticationSucceeded(android.hardware.fingerprint.FingerprintManager.AuthenticationResult r) { reply(true); }
            @Override public void onAuthenticationError(int code, CharSequence text) { if (!signal.isCanceled()) reply(false); }
          }, null);
          return;
        }
        android.hardware.biometrics.BiometricPrompt.Builder b =
            new android.hardware.biometrics.BiometricPrompt.Builder(a).setTitle(title);
        if (credential) b.setDeviceCredentialAllowed(true);
        else b.setNegativeButton("Utiliser le PIN", a.getMainExecutor(), (d, w) -> reply(false));
        b.build().authenticate(new CancellationSignal(), a.getMainExecutor(),
            new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
              @Override public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult r) { reply(true); }
              @Override public void onAuthenticationError(int code, CharSequence text) { reply(false); }
            });
      });
    }
    private void reply(boolean ok) { if (web != null) web.evaluateJavascript("dgAuthDone(" + ok + ")", null); }
    @JavascriptInterface public boolean exportStart(String name, String type) {
      try {
        ContentValues v = new ContentValues();
        v.put("_display_name", name);
        v.put("mime_type", type);
        v.put("relative_path", "Music/DG VOICE");
        out = getContentResolver().insert(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v);
        stream = getContentResolver().openOutputStream(out);
        return true;
      } catch (Exception e) { return false; }
    }
    @JavascriptInterface public boolean exportChunk(String data) {
      try { stream.write(android.util.Base64.decode(data, 0)); return true; } catch (Exception e) { return false; }
    }
    @JavascriptInterface public boolean exportEnd(String sha) {
      if (out == null) return false;
      boolean ok = false;
      try {
        stream.close();
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        try (java.io.InputStream in = getContentResolver().openInputStream(out)) {
          byte[] buf = new byte[65536];
          for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
        }
        ok = String.format("%064x", new java.math.BigInteger(1, md.digest())).equals(sha);
      } catch (Exception ignored) { }
      if (!ok) getContentResolver().delete(out, null, null);
      out = null;
      return ok;
    }
    @JavascriptInterface public String config() {
      SharedPreferences p = prefs();
      try {
        return new JSONObject().put("on", p.getBoolean("on", false)).put("count", p.getInt("count", 2))
            .put("sens", p.getInt("sens", 50)).put("gap", p.getInt("gap", 1200))
            .put("running", ShakeService.running)
            .put("notif", true)
            .toString();
      } catch (org.json.JSONException e) { return "{}"; }
    }
    @JavascriptInterface public void configure(boolean on, int count, int sens, int gap, boolean test) {
      prefs().edit().putBoolean("on", on).putInt("count", count).putInt("sens", sens).putInt("gap", gap).apply();
      ShakeService.test = test;
      PowerManager pm = getSystemService(PowerManager.class);
      if (on && current != null && !pm.isIgnoringBatteryOptimizations(getPackageName()))
        current.startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
      Intent i = new Intent(MainActivity.this, ShakeService.class);
      startForegroundService(i);
    }
  }
}
