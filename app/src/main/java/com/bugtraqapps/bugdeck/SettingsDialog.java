package com.bugtraqapps.bugdeck;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.app.AlertDialog;

import com.bugtraqapps.bugdeck.core.Fetcher;
import com.bugtraqapps.bugdeck.dork.DorkProviders;
import com.google.android.material.textfield.TextInputEditText;

/**
 * Credential storage for the credentialed dork providers.
 *
 * <p>Brave and Google keys are secrets, so they are kept in private
 * SharedPreferences rather than in a world-readable file or in the dork
 * provider's URL. Secrets are trimmed on read and write and are never logged:
 * logcat is not a secret store. The keyless engines (bing/ddg/mojeek/
 * startpage/searxng) need nothing here, which is why the tab works with a
 * fresh install.
 *
 * <p>EncryptedSharedPreferences (androidx.security:security-crypto) needs
 * AndroidKeyStore KeyGenParameterSpec, i.e. minSdk 23, while this app supports
 * API 21; adding it here would break those devices. Auto Backup is therefore
 * disabled in the manifest (plus backup rules that exclude this file) instead
 * of letting the preference file be copied to the cloud or a new phone.
 */
public final class SettingsDialog {

    private static final String PREFS = "bugdeck";
    private static final String K_BRAVE = "brave_api_key";
    private static final String K_GOOGLE = "google_api_key";
    private static final String K_CX = "google_cse_id";
    private static final String K_UA = "user_agent";
    private static final String K_TIMEOUT = "timeout_ms";
    private static final String K_UNIFIED_HOST = "unified_host";
    private static final String K_UNIFIED_TOKEN = "unified_token";

    private SettingsDialog() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String braveKey(Context c)  { return stored(c, K_BRAVE); }
    public static String googleKey(Context c) { return stored(c, K_GOOGLE); }
    public static String cseId(Context c)     { return stored(c, K_CX); }

    public static String userAgent(Context c) {
        String ua = stored(c, K_UA);
        return ua.isEmpty() ? Fetcher.DEFAULT_UA : ua;
    }

    public static int timeoutMs(Context c) {
        int t = prefs(c).getInt(K_TIMEOUT, 8000);
        return (t < 1000 || t > 120000) ? 8000 : t;
    }

    public static String unifiedHost(Context c) { return stored(c, K_UNIFIED_HOST); }
    public static String unifiedToken(Context c) { return stored(c, K_UNIFIED_TOKEN); }

    /**
     * Read and trim a stored value. No logging here or anywhere else in this
     * class: even a debug log line would leak the token to logcat readers.
     */
    private static String stored(Context c, String key) {
        String value = prefs(c).getString(key, "");
        return value == null ? "" : value.trim();
    }

    /**
     * Save the server address and token.
     *
     * <p>The Device tab and the Frida tab talk to the same server, so
     * they share one setting. A tab that connects to a server writes it
     * here, and a tab that opens reads it from here, so the two cannot
     * drift apart.
     */
    public static void saveUnified(Context c, String host, String token) {
        prefs(c).edit()
             .putString(K_UNIFIED_HOST, host == null ? "" : host.trim())
             .putString(K_UNIFIED_TOKEN, token == null ? "" : token.trim())
             .apply();
    }

    /** Push the saved cx into the core, which reads it from a static holder. */
    public static void applyToCore(Context c) {
        DorkProviders.CseIdHolder.cx = cseId(c);
    }

    public static void show(final MainActivity activity) {
        final SharedPreferences p = prefs(activity);
        final View v = LayoutInflater.from(activity).inflate(R.layout.dialog_settings, null);

        final TextInputEditText brave  = v.findViewById(R.id.set_brave);
        final TextInputEditText google = v.findViewById(R.id.set_google);
        final TextInputEditText cx     = v.findViewById(R.id.set_cx);
        final TextInputEditText ua     = v.findViewById(R.id.set_ua);

        brave.setText(stored(activity, K_BRAVE));
        google.setText(stored(activity, K_GOOGLE));
        cx.setText(stored(activity, K_CX));
        ua.setText(userAgent(activity));

        new AlertDialog.Builder(activity)
            .setTitle(R.string.settings)
            .setView(v)
            .setPositiveButton(android.R.string.ok, (d, which) -> {
                p.edit()
                 .putString(K_BRAVE, text(brave))
                 .putString(K_GOOGLE, text(google))
                 .putString(K_CX, text(cx))
                 .putString(K_UA, text(ua))
                 .apply();
                applyToCore(activity);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private static String text(TextInputEditText f) {
        CharSequence c = f.getText();
        return c == null ? "" : c.toString().trim();
    }
}
