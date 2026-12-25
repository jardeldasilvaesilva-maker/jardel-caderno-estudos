package io.github.jardeldasilvaesilva.cadernoestudos;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.util.Base64;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.JavascriptInterface;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private Uri cameraUri;
    private Button floatButton;
    private boolean pendingFloatStart = false;
    private static final int FILE_REQ = 1001;
    private static final int OVERLAY_REQ = 1002;
    private static final int NOTIF_REQ = 1003;


    private Intent pendingShareIntent;
    private boolean pageLoaded = false;
    private static final long SHARE_MAX_BYTES = 30L * 1024 * 1024;

    private String sharedFileName(Uri uri, String mime) {
        String name = null;
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) name = c.getString(i);
            }
        } catch (Exception ignored) {}
        if (name == null || name.trim().isEmpty())
            name = "compartilhado" + ("application/pdf".equals(mime) ? ".pdf" : ".jpg");
        return name;
    }

    private void deliverSharedFile(Uri uri) {
        new Thread(() -> {
            try {
                String mime = getContentResolver().getType(uri);
                if (mime == null) mime = "";
                if (!mime.startsWith("image/") && !"application/pdf".equals(mime)) {
                    runOnUiThread(() -> Toast.makeText(this,
                        "Formato não aceito. Compartilhe print, foto ou PDF.", Toast.LENGTH_LONG).show());
                    return;
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IOException("sem leitura");
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        if (out.size() > SHARE_MAX_BYTES) throw new IOException("grande demais");
                    }
                }
                String js = "window.__jardelSharedFile&&__jardelSharedFile("
                    + JSONObject.quote(sharedFileName(uri, mime)) + ","
                    + JSONObject.quote(mime) + ","
                    + JSONObject.quote(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)) + ")";
                runOnUiThread(() -> { if (web != null) web.evaluateJavascript(js, null); });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this,
                    "Não consegui abrir o arquivo compartilhado (máx. 30 MB).", Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private void handleShareIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) return;
        if (!pageLoaded) { pendingShareIntent = intent; return; }
        ArrayList<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) uris.addAll(list);
        } else {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null) uris.add(uri);
        }
        if (!uris.isEmpty()) {
            for (Uri uri : uris.subList(0, Math.min(uris.size(), 10))) deliverSharedFile(uri);
            return;
        }
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text != null && !text.trim().isEmpty()) {
            String subject = intent.getStringExtra(Intent.EXTRA_SUBJECT);
            String js = "window.__jardelSharedText&&__jardelSharedText("
                + JSONObject.quote(text) + "," + JSONObject.quote(subject == null ? "" : subject) + ")";
            if (web != null) web.evaluateJavascript(js, null);
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShareIntent(intent);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void refreshFloatButton() {
        if (floatButton == null) return;
        floatButton.setText(Settings.canDrawOverlays(this)
            ? "✏️ Ligar flutuante sobre outros apps"
            : "✏️ Flutuante: autorizar \"exibir sobre outros apps\"");
    }

    private void startFloating() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, NOTIF_REQ);
        }
        ContextCompat.startForegroundService(this, new Intent(this, OverlayService.class));
        Toast.makeText(this, "Flutuante ligado: toque no botão ✏️ sobre qualquer app.", Toast.LENGTH_LONG).show();
        moveTaskToBack(true);
    }

    private void onFloatButtonClicked() {
        if (Settings.canDrawOverlays(this)) {
            startFloating();
            return;
        }
        new AlertDialog.Builder(this)
            .setTitle("Rabiscar sobre outros apps")
            .setMessage("Para o botão flutuante aparecer por cima de vídeo, site ou questão, "
                + "o Android pede uma autorização uma única vez:\n\n"
                + "1. Toque em \"Autorizar\" aqui embaixo.\n"
                + "2. Na tela que abrir, ligue \"Permitir exibição sobre outros apps\" para o Jardel Notes.\n"
                + "3. Volte para cá — o flutuante liga sozinho.")
            .setPositiveButton("Autorizar", (d, w) -> {
                pendingFloatStart = true;
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
                try { startActivityForResult(intent, OVERLAY_REQ); }
                catch (Exception e) {
                    try { startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION), OVERLAY_REQ); }
                    catch (Exception ignored) {
                        Toast.makeText(this, "Abra Configurações > Apps > Jardel Notes > Exibir sobre outros apps.", Toast.LENGTH_LONG).show();
                    }
                }
            })
            .setNegativeButton("Agora não", null)
            .show();
    }

    @Override protected void onResume() {
        super.onResume();
        ApkUpdater.resumePending(this,(pct,st)->runOnUiThread(()->{ if(web!=null) web.evaluateJavascript("window.__apkUpd&&__apkUpd("+pct+",'"+st+"')",null); }));
        refreshFloatButton();
        if (pendingFloatStart && Settings.canDrawOverlays(this)) {
            pendingFloatStart = false;
            startFloating();
        }
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        web = new WebView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        floatButton = new Button(this);
        floatButton.setAllCaps(false);
        floatButton.setTextSize(16);
        floatButton.setTextColor(Color.WHITE);
        floatButton.setBackgroundColor(Color.rgb(8, 63, 58));
        floatButton.setGravity(Gravity.CENTER);
        floatButton.setOnClickListener(v -> onFloatButtonClicked());
        root.addView(floatButton, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(54)));
        root.addView(web, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        refreshFloatButton();
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                pageLoaded = true;
                if (pendingShareIntent != null) {
                    Intent share = pendingShareIntent; pendingShareIntent = null;
                    handleShareIntent(share);
                }
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                pick.addCategory(Intent.CATEGORY_OPENABLE);
                String[] accepts = params.getAcceptTypes();
                boolean docMode = false;
                if (accepts != null) for (String a : accepts) {
                    if (a != null && (a.contains("*/*") || a.contains("pdf") || a.contains("word") || a.contains("document"))) docMode = true;
                }
                if (docMode) {
                    pick.setType("*/*");
                    pick.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "application/pdf",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        "application/msword",
                        "image/jpeg", "image/png"});
                } else {
                    pick.setType("image/*");
                }
                Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                try {
                    File dir = new File(getCacheDir(), "fotos"); dir.mkdirs();
                    String name = "foto-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".jpg";
                    File photo = new File(dir, name); photo.createNewFile();
                    cameraUri = FileProvider.getUriForFile(MainActivity.this,
                        "io.github.jardeldasilvaesilva.cadernoestudos.fileprovider", photo);
                    camera.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
                    camera.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (IOException e) { cameraUri = null; }
                Intent chooser = Intent.createChooser(pick, docMode ? "Escolher documento" : "Escolher imagem");
                if (!docMode && cameraUri != null) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{camera});
                try { startActivityForResult(chooser, FILE_REQ); return true; }
                catch (Exception e) { fileCallback = null; return false; }
            }
        });
        web.setDownloadListener((url, ua, cd, mime, len) -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {}
        });
        web.addJavascriptInterface(new Object(){
            @JavascriptInterface public int apkVersionCode(){return ApkUpdater.versionCode(MainActivity.this);}
            @JavascriptInterface public void updateApk(String url){
                ApkUpdater.downloadAndInstall(MainActivity.this,url,(pct,st)->runOnUiThread(()->
                    web.evaluateJavascript("window.__apkUpd&&__apkUpd("+pct+",'"+st+"')",null)));}
        },"AndroidBridge");
        if (saved != null) web.restoreState(saved);
        else web.loadUrl("file:///android_asset/www/index.html");
        handleShareIntent(getIntent());
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req != FILE_REQ || fileCallback == null) return;
        Uri[] uris = null;
        if (result == RESULT_OK) {
            if (data != null && data.getData() != null) uris = new Uri[]{data.getData()};
            else if (cameraUri != null) uris = new Uri[]{cameraUri};
        }
        fileCallback.onReceiveValue(uris);
        fileCallback = null; cameraUri = null;
    }

    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }
    @Override public void onBackPressed() { if (web.canGoBack()) web.goBack(); else super.onBackPressed(); }
}
