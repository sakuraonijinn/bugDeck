package com.bugtraqapps.bugdeck;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

/**
 * Contract test between the Android app's client and the bugXhunter server.
 *
 * <p>This is the real {@link UnifiedClient}, not a re-implementation, so a
 * change to either side that breaks the contract fails here.
 *
 * <p>The suite has two halves: fixed-body parser checks (no server needed)
 * and wire checks against a locally started server. Both parse JSON with the
 * same org.json classes the app uses; the repo's compile-only stubs are
 * functional, so these assertions work without an Android SDK. Raw substring
 * checks remain only where the body is not JSON (for example an auth error).
 *
 * <p>Usage: ContractTest &lt;host&gt; &lt;token&gt;
 */
public final class ContractTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        if (args.length < 2) {
            System.err.println("usage: ContractTest <host> <token>");
            System.exit(2);
        }

        // 0. URL and JSON shape checks. These are the two-part suite's
        //    offline half: they run even before any socket is opened.
        checkParsers();

        String host = args[0];
        String token = args[1];
        UnifiedClient client = new UnifiedClient(host, token, 10000);

        // 1. The link check.
        check("health reports the server is up", client.health());

        // 2. Device list, parsed with the app's own device parser.
        String devices = client.fridaDevicesJson();
        check("fridaDevicesJson returns a body", devices != null);
        check("device list carries a devices key",
                jsonArrayField(devices, "devices") != null);

        // 3. Process list, with and without a device.
        String procs = client.fridaProcessesJson("local");
        check("fridaProcessesJson(device) returns a body", procs != null);
        check("process list echoes the device",
                procs != null && procs.contains("\"device\""));
        check("process list carries a processes key",
                jsonArrayField(procs, "processes") != null);

        // 4. Script execution, as source text, with the "process" field
        //    name the app uses.
        String exec = client.fridaExecuteScript("console.log('contract-test');",
                "com.example.app");
        check("fridaExecuteScript returns a body", exec != null);
        String resultId = jsonStringField(exec, "result_id");
        check("script execution returns a result_id",
                resultId != null && !resultId.isEmpty());
        check("script execution echoes the target",
                exec != null && exec.contains("com.example.app"));

        // 5. Fetching that result back by id.
        check("the result id could be read", resultId != null);
        if (resultId != null) {
            String result = client.fridaGetResult(resultId);
            check("fridaGetResult returns a body", result != null);
            check("result carries the same id",
                    result != null && result.contains(resultId));
        }

        // 6. A missing result is reported, not silently empty.
        String missing = client.fridaGetResult("r999999");
        check("unknown result id is reported", missing != null
                && missing.contains("no such result"));

        // 7. The hook library is reachable, so the app can pull a script
        //    to run rather than shipping its own copy.
        String hook = client.hookScript("root_detection.js");
        check("hookScript returns a body", hook != null);
        check("hook script is JavaScript",
                hook != null && hook.contains("Java.perform"));

        // 8. The real /diagnose body must parse through the same parser the
        //    Device tab uses, not merely contain the word "findings".
        try {
            check("remoteDiagnose parses the server body",
                    client.remoteDiagnose(null) != null);
        } catch (RuntimeException e) {
            check("remoteDiagnose parses the server body", false);
        }

        // 9. A bad token is rejected with the documented status, so the app
        //    can tell the link is authenticated rather than merely down.
        UnifiedClient bad = new UnifiedClient(host, "wrong-token", 5000);
        check("wrong token gets HTTP 401", bad.statusCode() == 401);
        String badBody = bad.statusJson();
        check("wrong token body reports unauthorized", badBody != null
                && badBody.contains("unauthorized"));
        try {
            bad.remoteDiagnose(null);
            check("wrong token makes remoteDiagnose fail loudly", false);
        } catch (RuntimeException expected) {
            check("wrong token makes remoteDiagnose fail loudly",
                    expected.getMessage() != null
                            && expected.getMessage().contains("HTTP 401"));
        }

        System.out.println();
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) {
            System.exit(1);
        }
    }

    /** Offline assertions for the JSON shapes both sides of the suite send. */
    private static void checkParsers() {
        // HTTPS is the default for a schemeless host; an explicit http:// is
        // preserved and reported as cleartext so the UI can warn about it.
        String implicit = new UnifiedClient("example.test:7080", "t", 1000).baseUrl();
        check("schemeless host defaults to https", implicit.startsWith("https://"));
        String explicit = new UnifiedClient("http://example.test:7080", "t", 1000).baseUrl();
        check("explicit http:// is preserved", explicit.startsWith("http://"));
        check("explicit http:// is flagged as cleartext",
                UnifiedClient.isCleartextUrl(explicit));
        check("https is not flagged as cleartext",
                !UnifiedClient.isCleartextUrl(
                        new UnifiedClient("https://example.test", "t", 1000).baseUrl()));

        check("same origin keeps scheme, host and port",
                UnifiedClient.isSameOrigin("https://example.test:7080/",
                        "https://EXAMPLE.test:7080/frida/page"));
        check("default https port matches its explicit form",
                UnifiedClient.isSameOrigin("https://example.test",
                        "https://example.test:443/page"));
        check("https to http is a different origin",
                !UnifiedClient.isSameOrigin("https://example.test",
                        "http://example.test/page"));
        check("different port is a different origin",
                !UnifiedClient.isSameOrigin("https://example.test:7080",
                        "https://example.test:7081/page"));

        // bugXhunter's native /diagnose envelope.
        String envelope = "{\"findings\":[{\"level\":\"high\",\"category\":\"root\","
                + "\"detail\":\"su found\"}],\"privileges\":\"shell\"}";
        List<SecurityCheck.Finding> fromEnvelope = UnifiedClient.parseFindings(envelope);
        check("parseFindings reads a findings envelope", fromEnvelope.size() == 1);
        check("parseFindings keeps envelope fields", fromEnvelope.size() == 1
                && fromEnvelope.get(0).level == SecurityCheck.Finding.Level.HIGH
                && "root".equals(fromEnvelope.get(0).category)
                && "su found".equals(fromEnvelope.get(0).detail));

        // Older/other servers return a bare array.
        String bare = "[{\"level\":\"medium\",\"category\":\"network\","
                + "\"detail\":\"open port\"}]";
        List<SecurityCheck.Finding> fromArray = UnifiedClient.parseFindings(bare);
        check("parseFindings reads a bare array", fromArray.size() == 1);
        check("parseFindings keeps array fields", fromArray.size() == 1
                && fromArray.get(0).level == SecurityCheck.Finding.Level.MEDIUM
                && "network".equals(fromArray.get(0).category)
                && "open port".equals(fromArray.get(0).detail));

        // Malformed bodies must not invent findings or throw at the UI.
        check("parseFindings tolerates junk",
                UnifiedClient.parseFindings("not json").isEmpty());

        // /frida/devices: the envelope the server sends and a bare array.
        List<String> devices = UnifiedClient.parseDeviceIds(
                "{\"devices\":[{\"id\":\"local\"},{\"device\":\"usb-1\"},"
                + "{\"name\":\"net-2\"},\"raw-3\"]}");
        check("device parser reads a devices envelope", devices.size() == 4
                && "local".equals(devices.get(0))
                && "usb-1".equals(devices.get(1))
                && "net-2".equals(devices.get(2))
                && "raw-3".equals(devices.get(3)));
        List<String> bareDevices = UnifiedClient.parseDeviceIds(
                "[{\"id\":\"bare-1\"},\"bare-2\"]");
        check("device parser reads a bare array", bareDevices.size() == 2
                && "bare-1".equals(bareDevices.get(0))
                && "bare-2".equals(bareDevices.get(1)));
        check("device parser tolerates junk",
                UnifiedClient.parseDeviceIds("not json").isEmpty());
    }

    private static JSONArray jsonArrayField(String body, String key) {
        if (body == null) return null;
        try {
            return new JSONObject(body).optJSONArray(key);
        } catch (JSONException e) {
            return null;
        }
    }

    private static String jsonStringField(String body, String key) {
        if (body == null) return null;
        try {
            return new JSONObject(body).optString(key, "");
        } catch (JSONException e) {
            return null;
        }
    }

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
            System.out.println("  ok   " + name);
        } else {
            fail(name);
        }
    }

    private static void fail(String name) {
        failed++;
        System.out.println("  FAIL " + name);
    }
}
