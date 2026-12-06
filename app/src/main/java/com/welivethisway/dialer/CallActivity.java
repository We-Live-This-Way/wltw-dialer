package com.welivethisway.dialer;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.TextView;

import org.linphone.core.Call;

/**
 * In-call screen for a VoIP call (Steps 3 + 4).
 *
 * Shows the WLTW skyline header with the logo, who Court is calling,
 * the call state, and a timer. End (or Back) hangs up and returns
 * to the queue, where the disposition panel comes up exactly like
 * after a system-dialer call.
 *
 * The call itself lives in VoipEngine; this screen only watches it.
 * If the far end hangs up first, the End/Error state finishes this
 * screen on its own.
 */
public class CallActivity extends Activity {

    public static final String EXTRA_BUSINESS = "business";
    public static final String EXTRA_PHONE = "phone";
    public static final String EXTRA_LINE = "line";

    private TextView tvState, tvTimer;
    private Button btnMute;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean finishingCall = false;
    private boolean muted = false;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            Call call = VoipEngine.getCurrentCall();
            int seconds = call == null ? 0 : call.getDuration();
            tvTimer.setText(String.format("%02d:%02d", seconds / 60, seconds % 60));
            handler.postDelayed(this, 1000);
        }
    };

    private final VoipEngine.CallStateListener listener = (state, message) -> {
        runOnUiThread(() -> onCallState(state, message));
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_call);

        String business = getIntent().getStringExtra(EXTRA_BUSINESS);
        String phone = getIntent().getStringExtra(EXTRA_PHONE);
        String line = getIntent().getStringExtra(EXTRA_LINE);

        ((TextView) findViewById(R.id.tvCallBusiness)).setText(
                business == null || business.isEmpty() ? "Unknown" : business);
        ((TextView) findViewById(R.id.tvCallPhone)).setText(phone == null ? "" : phone);
        ((TextView) findViewById(R.id.tvCallLine)).setText(
                line == null ? "" : "Calling from " + line);
        tvState = findViewById(R.id.tvCallState);
        tvTimer = findViewById(R.id.tvCallTimer);
        btnMute = findViewById(R.id.btnMute);

        tvState.setText("Dialing…");
        tvTimer.setText("00:00");

        btnMute.setOnClickListener(v -> {
            Call call = VoipEngine.getCurrentCall();
            if (call == null) return;
            muted = !muted;
            call.setMicrophoneMuted(muted);
            btnMute.setText(muted ? "Unmute" : "Mute");
        });
        findViewById(R.id.btnEndCall).setOnClickListener(v -> endAndFinish());

        VoipEngine.setCallStateListener(listener);
        handler.post(tick);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(tick);
        VoipEngine.setCallStateListener(null);
    }

    @Override
    public void onBackPressed() {
        // Back never strands a live call with no screen: it hangs up.
        endAndFinish();
    }

    private void onCallState(Call.State state, String message) {
        switch (state) {
            case OutgoingInit:
            case OutgoingProgress:
                tvState.setText("Dialing…");
                break;
            case OutgoingRinging:
            case OutgoingEarlyMedia:
                tvState.setText("Ringing…");
                break;
            case Connected:
            case StreamsRunning:
                tvState.setText("Connected");
                break;
            case Error:
                tvState.setText("Call failed"
                        + (message == null || message.isEmpty() ? "." : ": " + message));
                finishSoon();
                break;
            case End:
            case Released:
                tvState.setText("Call ended");
                finishSoon();
                break;
            default:
                tvState.setText(state.toString());
                break;
        }
    }

    /** Let Court see the final state for a beat, then go back. */
    private void finishSoon() {
        if (finishingCall) return;
        finishingCall = true;
        handler.postDelayed(this::finish, 900);
    }

    private void endAndFinish() {
        if (finishingCall) return;
        finishingCall = true;
        VoipEngine.endCall();
        finish();
    }
}
