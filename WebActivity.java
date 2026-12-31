package com.nodemax.app;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

/**
 * The main screen: the Grabix website and nothing else. The app opens only grabix.dealdecoderz.in here.
 * A payment page, a bank page or any other site opens in {@link PaymentActivity}, inside the app, so the
 * person never lands on a blank browser and cannot wander off to other sites from the main screen.
 */
public class WebActivity extends Activity {

    static final int BAR = 0xFF14202B;
    private static final int PICK = 21;
    private WebView web;
    private android.widget.FrameLayout root;
    private android.widget.LinearLayout offline;
    private boolean failed = false;
    private android.webkit.ValueCallback<Uri[]> picking;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable retry = new Runnable() {
        @Override
        public void run() {
            failed = false;
            web.reload();
        }
    };
    private String grabHost = "";

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        grabHost = host(BuildConfig.GRABIX_URL);

        // Android 13+: ask once so the "running" notice and payment alerts can show.
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0) {
            try {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 11);
            } catch (Throwable ignored) {
            }
        } else if (Build.VERSION.SDK_INT >= 33) {
            askBattery();
        } else if (Build.VERSION.SDK_INT < 29 && checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE") != 0) {
            requestPermissions(new String[]{"android.permission.WRITE_EXTERNAL_STORAGE"}, 12);   // old Android: to save files in Downloads
        }

        // Start the NodeMax node in the background (this screen is in the foreground, so Android allows it).
        try {
            NodeBoot.ensure(this);
        } catch (Throwable ignored) {
        }

        root = new android.widget.FrameLayout(this);
        root.setBackgroundColor(BAR);
        fitScreen(this, root);
        web = new WebView(this);
        web.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setUserAgentString(s.getUserAgentString() + " GrabixApp");

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.addJavascriptInterface(new Bridge(), "GrabixApp");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                return route(req.getUrl());
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                view.evaluateJavascript(SAVE_FILES, null);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(SAVE_FILES, null);
                CookieManager.getInstance().flush();
                if (!failed) {
                    ui.removeCallbacks(retry);
                    offline.setVisibility(View.GONE);
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, android.webkit.WebResourceError e) {
                if (req.isForMainFrame()) {
                    showOffline();
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest req, android.webkit.WebResourceResponse r) {
                if (req.isForMainFrame() && r.getStatusCode() >= 502 && r.getStatusCode() <= 504) {
                    showOffline();       // the server is restarting
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail d) {
                recreate();              // Android took the memory back: open the page again and do not crash
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message resultMsg) {
                // A "new tab" (window.open / target=_blank), used by Grabix for the payment page. Only when the
                // person pressed something: with many accounts the pages would otherwise open on top of each other.
                if (!gesture) {
                    return false;
                }
                final WebView tmp = new WebView(WebActivity.this);
                tmp.getSettings().setJavaScriptEnabled(true);
                tmp.setWebViewClient(new WebViewClient() {
                    private boolean done = false;

                    private void take(String url) {
                        if (done || url == null || url.startsWith("about:")) {
                            return;
                        }
                        done = true;
                        Uri u = Uri.parse(url);
                        if (isWeb(u)) {
                            openPayment(url);
                        } else {
                            openExternal(u);
                        }
                        try {
                            tmp.destroy();
                        } catch (Throwable ignored) {
                        }
                    }

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                        take(r.getUrl().toString());
                        return true;
                    }

                    @Override
                    public void onPageStarted(WebView v, String url, android.graphics.Bitmap f) {
                        take(url);
                    }
                });
                ((WebView.WebViewTransport) resultMsg.obj).setWebView(tmp);
                resultMsg.sendToTarget();
                return true;
            }

            @Override
            public boolean onShowFileChooser(WebView view, android.webkit.ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (picking != null) {
                    picking.onReceiveValue(null);
                }
                picking = cb;
                try {
                    // any file type: some phones do not know .json and would show it greyed out
                    startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE), PICK);
                } catch (Throwable e) {
                    picking = null;
                    return false;
                }
                return true;
            }
        });

        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String ua, String disp, String mime, long len) {
                download(url, ua, disp, mime);
            }
        });

        root.addView(web);
        buildOffline();
        setContentView(root);
        web.loadUrl(BuildConfig.GRABIX_URL);
        if (Build.VERSION.SDK_INT < 33) {
            askBattery();                // on Android 13+ it comes after the notification question
        }
    }

    /** Files the website makes itself (Excel, PDF, bills, backup) reach the app here; a web view cannot save them alone. */
    private static final String SAVE_FILES = "(function(){if(window.__gx||!window.GrabixApp)return;window.__gx=1;"
            + "var m={},mk=URL.createObjectURL;URL.createObjectURL=function(b){var u=mk.call(URL,b);if(b instanceof Blob){m[u]=b;setTimeout(function(){delete m[u]},120000)}return u};"
            + "var ck=HTMLAnchorElement.prototype.click;HTMLAnchorElement.prototype.click=function(){var b=m[this.href],n=this.download;if(!b||!n)return ck.call(this);"
            + "var r=new FileReader();r.onload=function(){GrabixApp.saveFile(n,b.type||'',String(r.result).split(',')[1]||'')};r.readAsDataURL(b)}})()";

    /** Android 15 draws the page behind the status and navigation bars, so keep it clear of them and of the keyboard. */
    static void fitScreen(Activity a, View v) {
        a.getWindow().setStatusBarColor(BAR);
        a.getWindow().setNavigationBarColor(BAR);
        v.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public android.view.WindowInsets onApplyWindowInsets(View x, android.view.WindowInsets in) {
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets s = in.getInsets(android.view.WindowInsets.Type.systemBars()
                            | android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
                    x.setPadding(s.left, s.top, s.right, s.bottom);
                    return android.view.WindowInsets.CONSUMED;
                }
                x.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
                return in.consumeSystemWindowInsets();
            }
        });
    }

    private void buildOffline() {
        offline = new android.widget.LinearLayout(this);
        offline.setOrientation(android.widget.LinearLayout.VERTICAL);
        offline.setGravity(android.view.Gravity.CENTER);
        offline.setBackgroundColor(BAR);
        offline.setClickable(true);
        android.widget.TextView t = new android.widget.TextView(this);
        t.setText("Cannot reach Grabix right now.\nIt opens by itself as soon as it is back.");
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(16);
        t.setGravity(android.view.Gravity.CENTER);
        t.setPadding(40, 0, 40, 40);
        android.widget.Button b = new android.widget.Button(this);
        b.setText("Try again");
        b.setAllCaps(false);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ui.removeCallbacks(retry);
                retry.run();
            }
        });
        offline.addView(t);
        offline.addView(b, new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        offline.setVisibility(View.GONE);
        root.addView(offline, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void showOffline() {
        failed = true;
        offline.setVisibility(View.VISIBLE);
        ui.removeCallbacks(retry);
        ui.postDelayed(retry, 5000);
    }

    /** Asked once: without it many phones stop the node when the screen is off. */
    private void askBattery() {
        try {
            android.content.SharedPreferences sp = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (BuildConfig.PLAY || sp.getBoolean("asked_battery", false) || pm == null || pm.isIgnoringBatteryOptimizations(getPackageName())) {
                return;
            }
            sp.edit().putBoolean("asked_battery", true).apply();
            startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        askBattery();
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == PICK && picking != null) {
            Uri[] got = null;
            if (result == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    got = new Uri[data.getClipData().getItemCount()];
                    for (int i = 0; i < got.length; i++) {
                        got[i] = data.getClipData().getItemAt(i).getUri();
                    }
                } else if (data.getData() != null) {
                    got = new Uri[]{data.getData()};
                }
            }
            picking.onReceiveValue(got);
            picking = null;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
    }

    /** false: a Grabix page, show it here. true: it was opened somewhere else. */
    private boolean route(Uri u) {
        if (isWeb(u)) {
            if (isGrab(u.getHost())) {
                return false;            // a Grabix page: show it here
            }
            openPayment(u.toString());   // Flipkart, a bank, any other site: open inside the app
            return true;
        }
        openExternal(u);                 // upi:, tel:, mailto:, intent: ... hand to the right app
        return true;
    }

    private void openPayment(String url) {
        try {
            startActivity(new Intent(this, PaymentActivity.class).putExtra("url", url));
        } catch (Throwable e) {
            openExternal(Uri.parse(url));
        }
    }

    private void openExternal(Uri u) {
        openApp(this, u);
    }

    /** upi:, tel:, intent: ... A web page may only start what is open to browsers, never a named part of an app. */
    static void openApp(Activity a, Uri u) {
        try {
            Intent i = "intent".equals(u.getScheme()) ? Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME) : new Intent(Intent.ACTION_VIEW, u);
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            i.setComponent(null);
            i.setSelector(null);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Throwable e) {
            Toast.makeText(a, "No app found to open this.", Toast.LENGTH_SHORT).show();
        }
    }

    private void download(String url, String ua, String disp, String mime) {
        try {
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) {
                r.addRequestHeader("Cookie", cookie);
            }
            r.addRequestHeader("User-Agent", ua);
            r.setMimeType(mime);
            String name = URLUtilGuess(url, disp, mime);
            r.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, name);
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.allowScanningByMediaScanner();
            ((DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE)).enqueue(r);
            Toast.makeText(this, "Downloading " + name, Toast.LENGTH_SHORT).show();
        } catch (Throwable e) {
            Toast.makeText(this, "Could not start the download.", Toast.LENGTH_SHORT).show();
        }
    }

    private static String URLUtilGuess(String url, String disp, String mime) {
        try {
            return android.webkit.URLUtil.guessFileName(url, disp, mime);
        } catch (Throwable e) {
            return "grabix-download";
        }
    }

    private boolean isGrab(String h) {
        return h != null && (h.equalsIgnoreCase(grabHost) || h.toLowerCase().endsWith("." + grabHost));
    }

    private static boolean isWeb(Uri u) {
        String s = u.getScheme();
        return "http".equals(s) || "https".equals(s);
    }

    private static String host(String url) {
        try {
            String h = Uri.parse(url).getHost();
            return h == null ? "" : h.toLowerCase();
        } catch (Throwable e) {
            return "";
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
        } else {
            moveTaskToBack(true);        // keep Grabix and the node running in the background
        }
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(retry);
        try {
            if (web != null) {
                ((ViewGroup) web.getParent()).removeView(web);
                web.destroy();
            }
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    /** The only thing the Grabix website can read from the app: this phone's node id, so alerts reach it. */
    private class Bridge {
        @JavascriptInterface
        public String deviceUid() {
            return NodeBoot.deviceUid(WebActivity.this);
        }

        /** Saves a file the website made (Excel, PDF, bills, backup) in the phone's Downloads folder. */
        @JavascriptInterface
        public void saveFile(String name, String mime, String b64) {
            String msg;
            try {
                byte[] d = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
                String n = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
                if (n.length() == 0 || n.startsWith(".")) {
                    n = "grabix-file" + n;
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    android.content.ContentValues v = new android.content.ContentValues();
                    v.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, n);
                    v.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime == null || mime.length() == 0 ? "application/octet-stream" : mime);
                    Uri u = getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    java.io.OutputStream o = getContentResolver().openOutputStream(u);
                    o.write(d);
                    o.close();
                } else {
                    java.io.File dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS);
                    dir.mkdirs();
                    java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(dir, n));
                    o.write(d);
                    o.close();
                }
                msg = "Saved in Downloads: " + n;
            } catch (Throwable e) {
                msg = "Could not save the file.";
            }
            final String m = msg;
            ui.post(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(WebActivity.this, m, Toast.LENGTH_LONG).show();
                }
            });
        }
    }
}
