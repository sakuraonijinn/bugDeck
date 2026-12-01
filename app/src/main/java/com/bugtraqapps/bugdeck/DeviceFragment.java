package com.bugtraqapps.bugdeck;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Security posture tab.
 *
 * <p>Two modes:
 * <ul>
 *   <li><b>Local</b> — runs {@link SecurityCheck} on this device.</li>
 *   <li><b>Remote</b> — talks to a linked bugXhunter server and runs the
 *       same checks on an enrolled target device.</li>
 * </ul>
 *
 * <p>Remote mode needs a linked server with a working tunnel. If the server
 * is unlinked or unreachable, only local mode is available.
 */
public class DeviceFragment extends Fragment {

    private TextInputEditText serverInput;
    private TextInputEditText tokenInput;
    private TextView linkStatus;
    private Button scanLocalBtn;
    private Button scanRemoteBtn;
    private LinearLayout findingsList;
    private View remotePanel;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_device, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        serverInput = view.findViewById(R.id.deviceServer);
        tokenInput   = view.findViewById(R.id.deviceToken);
        linkStatus   = view.findViewById(R.id.deviceLinkStatus);
        scanLocalBtn = view.findViewById(R.id.scanLocal);
        scanRemoteBtn = view.findViewById(R.id.scanRemote);
        findingsList = view.findViewById(R.id.deviceFindings);
        remotePanel  = view.findViewById(R.id.deviceRemotePanel);

        String saved = SettingsDialog.unifiedHost(requireContext());
        String tok   = SettingsDialog.unifiedToken(requireContext());
        if (!saved.isEmpty()) serverInput.setText(saved);
        if (!tok.isEmpty())   tokenInput.setText(tok);

        // The fields are the way the operator points the app at a
        // server, so what is typed here has to be what the rest of the
        // app reads. Without this the fields were decorative: the
        // remote scan read a setting nothing ever wrote.
        serverInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(java.lang.CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(java.lang.CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) { saveServer(); }
        });
        tokenInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(java.lang.CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(java.lang.CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) { saveServer(); }
        });

        scanLocalBtn.setOnClickListener(v -> runLocalScan());
        scanRemoteBtn.setOnClickListener(v -> runRemoteScan());

        updateLinkStatus();
    }

    /** Persist the server fields, and refresh the link status. */
    private void saveServer() {
        if (serverInput == null || tokenInput == null) { return; }
        SettingsDialog.saveUnified(requireContext(),
                text(serverInput), text(tokenInput));
        updateLinkStatus();
    }

    private static String text(TextInputEditText field) {
        CharSequence c = field.getText();
        return c == null ? "" : c.toString().trim();
    }

    @Override
    public void onResume() {
        super.onResume();
        updateLinkStatus();
    }

    private void updateLinkStatus() {
        String host = serverInput != null ? text(serverInput) : "";
        String token = tokenInput != null ? text(tokenInput) : "";
        // Always keep the config panel visible so a fresh install can link.
        if (remotePanel != null) remotePanel.setVisibility(View.VISIBLE);
        // Fall back to persisted settings for the status/scan gate, but don't
        // hide the inputs — the user needs them to change or clear a link.
        String effectiveHost = host.isEmpty() ? SettingsDialog.unifiedHost(requireContext()) : host;
        String effectiveToken = token.isEmpty() ? SettingsDialog.unifiedToken(requireContext()) : token;
        if (!effectiveHost.isEmpty() && !effectiveToken.isEmpty()) {
            String effective = UnifiedClient.normalizeHost(effectiveHost);
            String status = getString(R.string.device_linked, effective);
            if (UnifiedClient.isCleartextUrl(effective)) {
                status = status + "\n" + getString(R.string.insecure_http_warning);
            }
            linkStatus.setText(status);
            scanRemoteBtn.setEnabled(true);
        } else {
            linkStatus.setText(R.string.device_unlinked);
            scanRemoteBtn.setEnabled(false);
        }
    }

    // ------------------------------------------------------------------
    // Local scan
    // ------------------------------------------------------------------

    private void runLocalScan() {
        scanLocalBtn.setEnabled(false);
        findingsList.removeAllViews();
        appendStatus(R.string.device_scanning);

        executor.execute(() -> {
            List<SecurityCheck.Finding> findings = SecurityCheck.run(requireContext());
            main.post(() -> {
                findingsList.removeAllViews();
                for (SecurityCheck.Finding f : findings) {
                    findingsList.addView(findingRow(f));
                }
                scanLocalBtn.setEnabled(true);
            });
        });
    }

    // ------------------------------------------------------------------
    // Remote scan
    // ------------------------------------------------------------------

    private void runRemoteScan() {
        // Read what is in the fields, falling back to the saved setting.
        // The fields are the source of truth, because that is where the
        // operator types the address.
        String host = text(serverInput);
        String token = text(tokenInput);
        if (host.isEmpty() || token.isEmpty()) {
            host = SettingsDialog.unifiedHost(requireContext());
            token = SettingsDialog.unifiedToken(requireContext());
        }
        if (host.isEmpty() || token.isEmpty()) {
            android.widget.Toast.makeText(requireContext(), R.string.device_link_first,
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        // Schemeless hosts use https; an explicit http:// is preserved and
        // already warned about in the link status above. One normalizer is
        // shared with the client and the Frida tab so the URLs cannot drift.
        // The lambda below needs effectively final values.
        final String serverUrl = UnifiedClient.normalizeHost(host);
        final String authToken = token;

        scanRemoteBtn.setEnabled(false);
        findingsList.removeAllViews();
        appendStatus(R.string.device_scanning_remote);

        executor.execute(() -> {
            try {
                UnifiedClient client = new UnifiedClient(serverUrl, authToken,
                        SettingsDialog.timeoutMs(requireContext()));
                List<SecurityCheck.Finding> findings =
                        client.remoteDiagnose(requireContext());
                main.post(() -> {
                    findingsList.removeAllViews();
                    if (findings.isEmpty()) {
                        appendStatus(R.string.device_remote_no_results);
                    } else {
                        for (SecurityCheck.Finding f : findings) {
                            findingsList.addView(findingRow(f));
                        }
                    }
                    scanRemoteBtn.setEnabled(true);
                });
            } catch (Exception e) {
                main.post(() -> {
                    findingsList.removeAllViews();
                    appendError(String.valueOf(e.getMessage()));
                    scanRemoteBtn.setEnabled(true);
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // UI helpers
    // ------------------------------------------------------------------

    private void appendStatus(int resId) {
        TextView tv = new TextView(requireContext());
        tv.setText(resId);
        tv.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        findingsList.addView(tv);
    }

    private void appendError(String msg) {
        TextView tv = new TextView(requireContext());
        tv.setTextColor(ContextCompat.getColor(requireContext(), R.color.verdict_vulnerable));
        tv.setText(getString(R.string.device_scan_error, msg));
        findingsList.addView(tv);
    }

    private View findingRow(SecurityCheck.Finding f) {
        MaterialCardView card = new MaterialCardView(requireContext());
        card.setCardElevation(1f);
        card.setRadius(8f);
        card.setStrokeWidth(1);
        card.setStrokeColor(colorFor(f.level));
        card.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        card.setPadding(16, 16, 16, 16);

        LinearLayout row = new LinearLayout(requireContext());
        row.setOrientation(LinearLayout.VERTICAL);

        TextView header = new TextView(requireContext());
        header.setText(String.format(Locale.US, "[%s] %s",
                f.level, f.category));
        header.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
        header.setTextColor(ContextCompat.getColor(requireContext(), colorFor(f.level)));
        row.addView(header);

        TextView detail = new TextView(requireContext());
        detail.setText(f.detail);
        detail.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        row.addView(detail);

        card.addView(row);
        return card;
    }

    private int colorFor(SecurityCheck.Finding.Level lvl) {
        switch (lvl) {
            case CRITICAL: return R.color.verdict_vulnerable;
            case HIGH:     return R.color.verdict_vulnerable;
            case MEDIUM:   return R.color.verdict_blocked;
            case LOW:      return R.color.verdict_skipped;
            default:       return R.color.verdict_clean;
        }
    }
}
