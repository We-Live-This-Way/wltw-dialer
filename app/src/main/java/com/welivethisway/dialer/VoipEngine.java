package com.welivethisway.dialer;

import android.content.Context;
import android.content.SharedPreferences;

import org.linphone.core.Account;
import org.linphone.core.AccountParams;
import org.linphone.core.Address;
import org.linphone.core.AuthInfo;
import org.linphone.core.Call;
import org.linphone.core.Core;
import org.linphone.core.CoreListenerStub;
import org.linphone.core.Factory;
import org.linphone.core.RegistrationState;
import org.linphone.core.TransportType;

/**
 * VoIP engine (Linphone SDK) — Step 2: SIP registration.
 *
 * One Core for the whole app process, started from MainActivity.
 * Settings holds the VoIP.ms SIP login (username / password /
 * domain); Court types it in there — nothing is hardcoded here.
 *
 * The engine never throws out of its public methods: a Linphone
 * failure is reported through getStatusText() instead, so a VoIP
 * problem can never break the dialer itself.
 *
 * Transport defaults to TLS: Court's VoIP.ms sub-account
 * (145572_561) is a TLS one. If registration fails on TLS, the
 * fallback to try is UDP — that switch is not in the UI yet.
 */
public class VoipEngine {

    static final String PREF_SIP_USER = "sip_user";
    static final String PREF_SIP_PASS = "sip_pass";
    static final String PREF_SIP_DOMAIN = "sip_domain";
    static final String DEFAULT_SIP_DOMAIN = "voip.ms";

    private static Core core;
    private static android.content.Context appContext;
    private static RegistrationState lastState = RegistrationState.None;
    private static String lastMessage = "";
    private static String lastIdentity = "";
    private static boolean configured = false;

    // --- calling (Step 3) ---

    /** Delivered on a Linphone thread — the Activity must post to the UI thread. */
    public interface CallStateListener {
        void onCallState(Call.State state, String message);
    }

    private static Call currentCall;
    private static CallStateListener callListener;

    public static synchronized void setCallStateListener(CallStateListener l) {
        callListener = l;
    }

    public static synchronized Call getCurrentCall() {
        return currentCall;
    }

    private VoipEngine() {}

    /** Start the Linphone Core once, if it is not running yet. */
    public static synchronized void ensureStarted(Context context) {
        if (core != null) return;
        try {
            Factory.instance().setDebugMode(true, "WLTW-Dialer");
            // Wiki: you MUST pass the application context here.
            appContext = context.getApplicationContext();
            core = Factory.instance().createCore(
                    null, null, appContext);
            core.addListener(new CoreListenerStub() {
                @Override
                public void onAccountRegistrationStateChanged(
                        Core c, Account account,
                        RegistrationState state, String message) {
                    lastState = state;
                    lastMessage = message == null ? "" : message;
                }

                @Override
                public void onCallStateChanged(
                        Core c, Call call, Call.State state, String message) {
                    if (state == Call.State.End || state == Call.State.Released
                            || state == Call.State.Error) {
                        currentCall = null;
                        if (appContext != null) stopCallService(appContext);
                    }
                    CallStateListener l;
                    synchronized (VoipEngine.class) { l = callListener; }
                    if (l != null) l.onCallState(state, message == null ? "" : message);
                }
            });
            core.start();
        } catch (Throwable t) {
            // Never break the dialer over VoIP init.
            core = null;
            lastState = RegistrationState.None;
            lastMessage = "Engine failed to start: " + t.getMessage();
        }
    }

    /**
     * (Re-)register using the SIP login in Settings. Safe to call
     * when nothing is configured yet — it then just reports
     * "Not configured" and removes any stale account.
     */
    public static synchronized void registerFromPrefs(Context context) {
        ensureStarted(context);
        if (core == null) return;
        SharedPreferences prefs = context.getSharedPreferences(
                MainActivity.PREFS, Context.MODE_PRIVATE);
        String user = prefs.getString(PREF_SIP_USER, "").trim();
        String pass = prefs.getString(PREF_SIP_PASS, "");
        String domain = prefs.getString(PREF_SIP_DOMAIN, DEFAULT_SIP_DOMAIN).trim();
        if (domain.isEmpty()) domain = DEFAULT_SIP_DOMAIN;

        // Drop any previous account first, so a credential change
        // never leaves a stale registration behind.
        try {
            Account old = core.getDefaultAccount();
            if (old != null) core.removeAccount(old);
        } catch (Throwable ignored) {}

        configured = false;
        lastIdentity = "";
        if (user.isEmpty() || pass.isEmpty()) {
            lastState = RegistrationState.None;
            lastMessage = "";
            return;
        }

        try {
            Factory factory = Factory.instance();
            Address identity = factory.createAddress("sip:" + user + "@" + domain);
            Address server = factory.createAddress("sip:" + domain);
            if (identity == null || server == null) {
                lastMessage = "Bad SIP address for " + user + "@" + domain;
                return;
            }
            AuthInfo auth = factory.createAuthInfo(
                    user, null, pass, null, null, domain);
            core.addAuthInfo(auth);

            AccountParams params = core.createAccountParams();
            params.setIdentityAddress(identity);
            params.setServerAddress(server);
            params.setTransport(TransportType.Tls);
            params.setRegisterEnabled(true);
            params.setExpires(3600);
            Account account = core.createAccount(params);
            if (account == null) {
                lastMessage = "Could not create the SIP account.";
                return;
            }
            core.addAccount(account);
            core.setDefaultAccount(account);
            configured = true;
            lastIdentity = user + "@" + domain;
            lastState = RegistrationState.Progress;
            lastMessage = "";
        } catch (Throwable t) {
            lastState = RegistrationState.Failed;
            lastMessage = t.getMessage() == null ? "Registration error." : t.getMessage();
        }
    }

    /** One-line status for the Settings screen. */
    public static synchronized String getStatusText() {
        if (core == null) {
            return "VoIP engine not started"
                    + (lastMessage.isEmpty() ? "." : ": " + lastMessage);
        }
        if (!configured) {
            return "Not configured — enter your VoIP.ms SIP login below.";
        }
        switch (lastState) {
            case Ok:
                return "Registered on " + lastIdentity + " — ready to call.";
            case Progress:
                return "Registering " + lastIdentity + "…";
            case Failed:
                return "Registration failed"
                        + (lastMessage.isEmpty() ? "." : ": " + lastMessage)
                        + " (If TLS keeps failing, UDP is the fallback to try.)";
            default:
                return "VoIP: " + lastState + " for " + lastIdentity + ".";
        }
    }

    public static synchronized boolean isRegistered() {
        return configured && lastState == RegistrationState.Ok;
    }

    static synchronized Core getCore() {
        return core;
    }

    // ---------- calling (Step 3) ----------

    /**
     * Place a SIP call to a US number. digits10 is the 10-digit
     * number (Lead.normalizePhone). Returns the Call, or null when
     * the call could not be started (not registered, no engine,
     * bad number) — the caller shows getCallError() then.
     * The recipient sees the VoIP number the account is registered
     * with (561 or 850, whichever SIP login is in Settings).
     */
    public static synchronized Call placeCall(Context context, String digits10) {
        lastCallError = "";
        if (core == null) {
            lastCallError = "VoIP engine is not running.";
            return null;
        }
        if (!isRegistered()) {
            lastCallError = "VoIP is not registered — check the SIP login in Settings.";
            return null;
        }
        if (digits10 == null || digits10.length() != 10) {
            lastCallError = "That number is not a 10-digit US number.";
            return null;
        }
        String domain = context.getSharedPreferences(
                MainActivity.PREFS, Context.MODE_PRIVATE)
                .getString(PREF_SIP_DOMAIN, DEFAULT_SIP_DOMAIN).trim();
        if (domain.isEmpty()) domain = DEFAULT_SIP_DOMAIN;
        try {
            startCallService(context);
            // E.164 for the PSTN leg via VoIP.ms.
            Call call = core.invite("sip:1" + digits10 + "@" + domain);
            if (call == null) {
                lastCallError = "The call could not be started.";
                stopCallService(context);
                return null;
            }
            currentCall = call;
            return call;
        } catch (Throwable t) {
            lastCallError = t.getMessage() == null
                    ? "The call could not be started." : t.getMessage();
            stopCallService(context);
            return null;
        }
    }

    private static String lastCallError = "";

    public static synchronized String getCallError() {
        return lastCallError;
    }

    /** End the current call, if any. Safe to call with no call up. */
    public static synchronized void endCall() {
        try {
            if (currentCall != null) currentCall.terminate();
        } catch (Throwable ignored) {}
        currentCall = null;
    }

    /**
     * Keep the Core alive while a call is up: Linphone's own
     * CoreService as a foreground service, so Android does not
     * kill the app (and the call) when the screen sleeps. Started
     * on the first call, stopped when the last call ends. All
     * failures are swallowed — a service problem must not break
     * a call that is already up.
     */
    private static void startCallService(Context context) {
        try {
            android.content.Intent i = new android.content.Intent(
                    context.getApplicationContext(),
                    org.linphone.core.tools.service.CoreService.class);
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                context.getApplicationContext().startForegroundService(i);
            } else {
                context.getApplicationContext().startService(i);
            }
        } catch (Throwable ignored) {}
    }

    private static void stopCallService(Context context) {
        try {
            android.content.Intent i = new android.content.Intent(
                    context.getApplicationContext(),
                    org.linphone.core.tools.service.CoreService.class);
            context.getApplicationContext().stopService(i);
        } catch (Throwable ignored) {}
    }
}
