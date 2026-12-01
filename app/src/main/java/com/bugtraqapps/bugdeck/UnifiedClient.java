package com.bugtraqapps.bugdeck;

import android.net.Uri;

import com.bugtraqapps.bugdeck.core.Fetcher;
import com.bugtraqapps.bugdeck.core.Origin;
import com.bugtraqapps.bugdeck.SecurityCheck;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.List;

/**
 * Thin HTTP client for bugXhunter server.
 *
 * <p>Talks to the same server the Unified tab uses, but adds a diagnostic
 * endpoint for remote posture checks. The server returns findings in the
 * same shape as {@link SecurityCheck.Finding} so the UI can render both
 * local and remote results identically.
 */
public final class UnifiedClient {

    /** Safe default used when the operator types only a host or host:port. */
    public static final String DEFAULT_PATH = "https://%s:%d";

    private final String baseUrl;
    private final String token;
    private final int timeoutMs;

    public UnifiedClient(String host, String token, int timeoutMs) {
        // host may already include scheme and port. Only add a scheme when
        // the operator did not type one: https is the default, while an
        // explicit http:// is preserved for local/legacy servers (the UI
        // shows a visible warning for those URLs).
        this.baseUrl = normalizeHost(host);
        this.token = token == null ? "" : token.trim();
        this.timeoutMs = timeoutMs;
    }

    /**
     * Trim a server address and add https:// when no scheme was typed.
     *
     * <p>Shared by the client and both tabs so the effective URL is the same
     * everywhere. Explicit http:// is deliberately left alone; it is an
     * operator opt-in, not a fallback.
     */
    public static String normalizeHost(String host) {
        String h = host == null ? "" : host.trim();
        return hasScheme(h) ? h : "https://" + h;
    }

    /** The effective URL, including the scheme actually used for requests. */
    public String baseUrl() { return baseUrl; }

    /**
     * True when the effective URL is cleartext. The UI uses this to show a
     * visible warning: the token and response bodies are unencrypted.
     */
    public static boolean isCleartextUrl(String url) {
        return startsWithIgnoreCase(url, "http://");
    }

    /** Convenience for callers that already hold a client. */
    public boolean usesCleartext() { return isCleartextUrl(baseUrl); }

    /**
     * Full-origin check for WebView navigation and redirect guards.
     *
     * <p>Host-only comparisons are not enough: a redirect from
     * {@code https://server/} to {@code http://server:8080/} would still be
     * treated as "the same server" while dropping the connection to TLS.
     */
    public static boolean isSameOrigin(String allowedBaseUrl, String candidateUrl) {
        return Origin.same(allowedBaseUrl, candidateUrl);
    }

    private static boolean hasScheme(String url) {
        return startsWithIgnoreCase(url, "http://")
                || startsWithIgnoreCase(url, "https://");
    }

    /** String.regionMatches works at minSdk 21; Locale-based helpers need care. */
    private static boolean startsWithIgnoreCase(String value, String prefix) {
        return value != null
                && value.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    // ------------------------------------------------------------------
    // Health / link checks
    // ------------------------------------------------------------------

    public boolean health() {
        Fetcher.Fetch f = Fetcher.get(baseUrl + "/health",
                new Fetcher.Opts().ua(Fetcher.DEFAULT_UA).timeout(timeoutMs));
        return f.ok() && f.status == 200;
    }

    public String statusJson() {
        Fetcher.Fetch f = Fetcher.get(baseUrl + "/status",
                new Fetcher.Opts().ua(Fetcher.DEFAULT_UA).timeout(timeoutMs)
                        .header("X-Auth-Token", token));
        return f.ok() ? f.body : null;
    }

    // ------------------------------------------------------------------
    // Remote posture — the new capability
    // ------------------------------------------------------------------

    /**
     * Run the posture check on a remote enrolled device.
     *
     * <p>The server implements GET /diagnose and returns either its native
     * envelope {@code {"findings":[...],"privileges":"..."}} or a bare array
     * of findings. Both shapes are accepted here.
     *
     * <p>Returns an empty list only when the server has no findings. A
     * transport failure or a non-200 response throws, so the UI can show the
     * real reason instead of silently reporting "no results" for an auth or
     * network failure. Never returns null.
     */
    public List<SecurityCheck.Finding> remoteDiagnose(android.content.Context ctx) {
        String url = baseUrl + "/diagnose";

        // The server exposes /diagnose as GET; Fetcher only does GET, which
        // matches the route exactly.
        Fetcher.Fetch f = Fetcher.get(url,
                new Fetcher.Opts().ua(Fetcher.DEFAULT_UA).timeout(timeoutMs)
                        .header("X-Auth-Token", token));
        if (!f.ok()) {
            throw new RuntimeException("diagnose request failed: " + f.failure);
        }
        if (f.status != 200) {
            throw new RuntimeException("diagnose failed: HTTP " + f.status);
        }
        return parseFindings(f.body);
    }

    /** HTTP status from /status, or 0 when the request never completed. */
    public int statusCode() {
        Fetcher.Fetch f = Fetcher.get(baseUrl + "/status",
                new Fetcher.Opts().ua(Fetcher.DEFAULT_UA).timeout(timeoutMs)
                        .header("X-Auth-Token", token));
        return f.ok() ? f.status : 0;
    }

        // ------------------------------------------------------------------
    // Frida control
    // ------------------------------------------------------------------

    /**
     * Get the status of the Frida server.
     * Returns a JSON string with frida server state, or null on failure.
     */
    public String fridaStatusJson() {
        Fetcher.Fetch f = Fetcher.get(baseUrl + "/frida/status",
                new Fetcher.Opts().ua(Fetcher.DEFAULT_UA).timeout(timeoutMs)
                        .header("X-Auth-Token", token));
        return f.ok() ? f.body : null;
    }

    /**
     * Start the Frida server on the target device.
     */
    public boolean fridaStart() {
        Fetcher.Fetch f = post(baseUrl + "/frida/start", "", new Fetcher.Opts()
                .ua(Fetcher.DEFAULT_UA).timeout(timeoutMs)
                .header("X-Auth-Token", token));
        return f.ok() && f.status == 200;
    }

    /**
     * Stop the Frida server.
     */
    public boolean fridaStop() {
        Fetcher.Fetch f = post(baseUrl + "/frida/stop", "", new Fetcher.Opts()
                .ua(Fetcher.DEFAULT_UA).timeout(timeoutMs)
                .header("X-Auth-Token", token));
        return f.ok() && f.status == 200;
    }

    /**
     * List devices connected to the Frida server.
     */
    public String fridaDevicesJson() {
        Fetcher.Fetch f = Fetcher.get(baseUrl + "/frida/devices",
                new Fetcher.Opts().ua(Fetcher.DEFAULT_UA).timeout(timeoutMs)
                        .header("X-Auth-Token", token));
        return f.ok() ? f.body : null;
    }

    /**
     * List processes running on a device.
     * @param deviceId The device identifier (usually "local" or a serial)
     */
    public String fridaProcessesJson(String deviceId) {
        String url = baseUrl + "/frida/processes";
        if (deviceId != null && !deviceId.trim().isEmpty()) {
            url += "?device=" + Uri.encode(deviceId.trim());
        }
        Fetcher.Fetch f = Fetcher.get(url,
                new Fetcher.Opts().ua(Fetcher.DEFAULT_UA).timeout(timeoutMs)
                        .header("X-Auth-Token", token));
        return f.ok() ? f.body : null;
    }

    /**
     * Execute a Frida script on a process on the local device.
     * @param script The JavaScript code to execute
     * @param process The target process name or PID
     * @return JSON result or null on failure
     */
    public String fridaExecuteScript(String script, String process) {
        return fridaExecuteScript(script, process, "local");
    }

    /**
     * Execute a Frida script on a process on a selected device.
     * @param script The JavaScript code to execute
     * @param process The target process name or PID
     * @param device The device id from /frida/devices, or "local"
     * @return JSON result or null on failure
     */
    public String fridaExecuteScript(String script, String process, String device) {
        try {
            JSONObject payload = new JSONObject();
            // The server takes "target" for the process and accepts the
            // script as source text, so both are sent. "device" selects
            // which Frida device the server runs it against.
            payload.put("target", process);
            payload.put("process", process);
            payload.put("script", script);
            payload.put("device", device == null || device.trim().isEmpty()
                    ? "local" : device.trim());
            Fetcher.Fetch f = post(baseUrl + "/frida/script", payload.toString(),
                    new Fetcher.Opts().ua(Fetcher.DEFAULT_UA).timeout(timeoutMs)
                            .header("X-Auth-Token", token));
            return f.ok() ? f.body : null;
        } catch (JSONException e) {
            return null;
        }
    }

    /**
     * Get the result of a previously executed Frida script.
     * @param resultId The ID returned from fridaExecuteScript
     */
    public String fridaGetResult(String resultId) {
        Fetcher.Fetch f = Fetcher.get(baseUrl + "/frida/results/" + Uri.encode(resultId),
                new Fetcher.Opts().ua(Fetcher.DEFAULT_UA).timeout(timeoutMs)
                        .header("X-Auth-Token", token));
        return f.ok() ? f.body : null;
    }

    /**
     * Fetch a script from the server's hook library.
     * @param name Hook name, with or without the .js suffix
     * @return The script source, or null on failure
     */
    public String hookScript(String name) {
        Fetcher.Fetch f = Fetcher.get(baseUrl + "/hooks/" + Uri.encode(name),
                new Fetcher.Opts().ua(Fetcher.DEFAULT_UA).timeout(timeoutMs)
                        .header("X-Auth-Token", token));
        if (!f.ok()) {
            return null;
        }
        try {
            JSONObject o = new JSONObject(f.body);
            return o.optString("script", null);
        } catch (JSONException e) {
            return null;
        }
    }

    /**
     * POST helper.
     */
    private static Fetcher.Fetch post(String url, String body, Fetcher.Opts opts) {
        return Fetcher.post(url, body, opts);
    }

    // ------------------------------------------------------------------
    // Parsing
    // ------------------------------------------------------------------

    static List<SecurityCheck.Finding> parseFindings(String raw) {
        List<SecurityCheck.Finding> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        try {
            Object parsed = new JSONTokener(raw).nextValue();
            JSONArray arr;
            if (parsed instanceof JSONObject) {
                // bugXhunter's /diagnose returns {"findings": [...], ...}.
                JSONObject envelope = (JSONObject) parsed;
                arr = envelope.optJSONArray("findings");
                if (arr == null) arr = envelope.optJSONArray("results");
            } else if (parsed instanceof JSONArray) {
                // Accept a bare array for older/other servers.
                arr = (JSONArray) parsed;
            } else {
                return out;
            }
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                Object item = arr.get(i);
                if (!(item instanceof JSONObject)) continue;
                JSONObject e = (JSONObject) item;
                String lvl = e.optString("level", "INFO").toUpperCase(java.util.Locale.US);
                SecurityCheck.Finding.Level level;
                try { level = SecurityCheck.Finding.Level.valueOf(lvl); }
                catch (IllegalArgumentException ex) { level = SecurityCheck.Finding.Level.INFO; }
                out.add(new SecurityCheck.Finding(
                        level,
                        e.optString("category", "unknown"),
                        e.optString("detail", "")
                ));
            }
        } catch (JSONException e) {
            // malformed response — return what we have, don't crash the UI
        }
        return out;
    }

    /**
     * Parse /frida/devices into spinner ids.
     *
     * <p>Accepts bugXhunter's {@code {"devices": [...]}} envelope and a bare
     * array, matching the two shapes the contract test checks. This lives in
     * the client rather than in the Fragment so the parser can be exercised
     * by the contract test without an Android device.
     */
    static List<String> parseDeviceIds(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        try {
            Object parsed = new JSONTokener(raw).nextValue();
            JSONArray arr;
            if (parsed instanceof JSONObject) {
                arr = ((JSONObject) parsed).optJSONArray("devices");
            } else if (parsed instanceof JSONArray) {
                arr = (JSONArray) parsed;
            } else {
                return out;
            }
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                Object item = arr.get(i);
                if (item instanceof JSONObject) {
                    JSONObject o = (JSONObject) item;
                    String id = o.optString("id",
                            o.optString("device", o.optString("name", "")));
                    if (!id.trim().isEmpty()) out.add(id.trim());
                } else if (item != null) {
                    out.add(String.valueOf(item));
                }
            }
        } catch (JSONException e) {
            // A body that is not a JSON device list is not a device list.
            out.clear();
        }
        return out;
    }
}

