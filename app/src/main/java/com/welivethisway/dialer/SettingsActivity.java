package com.welivethisway.dialer;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.TextView;

/**
 * Settings: CRM address, API key, campaign and status filters.
 * The API key is typed in once by Court and kept in the app's private
 * storage on the phone (SharedPreferences, MODE_PRIVATE). It is never
 * sent anywhere except to the CRM address entered here, and it is
 * never baked into the app. An About button here opens the About
 * screen (app version, CRM address, business contact).
 */
public class SettingsActivity extends Activity {

    private SharedPreferences prefs;
    private EditText etBaseUrl, etApiKey, etCampaign, etStatus;
    private EditText etSipUser, etSipPass, etSipDomain;
    private TextView tvStatus, tvVoipStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);

        etBaseUrl = findViewById(R.id.etBaseUrl);
        etApiKey = findViewById(R.id.etApiKey);
        etCampaign = findViewById(R.id.etCampaign);
        etStatus = findViewById(R.id.etStatus);
        tvStatus = findViewById(R.id.tvSettingsStatus);
        etSipUser = findViewById(R.id.etSipUser);
        etSipPass = findViewById(R.id.etSipPass);
        etSipDomain = findViewById(R.id.etSipDomain);
        tvVoipStatus = findViewById(R.id.tvVoipStatus);

        etBaseUrl.setText(prefs.getString("base_url", MainActivity.DEFAULT_BASE_URL));
        etApiKey.setText(prefs.getString("api_key", ""));
        etCampaign.setText(prefs.getString("campaign", MainActivity.DEFAULT_CAMPAIGN));
        etStatus.setText(prefs.getString("status", MainActivity.DEFAULT_STATUS));
        // SIP fields are pre-filled from storage, exactly like the
        // API key above: saving with a blank field would wipe it.
        etSipUser.setText(prefs.getString(VoipEngine.PREF_SIP_USER, ""));
        etSipPass.setText(prefs.getString(VoipEngine.PREF_SIP_PASS, ""));
        etSipDomain.setText(prefs.getString(VoipEngine.PREF_SIP_DOMAIN,
                VoipEngine.DEFAULT_SIP_DOMAIN));

        findViewById(R.id.btnSaveSettings).setOnClickListener(v -> saveSettings());
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnAbout).setOnClickListener(v ->
                startActivity(new Intent(this, AboutActivity.class)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Registration runs in the background; refresh the line
        // every time Court comes back to Settings.
        tvVoipStatus.setText(VoipEngine.getStatusText());
    }

    private void saveSettings() {
        String base = etBaseUrl.getText().toString().trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.isEmpty()) base = MainActivity.DEFAULT_BASE_URL;
        if (!base.startsWith("http://") && !base.startsWith("https://")) base = "https://" + base;
        String sipDomain = etSipDomain.getText().toString().trim();
        if (sipDomain.isEmpty()) sipDomain = VoipEngine.DEFAULT_SIP_DOMAIN;
        prefs.edit()
                .putString("base_url", base)
                .putString("api_key", etApiKey.getText().toString().trim())
                .putString("campaign", etCampaign.getText().toString().trim())
                .putString("status", etStatus.getText().toString().trim())
                .putString(VoipEngine.PREF_SIP_USER, etSipUser.getText().toString().trim())
                .putString(VoipEngine.PREF_SIP_PASS, etSipPass.getText().toString())
                .putString(VoipEngine.PREF_SIP_DOMAIN, sipDomain)
                .apply();
        etBaseUrl.setText(base);
        etSipDomain.setText(sipDomain);
        tvStatus.setText("Settings saved. The API key stays on this phone only.");
        // New SIP login saved: (re-)register right away and show
        // where it stands. The engine never throws out of this.
        VoipEngine.registerFromPrefs(this);
        tvVoipStatus.setText(VoipEngine.getStatusText());
    }
}
