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

    private WebView web;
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
        }

        // Start the NodeMax node in the background (this screen is in the foreground, so Android allows it).
        try {
            NodeBoot.ensure(this);
        } catch (Throwable ignored) {
        }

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
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message resultMsg) {
                // A "new tab" (window.open / target=_blank), used by Grabix for the payment page.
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
        });

        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String ua, String disp, String mime, long len) {
                download(url, ua, disp, mime);
            }
        });

        setContentView(web);
        web.loadUrl(BuildConfig.GRABIX_URL);
    }

    /** true: keep it in this screen. false is never returned here; we either load Grabix or hand off. */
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
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable e) {
            Toast.makeText(this, "No app found to open this.", Toast.LENGTH_SHORT).show();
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
    }
}
