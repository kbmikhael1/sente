package ug.sente.app;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Telephony;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Sente for Android: the same Sente as on the web (its screens load from the GitHub site, so updates arrive as before),
 * plus one thing a web page can't do: read MoMo, Airtel and bank SMS straight from the phone.
 */
public class MainActivity extends Activity {
    static final String HOME = "https://kbmikhael1.github.io/sente/";
    static final String HOST = "kbmikhael1.github.io";
    static final String PATH = "/sente";
    private static final int ASK_SMS = 7;
    private static final int PICK_FILE = 8;

    private static volatile MainActivity live;
    private WebView web;
    /** The page now showing. The bridge only answers Sente's own pages. */
    private volatile String pageUrl = "";
    private ValueCallback<Uri[]> picker;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (isSente(u)) return false;
                // Anything else (the setup guide's links, Google, a bank) opens in the phone's browser, not inside Sente.
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (ActivityNotFoundException ignored) {}
                return true;
            }

            @Override
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) { pageUrl = url == null ? "" : url; }

            @Override
            public void onPageFinished(WebView v, String url) { pageUrl = url == null ? "" : url; }
        });
        web.setWebChromeClient(new WebChromeClient() {
            // "Restore from backup file" needs a file picker.
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (picker != null) picker.onReceiveValue(null);
                picker = cb;
                try {
                    startActivityForResult(params.createIntent(), PICK_FILE);
                } catch (ActivityNotFoundException e) {
                    picker = null;
                    return false;
                }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "SenteAndroid");
        setContentView(web);
        if (saved != null) web.restoreState(saved);
        else web.loadUrl(HOME);
    }

    static boolean isSente(Uri u) {
        return u != null && "https".equals(u.getScheme()) && HOST.equals(u.getHost())
                && u.getPath() != null && (u.getPath().equals(PATH) || u.getPath().startsWith(PATH + "/"));
    }

    private boolean onSente() { return isSente(Uri.parse(pageUrl)); }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    protected void onResume() {
        super.onResume();
        live = this;
        tellPage();
    }

    @Override
    protected void onPause() {
        live = null;
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        // Sente handles Back itself (closing a sheet or page); only leave when it has nothing left to close.
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    /** Lets an open Sente know new messages are waiting. */
    static void tellPage() {
        final MainActivity a = live;
        if (a == null) return;
        a.runOnUiThread(() -> a.web.evaluateJavascript("window.senteSms&&window.senteSms()", null));
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == ASK_SMS) web.evaluateJavascript("window.senteSms&&window.senteSms('permission')", null);
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == PICK_FILE && picker != null) {
            picker.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            picker = null;
        }
    }

    private boolean hasSms() {
        return checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    /** What Sente's page can ask the phone for. Each call answers only Sente's own pages. */
    final class Bridge {
        @JavascriptInterface
        public String version() { return "1"; }

        @JavascriptInterface
        public boolean hasSmsPermission() { return onSente() && hasSms(); }

        @JavascriptInterface
        public void askSmsPermission() {
            if (!onSente()) return;
            runOnUiThread(() -> requestPermissions(new String[]{Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS}, ASK_SMS));
        }

        /** Messages caught since Sente last saved them: [{id, text, at}]. */
        @JavascriptInterface
        public String peekMessages() { return onSente() ? SmsStore.peek(MainActivity.this) : "[]"; }

        /** Sente has saved everything up to lastId: drop it from the queue. */
        @JavascriptInterface
        public void ackMessages(long lastId) { if (onSente()) SmsStore.ack(MainActivity.this, lastId); }

        /** Money messages already in the phone's inbox since sinceMs, oldest first: [{text, at}]. */
        @JavascriptInterface
        public String readInbox(long sinceMs) {
            JSONArray out = new JSONArray();
            if (!onSente() || !hasSms()) return out.toString();
            String[] cols = {Telephony.Sms.BODY, Telephony.Sms.DATE};
            try (Cursor c = getContentResolver().query(Telephony.Sms.Inbox.CONTENT_URI, cols,
                    Telephony.Sms.DATE + " >= ? AND " + Telephony.Sms.BODY + " LIKE ?",
                    new String[]{String.valueOf(sinceMs), "%UGX%"}, Telephony.Sms.DATE + " ASC")) {
                if (c == null) return out.toString();
                while (c.moveToNext() && out.length() < 5000) {
                    String body = c.getString(0);
                    if (!SmsStore.isMoney(body)) continue;
                    JSONObject o = new JSONObject();
                    o.put("text", body);
                    o.put("at", SmsStore.iso(c.getLong(1)));
                    out.put(o);
                }
            } catch (Exception e) {
                return "[]";
            }
            return out.toString();
        }

        /** Saves a backup or spreadsheet file to the phone's Downloads folder. Returns true when it's saved. */
        @JavascriptInterface
        public boolean saveFile(String name, String mime, String text) {
            if (!onSente() || name == null || text == null) return false;
            String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.DISPLAY_NAME, safe);
                    v.put(MediaStore.Downloads.MIME_TYPE, mime == null ? "application/octet-stream" : mime);
                    ContentResolver r = getContentResolver();
                    Uri u = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (u == null) return false;
                    try (OutputStream os = r.openOutputStream(u)) {
                        if (os == null) return false;
                        os.write(bytes);
                    }
                } else {
                    // Older Android: Sente's own folder (Android/data/ug.sente.app/files/Download), no extra permission needed.
                    File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                    if (dir == null) return false;
                    try (FileOutputStream os = new FileOutputStream(new File(dir, safe))) { os.write(bytes); }
                }
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "Saved " + safe + " to Downloads", Toast.LENGTH_SHORT).show());
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }
}
