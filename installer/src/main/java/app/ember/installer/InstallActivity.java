package app.ember.installer;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * Installs Ember: reads the newest release (GET /api/app/version, as Ember's
 * own updater does), downloads it, checks its SHA-256, and installs it
 * through a PackageInstaller session. Installed that way (not by opening a
 * downloaded APK), Ember isn't under Android's "restricted settings", so its
 * autopilot can be switched on. On Android 7 to 12 it opens the file in
 * Android's installer instead (see classic()). An Ember already installed the restricted
 * way keeps the restriction through updates (Android 13 and 14), so it's
 * removed first, with the person's OK. When done: Open Ember, and remove this
 * installer.
 */
public class InstallActivity extends Activity {
    private static final String TAG = "EmberInstaller";
    private static final String EMBER = "app.ember.tv";
    // PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE / _DOWNLOADED_FILE (API 33).
    private static final int SOURCE_LOCAL_FILE = 4;
    private static final int SOURCE_DOWNLOADED_FILE = 3;

    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView title, message;
    private ProgressBar progress;
    private Button primary, secondary;
    private boolean working = false;
    /** We asked Android to remove an old copy: once it's gone, install. */
    private boolean installAfterRemoval = false;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(layout());
        handleResult(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleResult(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Back from removing the old Ember, or from Android's install screens.
        if (working) return;
        // The old copy is gone: on to installing, no second press.
        if (installAfterRemoval && installedEmber() == null) {
            installAfterRemoval = false;
            install();
            return;
        }
        installAfterRemoval = false;
        refresh();
    }

    // ---- what to show ----------------------------------------------------

    private void refresh() {
        PackageInfo ember = installedEmber();
        if (ember != null && !sameSigner()) {
            // Ember from Google Play (signed by Google), or a test build: ours
            // can't be installed over it.
            boolean play = "com.android.vending".equals(installer());
            show(play ? "Remove Ember from Google Play first" : "Remove the other copy first",
                (play ? "Ember from Google Play" : "The copy on this box")
                    + " can't be updated to this version, which adds the autopilot. "
                    + "Remove it, and this installs Watch on vSeeBox right after. "
                    + "Your lists stay on your account: you'll just sign in again.",
                play ? "Remove the Google Play version" : "Remove the other copy", v -> removeOldEmber(), null, null);
        } else if (ember != null && restricted()) {
            show("Remove the old copy first",
                "The app is installed in a way that keeps its autopilot turned off for good "
                    + "(Android restricts apps installed from a downloaded file). Remove it, and "
                    + "this installs it again right after, so everything works. You'll sign in once more.",
                "Remove the old copy", v -> removeOldEmber(), null, null);
        } else if (ember != null && installedByMe()) {
            show("Watch on vSeeBox is installed",
                "You can remove this installer now: the app keeps itself up to date.",
                "Open Watch on vSeeBox", v -> openEmber(), "Remove the installer", v -> removeMe());
        } else {
            show("Install Watch on vSeeBox",
                "The Watch on vSeeBox app for your TV. This downloads it and installs it "
                    + "(Android asks you to confirm).",
                "Install", v -> install(), null, null);
        }
    }

    private void show(String t, String m, String a, View.OnClickListener onA, String b, View.OnClickListener onB) {
        title.setText(t);
        message.setText(m);
        progress.setVisibility(View.GONE);
        primary.setVisibility(a == null ? View.GONE : View.VISIBLE);
        primary.setText(a == null ? "" : a);
        primary.setOnClickListener(onA);
        secondary.setVisibility(b == null ? View.GONE : View.VISIBLE);
        secondary.setText(b == null ? "" : b);
        secondary.setOnClickListener(onB);
        primary.requestFocus();
    }

    private void busy(String t, String m) {
        title.setText(t);
        message.setText(m);
        progress.setVisibility(View.VISIBLE);
        primary.setVisibility(View.GONE);
        secondary.setVisibility(View.GONE);
    }

    private void failed(String why) {
        working = false;
        show("Watch on vSeeBox couldn't be installed", why, "Try again", v -> install(), null, null);
    }

    // ---- Ember on this box -----------------------------------------------

    private PackageInfo installedEmber() {
        try {
            return getPackageManager().getPackageInfo(EMBER, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    /** Installed by opening a downloaded APK: under restricted settings (Android 13+). */
    private boolean restricted() {
        if (Build.VERSION.SDK_INT < 33) return false;
        try {
            int source = getPackageManager().getInstallSourceInfo(EMBER).getPackageSource();
            return source == SOURCE_DOWNLOADED_FILE || source == SOURCE_LOCAL_FILE;
        } catch (Exception e) {
            Log.w(TAG, "couldn't read how Ember was installed", e);
            return false;
        }
    }

    /** Signed with the same key as this installer (so ours can update it). */
    private boolean sameSigner() {
        try {
            return getPackageManager().checkSignatures(getPackageName(), EMBER) == PackageManager.SIGNATURE_MATCH;
        } catch (Exception e) {
            return true;
        }
    }

    /** The package that installed Ember, or null. */
    private String installer() {
        try {
            return Build.VERSION.SDK_INT >= 30
                ? getPackageManager().getInstallSourceInfo(EMBER).getInstallingPackageName()
                : getPackageManager().getInstallerPackageName(EMBER);
        } catch (Exception e) {
            return null;
        }
    }

    private boolean installedByMe() {
        // Android 12 and older: installed through Android's own installer
        // (classic()), which it then names as the installer; and there's no
        // "restricted settings" to have avoided, so any copy of ours will do.
        if (classic()) return true;
        try {
            String by = Build.VERSION.SDK_INT >= 30
                ? getPackageManager().getInstallSourceInfo(EMBER).getInstallingPackageName()
                : getPackageManager().getInstallerPackageName(EMBER);
            // Ember updates itself, so after an update the installer is Ember.
            return getPackageName().equals(by) || EMBER.equals(by);
        } catch (Exception e) {
            return true;
        }
    }

    private void removeOldEmber() {
        installAfterRemoval = true;
        startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + EMBER)));
    }

    private void removeMe() {
        startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + getPackageName())));
    }

    private void openEmber() {
        PackageManager pm = getPackageManager();
        Intent i = pm.getLeanbackLaunchIntentForPackage(EMBER);
        if (i == null) i = pm.getLaunchIntentForPackage(EMBER);
        if (i != null) startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    // ---- download and install ----------------------------------------------

    private void install() {
        working = true;
        busy("Downloading Watch on vSeeBox…", "");
        new Thread(() -> {
            try {
                JSONObject v = new JSONObject(new String(get(BuildConfig.API_BASE + "/api/app/version"), "UTF-8"));
                String url = v.getString("url");
                if (url.startsWith("/")) url = BuildConfig.API_BASE + url;
                String version = v.optString("version_name", "");
                String want = v.getString("sha256");
                File apk = new File(getCacheDir(), "ember.apk");
                String got = download(url, apk, v.optLong("size", 0));
                if (!got.equalsIgnoreCase(want)) throw new Exception("The download didn't check out. Try again.");
                main.post(() -> busy("Installing Watch on vSeeBox " + version + "…", "Android asks you to confirm: choose Install."));
                if (classic()) main.post(this::openInstaller);
                else commit(apk);
            } catch (Exception e) {
                Log.e(TAG, "install failed", e);
                String why = e.getMessage() != null ? e.getMessage() : "Something went wrong.";
                main.post(() -> failed(why));
            }
        }).start();
    }

    private byte[] get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        try (InputStream in = c.getInputStream()) {
            if (c.getResponseCode() != 200) throw new Exception("The server said " + c.getResponseCode() + ".");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    /** Downloads to [to]; returns its SHA-256 (hex). */
    private String download(String url, File to, long size) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(60000);
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(to)) {
            if (c.getResponseCode() != 200) throw new Exception("The server said " + c.getResponseCode() + ".");
            byte[] buf = new byte[65536];
            long done = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                sha.update(buf, 0, n);
                done += n;
                if (size > 0) {
                    int pct = (int) (done * 100 / size);
                    main.post(() -> message.setText(pct + "%"));
                }
            }
        } finally {
            c.disconnect();
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : sha.digest()) hex.append(String.format("%02x", b));
        return hex.toString();
    }

    /**
     * Android 7 to 12: open the file in Android's installer, as Downloader
     * does, rather than a session. On some boxes there (a vSeeBox Elite Ultra,
     * Android 12) the installer can't read a session's file and says "There
     * was a problem parsing the package"; and "restricted settings", the
     * reason for the session, only arrived in Android 13.
     */
    private static boolean classic() {
        return Build.VERSION.SDK_INT >= 24 && Build.VERSION.SDK_INT < 33;
    }

    private static final int REQUEST_INSTALL = 1;

    @SuppressWarnings("deprecation")
    private void openInstaller() {
        Intent i = new Intent(Intent.ACTION_INSTALL_PACKAGE)
            .setDataAndType(ApkProvider.uri(getPackageName() + ".apk"), ApkProvider.MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            .putExtra(Intent.EXTRA_RETURN_RESULT, true);
        try {
            startActivityForResult(i, REQUEST_INSTALL);
        } catch (Exception e) {
            Log.e(TAG, "install intent", e);
            failed("Android couldn't open its installer.");
        }
    }

    /** The classic install's result (EXTRA_RETURN_RESULT). */
    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != REQUEST_INSTALL) return;
        working = false;
        if (result == RESULT_OK) {
            installed();
        } else if (result == RESULT_CANCELED) {
            // Backed out (or an installer that doesn't say): show what's
            // installed now.
            refresh();
        } else {
            int code = data != null ? data.getIntExtra("android.intent.extra.INSTALL_RESULT", 0) : 0;
            Log.w(TAG, "install result " + result + " (" + code + ")");
            failed("Android couldn't install it" + (code != 0 ? " (error " + code + ")" : "") + ".");
        }
    }

    private void installed() {
        new File(getCacheDir(), "ember.apk").delete();
        show("Watch on vSeeBox is installed",
            "Open it, and sign in with your phone. You can remove this installer now: "
                + "the app keeps itself up to date.",
            "Open Watch on vSeeBox", v -> openEmber(), "Remove the installer", v -> removeMe());
    }

    private void commit(File apk) throws Exception {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
            new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(EMBER);
        params.setSize(apk.length());
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                session.fsync(out);
            }
            Intent back = new Intent(this, InstallActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            session.commit(PendingIntent.getActivity(this, id, back, flags).getIntentSender());
        }
    }

    /** The session's result, delivered back to this activity. */
    private void handleResult(Intent intent) {
        if (intent == null || !intent.hasExtra(PackageInstaller.EXTRA_STATUS)) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION: {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                break;
            }
            case PackageInstaller.STATUS_SUCCESS:
                working = false;
                installed();
                break;
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                working = false;
                refresh();
                break;
            default: {
                String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                Log.w(TAG, "install status " + status + ": " + msg);
                failed(status == PackageInstaller.STATUS_FAILURE_CONFLICT
                    ? "Another copy of the app is in the way. Remove it from Settings → Apps, then try again."
                    : "Android said: " + (msg != null ? msg : "it didn't work") + ".");
            }
        }
    }

    // ---- the screen ----------------------------------------------------------

    private View layout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.parseColor("#0A0E16"));
        int pad = dp(48);
        root.setPadding(pad, pad, pad, pad);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.icon);
        root.addView(logo, new LinearLayout.LayoutParams(dp(96), dp(96)));

        title = text(30, Color.WHITE, true);
        root.addView(title, wrap(dp(24)));
        message = text(18, Color.parseColor("#A5B1C2"), false);
        message.setMaxWidth(dp(640));
        root.addView(message, wrap(dp(12)));

        progress = new ProgressBar(this);
        root.addView(progress, wrap(dp(24)));

        primary = button(true);
        root.addView(primary, wrap(dp(28)));
        secondary = button(false);
        root.addView(secondary, wrap(dp(12)));
        return root;
    }

    private TextView text(int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button button(boolean main) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        b.setTextColor(main ? Color.parseColor("#0A0E16") : Color.WHITE);
        b.setPadding(dp(28), dp(10), dp(28), dp(10));
        b.setFocusable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(main ? Color.parseColor("#06B6D4") : Color.parseColor("#1F2937"));
        b.setBackground(bg);
        // The remote's focus: a bright ring.
        b.setOnFocusChangeListener((v, has) -> bg.setStroke(has ? dp(3) : 0, Color.WHITE));
        return b;
    }

    private LinearLayout.LayoutParams wrap(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = top;
        return p;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
