package com.unix.engineer;

import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

/**
 * Unix Engineer — native control shell (v0.1).
 *
 * Responsibilities of this first build:
 *   1. Device Owner kiosk (lock task) — locks the phone to this app.
 *   2. 3-app allowlist — this app + WhatsApp + Phone/Dialer only.
 *   3. SIM-lock — remembers the Unix SIM's ICCID; blocks the device if the SIM is swapped.
 *   4. Forces location ON and holds the location/phone permissions.
 *   5. Loads the Service Desk web UI (the engineer flow we already built) in a WebView.
 *
 * Dev escape during testing: press Volume-Down 5 times to leave kiosk.
 */
public class MainActivity extends Activity {

    private static final String PREFS = "unix_engineer";
    private static final String KEY_ICCID = "sim_iccid";

    // Apps allowed to run while the device is locked to the kiosk.
    private static final String[] LOCK_TASK_PACKAGES = new String[]{
            "com.unix.engineer",            // this app
            "com.whatsapp",                 // WhatsApp
            "com.whatsapp.w4b",             // WhatsApp Business
            "com.samsung.android.dialer",   // Samsung Phone
            "com.samsung.android.incallui",
            "com.google.android.dialer",
            "com.android.dialer",
            "com.android.incallui",
            "com.android.server.telecom"
    };

    private DevicePolicyManager dpm;
    private ComponentName admin;
    private int volDownCount = 0;
    private long lastVolDown = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        admin = new ComponentName(this, AdminReceiver.class);

        boolean isOwner = dpm != null && dpm.isDeviceOwnerApp(getPackageName());

        if (!isOwner) {
            // Installed but not yet provisioned as Device Owner.
            showMessage("Unix Engineer installed.\n\nNot yet provisioned.\n\n" +
                    "On the laptop run:\n\nadb shell dpm set-device-owner com.unix.engineer/.AdminReceiver\n\n" +
                    "then reopen this app.");
            return;
        }

        applyPolicies();

        // --- SIM lock check ---
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String stored = prefs.getString(KEY_ICCID, null);
        String current = readIccid();

        if (stored == null) {
            // First run as owner → enroll whatever SIM is in now as the Unix SIM.
            if (current != null) {
                prefs.edit().putString(KEY_ICCID, current).apply();
                stored = current;
            }
        }

        if (stored != null && (current == null || !current.equals(stored))) {
            showMessage("SIM CHANGED\n\nThis device is locked to the Unix SIM.\n" +
                    "Please contact Unix Stitch Machine.");
            // Stay in kiosk on the lock screen.
            startKiosk();
            return;
        }

        // --- Normal path: load the engineer web UI in a kiosk WebView ---
        WebView web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setGeolocationEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        // Keep normal pages inside the app, but let tel:/WhatsApp links open the
        // native Phone and WhatsApp apps (both allowed by the kiosk allowlist).
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleUrl(request.getUrl().toString());
            }
            @Override
            @SuppressWarnings("deprecation")
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrl(url);
            }
            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                // Public address (Cloudflare) has a trusted certificate and never lands here.
                // Office address: allow ONLY a certificate signed by our own Unix CA; refuse
                // anything else, so nobody on public Wi-Fi / mobile data can pose as the server.
                if (signedByUnixCa(error)) handler.proceed(); else handler.cancel();
            }
        });
        // Grant the Service Desk web UI access to the device GPS (the app itself
        // already holds the location permission and forces location services on).
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin,
                    GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                // Grant the web UI camera + microphone (for barcode scan, before/after video, face capture).
                runOnUiThread(new Runnable() {
                    public void run() { request.grant(request.getResources()); }
                });
            }
        });

        // Identify this device to the Service Desk so registration binds engineer <-> device.
        String androidId = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
        String url = getString(R.string.server_url);
        url += (url.contains("?") ? "&" : "?") + "device_id=" + androidId;
        web.loadUrl(url);
        setContentView(web, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        startKiosk();
    }

    /** Device Owner policies: kiosk allowlist, forced location, auto-granted permissions. */
    private void applyPolicies() {
        installServerCa();
        try {
            dpm.setLockTaskPackages(admin, LOCK_TASK_PACKAGES);
        } catch (Exception ignored) {}

        // Auto-grant the runtime permissions this app needs (no user prompts).
        try {
            dpm.setPermissionGrantState(admin, getPackageName(),
                    "android.permission.ACCESS_FINE_LOCATION",
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED);
            dpm.setPermissionGrantState(admin, getPackageName(),
                    "android.permission.READ_PHONE_STATE",
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED);
            dpm.setPermissionGrantState(admin, getPackageName(),
                    "android.permission.CAMERA",
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED);
            dpm.setPermissionGrantState(admin, getPackageName(),
                    "android.permission.RECORD_AUDIO",
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED);
        } catch (Exception ignored) {}

        // Force location services ON (Device Owner privilege).
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                dpm.setLocationEnabled(admin, true);
            }
        } catch (Exception ignored) {}
    }

    /** Install our internal server CA so https to the Service Desk is trusted — a valid secure context,
     *  which is what unlocks GPS + camera (barcode/video) in the WebView. */
    private void installServerCa() {
        try {
            InputStream is = getResources().openRawResource(R.raw.unix_ca);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096]; int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            is.close();
            byte[] ca = bos.toByteArray();
            if (!dpm.hasCaCertInstalled(admin, ca)) dpm.installCaCert(admin, ca);
        } catch (Exception ignored) {}
    }

    /** True only if the server certificate was issued by the bundled Unix Internal Root CA. */
    private boolean signedByUnixCa(SslError error) {
        try {
            if (error.getCertificate() == null) return false;
            X509Certificate leaf = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                leaf = error.getCertificate().getX509Certificate();
            } else {   // Android 7-9: the certificate bytes are in the saved state bundle
                byte[] der = android.net.http.SslCertificate.saveState(error.getCertificate()).getByteArray("x509-certificate");
                if (der != null) leaf = (X509Certificate) CertificateFactory.getInstance("X.509")
                        .generateCertificate(new java.io.ByteArrayInputStream(der));
            }
            if (leaf == null) return false;
            X509Certificate ca;
            try (InputStream is = getResources().openRawResource(R.raw.unix_ca)) {
                ca = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(is);
            }
            leaf.checkValidity();
            leaf.verify(ca.getPublicKey());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void startKiosk() {
        try {
            startLockTask();
        } catch (Exception ignored) {}
    }

    /** Read the SIM serial (ICCID). Works because this app is Device Owner. */
    private String readIccid() {
        try {
            TelephonyManager tm = (TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE);
            if (tm == null) return null;
            String iccid = tm.getSimSerialNumber();
            if (iccid == null || iccid.trim().isEmpty()) return null;
            return iccid.trim();
        } catch (Exception e) {
            return null;
        }
    }

    /** Open tel: in the dialer and WhatsApp links in the WhatsApp app; load everything else in-page. */
    private boolean handleUrl(String url) {
        if (url.startsWith("tel:")) {
            try { startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse(url))); }
            catch (Exception e) { toast("No phone app available"); }
            return true;
        }
        if (url.startsWith("whatsapp:") || url.contains("wa.me") || url.contains("api.whatsapp.com")) {
            if (!openWhatsApp(url)) toast("WhatsApp is not installed on this device");
            return true; // handled either way → never show a WebView error page
        }
        if (url.startsWith("sms:") || url.startsWith("mailto:")) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {}
            return true;
        }
        return false; // normal http(s) → load inside the WebView
    }

    private boolean openWhatsApp(String url) {
        for (String pkg : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                i.setPackage(pkg);
                startActivity(i);
                return true;
            } catch (Exception ignored) {}
        }
        return false;
    }

    private void toast(String m) {
        try { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); } catch (Exception ignored) {}
    }

    private void showMessage(String text) {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#17365D"));
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(18);
        tv.setPadding(48, 48, 48, 48);
        tv.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.gravity = Gravity.CENTER;
        root.addView(tv, lp);
        setContentView(root);
    }

    /** Dev escape: Volume-Down 5 times within 3s leaves kiosk (for testing only). */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            long now = System.currentTimeMillis();
            if (now - lastVolDown > 3000) volDownCount = 0;
            lastVolDown = now;
            volDownCount++;
            if (volDownCount >= 5) {
                volDownCount = 0;
                try {
                    stopLockTask();
                    Toast.makeText(this, "Kiosk unlocked (dev)", Toast.LENGTH_SHORT).show();
                } catch (Exception ignored) {}
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    /** Block the Back button from leaving the kiosk; let the WebView go back instead. */
    @Override
    public void onBackPressed() {
        View content = findViewById(android.R.id.content);
        if (content instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) content;
            if (vg.getChildCount() > 0 && vg.getChildAt(0) instanceof WebView) {
                WebView w = (WebView) vg.getChildAt(0);
                if (w.canGoBack()) { w.goBack(); return; }
            }
        }
        // Swallow back in kiosk mode.
    }
}
