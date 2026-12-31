package com.nodemax.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Brings the NodeMax node up by itself, with no sign-in screen. The phone becomes a node automatically:
 * it joins with its own name and a number made from this phone, connects, and starts the background service.
 * If the server does not allow it (personal mode off), nothing happens and the Grabix screen still works.
 */
final class NodeBoot {
    private NodeBoot() {
    }

    static void ensure(final Context any) {
        final Context ctx = any.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
                    if (sp.getBoolean("user_off", false)) {
                        return;                       // the person turned the node off on purpose
                    }
                    String uid = deviceUid(ctx);
                    if (uid.length() < 8) {
                        return;
                    }
                    String mtoken = sp.getString("mtoken", "");
                    if (NodeService.running) {
                        if (mtoken.length() > 0 && sp.getString("fcm_token", "").length() == 0) {
                            pushSettings(ctx, mtoken);   // the Firebase keys may have been added after this phone joined
                        }
                        return;
                    }
                    if (mtoken.length() == 0) {
                        JSONObject jb = new JSONObject();
                        String name = clip(Build.MODEL);
                        String phone = synthPhone(uid);
                        jb.put("name", name);
                        jb.put("phone", phone);
                        jb.put("device_uid", uid);
                        jb.put("model", Build.MANUFACTURER + " " + Build.MODEL);
                        jb.put("sim", "unknown");
                        jb.put("confirm", true);
                        JSONObject jr = req(ctx, "POST", "/app/api/join", "", jb);
                        if (jr == null) {
                            return;                   // server off, or new phones not allowed: leave the node off
                        }
                        mtoken = jr.optString("token", "");
                        if (mtoken.length() == 0) {
                            return;
                        }
                        sp.edit().putString("mtoken", mtoken).putString("my_name", name).putString("my_phone", phone).apply();
                    }

                    JSONObject cb = new JSONObject();
                    cb.put("device_uid", uid);
                    cb.put("model", Build.MANUFACTURER + " " + Build.MODEL);
                    cb.put("android", Build.VERSION.RELEASE);
                    JSONObject cr = req(ctx, "POST", "/app/api/connect", mtoken, cb);
                    if (cr == null) {
                        return;
                    }
                    String panel = cr.optString("panel", "");
                    sp.edit().putString("panel", panel.length() > 0 ? panel : App.SERVER)
                            .putString("token", cr.optString("token")).putBoolean("enabled", true).apply();

                    pushSettings(ctx, mtoken);

                    Intent svc = new Intent(ctx, NodeService.class);
                    if (Build.VERSION.SDK_INT >= 26) {
                        ctx.startForegroundService(svc);
                    } else {
                        ctx.startService(svc);
                    }
                } catch (Throwable e) {
                    MainActivity.note(ctx, "node boot: " + e);
                }
            }
        }, "node-boot").start();
    }

    private static void pushSettings(Context ctx, String mtoken) {
        JSONObject me = req(ctx, "GET", "/app/api/me", mtoken, null);
        if (me != null) {
            Push.configure(ctx, me.optJSONObject("firebase"));
        }
    }

    /** A stable id for this phone and this app. Matches MainActivity.deviceUid, so the server sees one phone. */
    static String deviceUid(Context ctx) {
        try {
            String id = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ANDROID_ID);
            byte[] h = MessageDigest.getInstance("SHA-256").digest(("nodemax:" + id).getBytes("UTF-8"));
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                b.append(String.format(Locale.US, "%02x", h[i]));
            }
            return b.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    /** A fixed 10-digit number made from this phone, so it can join without anyone typing one. */
    private static String synthPhone(String uid) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(uid.getBytes("UTF-8"));
            StringBuilder b = new StringBuilder("9");
            for (int i = 0; i < 9; i++) {
                b.append((h[i] & 0xff) % 10);
            }
            return b.toString();
        } catch (Throwable e) {
            return "9000000000";
        }
    }

    private static String clip(String s) {
        s = s == null ? "" : s.trim();
        if (s.length() < 2) {
            s = "Grabix phone";
        }
        return s.length() > 40 ? s.substring(0, 40) : s;
    }

    private static JSONObject req(Context ctx, String method, String path, String bearer, JSONObject body) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(App.SERVER + path).openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(12000);
            c.setReadTimeout(25000);
            if (bearer != null && bearer.length() > 0) {
                c.setRequestProperty("Authorization", "Bearer " + bearer);
            }
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                OutputStream os = c.getOutputStream();
                try {
                    os.write(body.toString().getBytes("UTF-8"));
                } finally {
                    os.close();
                }
            }
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) {
                return null;
            }
            String raw = NodeService.readAll(c.getInputStream());
            return raw.trim().startsWith("{") ? new JSONObject(raw) : null;
        } catch (Throwable e) {
            return null;
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }
}
