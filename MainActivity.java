package com.nexav.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.provider.Settings;
import android.webkit.*;
import android.widget.Toast;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.*;

public class MainActivity extends Activity {
    private static final String HOST = "app.nexav.local";
    private WebView web;
    private PermissionRequest pending;
    private ValueCallback<Uri[]> fileCallback;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        web.setBackgroundColor(0xFF07080D);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        web.addJavascriptInterface(new Bridge(), "NexaNative");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (!HOST.equals(u.getHost())) return null;
                String p = u.getPath() == null || u.getPath().equals("/") ? "index.html" : u.getPath().substring(1);
                String type = p.endsWith(".html") ? "text/html" : p.endsWith(".js") ? "text/javascript"
                        : p.endsWith(".css") ? "text/css" : p.endsWith(".png") ? "image/png" : "text/plain";
                try {
                    InputStream in = getAssets().open(p);
                    return new WebResourceResponse(type, "utf-8", in);
                } catch (Exception e) {
                    return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", new HashMap<>(), null);
                }
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if (HOST.equals(r.getUrl().getHost())) return false;
                open(r.getUrl().toString());
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest r) {
                runOnUiThread(() -> {
                    if (!HOST.equals(r.getOrigin().getHost())) { r.deny(); return; }
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) grantMic(r);
                    else { pending = r; requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 2); }
                });
            }
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
                try { startActivityForResult(i, 3); } catch (Exception e) { fileCallback = null; return false; }
                return true;
            }
        });
        setContentView(web);
        List<String> need = new ArrayList<>();
        need.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33) need.add(Manifest.permission.POST_NOTIFICATIONS);
        requestPermissions(need.toArray(new String[0]), 1);
        web.loadUrl("https://" + HOST + "/index.html");
    }

    private void grantMic(PermissionRequest r) { r.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE}); }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] res) {
        if (code != 2 || pending == null) return;
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) grantMic(pending); else pending.deny();
        pending = null;
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code == 3 && fileCallback != null) {
            fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            fileCallback = null;
        }
    }

    // Back keeps the app running in the background
    @Override public void onBackPressed() { moveTaskToBack(true); }

    @Override protected void onDestroy() {
        stopService(new Intent(this, CallService.class));
        web.destroy();
        super.onDestroy();
    }

    private void open(String url) {
        String scheme = Uri.parse(url).getScheme();
        if (!"https".equals(scheme) && !"mailto".equals(scheme) && !"tel".equals(scheme) && !"sms".equals(scheme)) return;
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception e) { Toast.makeText(this, "No app found for this action", Toast.LENGTH_SHORT).show(); }
    }

    private void shareText(String subject, String text) {
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text);
        try { startActivity(Intent.createChooser(i, subject)); }
        catch (Exception e) { Toast.makeText(this, "Could not share", Toast.LENGTH_SHORT).show(); }
    }

    class Bridge {
        @JavascriptInterface public void startCall() { runOnUiThread(() -> {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                startForegroundService(new Intent(MainActivity.this, CallService.class));
        }); }
        @JavascriptInterface public void stopCall() { runOnUiThread(() -> stopService(new Intent(MainActivity.this, CallService.class))); }
        @JavascriptInterface public void openUrl(String u) { runOnUiThread(() -> open(u)); }
        @JavascriptInterface public void share(String t) { runOnUiThread(() -> shareText("Nexa V", t)); }
        @JavascriptInterface public boolean saveFile(String name, String mime, String text) {
            if (Build.VERSION.SDK_INT < 29) { runOnUiThread(() -> shareText(name, text)); return false; }
            try {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                try (OutputStream out = getContentResolver().openOutputStream(uri)) { out.write(text.getBytes("UTF-8")); }
                return true;
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "Could not save the file", Toast.LENGTH_SHORT).show());
                return false;
            }
        }
        @JavascriptInterface public void copy(String t) { runOnUiThread(() ->
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Nexa V", t))); }
        @JavascriptInterface public void notify(String title, String text) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("alert", "Alerts", NotificationManager.IMPORTANCE_HIGH));
            nm.notify((int) (System.currentTimeMillis() % 100000) + 2, new Notification.Builder(MainActivity.this, "alert")
                    .setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
                    .setSmallIcon(android.R.drawable.ic_dialog_info).setAutoCancel(true).build());
        }
        @JavascriptInterface public void battery() { runOnUiThread(() -> {
            try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
            catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
        }); }
    }
}
