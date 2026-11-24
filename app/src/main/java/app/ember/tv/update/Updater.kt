package app.ember.tv.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import app.ember.tv.BuildConfig
import app.ember.tv.data.Api
import app.ember.tv.data.AppVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Ember updating itself (the website build only: [BuildConfig.SELF_UPDATE]).
 *
 * The site says what the newest version is (`GET /api/app/version`, from
 * server/ember_release.gleam). If it's newer than this one, Ember offers it;
 * on yes it downloads the APK, checks it against the published SHA-256, and
 * hands it to Android's installer, which asks the person to confirm. Android
 * only installs it over this app if it's signed with the same key.
 *
 * Installing needs "Install unknown apps" for Ember, once; without it we
 * open that setting and the person tries again.
 *
 * Android 13 and up: a PackageInstaller session (so the autopilot isn't
 * under "restricted settings"). Android 7 to 12: the file opened in
 * Android's installer, as Downloader does ([classic]).
 */
object Updater {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val version: AppVersion) : State
        data class Downloading(val version: AppVersion, val done: Float) : State
        /** "Install unknown apps" is off for Ember: Settings was opened. */
        data class NeedsPermission(val version: AppVersion) : State
        data class Installing(val version: AppVersion) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    /** "Later" on the prompt: not offered again until Ember restarts. */
    @Volatile var dismissed = false

    private const val TAG = "Ember"

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** When the last quiet check ran (elapsedRealtime), for [checkIfDue]. */
    @Volatile private var lastQuietCheck = 0L
    private const val RECHECK_MS = 30 * 60_000L

    /**
     * Each time the app comes to the front: a quiet check, if the last one
     * is half an hour old. TV boxes keep apps running for days, so checking
     * only when it starts would rarely happen.
     */
    suspend fun checkIfDue(api: Api) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastQuietCheck != 0L && now - lastQuietCheck < RECHECK_MS) return
        if (_state.value is State.Available) return
        lastQuietCheck = now
        check(api, quiet = true)
    }

    /** Asks the site; [quiet]: on startup, failures stay silent. */
    suspend fun check(api: Api, quiet: Boolean) {
        if (!BuildConfig.SELF_UPDATE) return
        if (_state.value is State.Downloading || _state.value is State.Installing) return
        _state.value = State.Checking
        val latest = runCatching { api.latestVersion() }
        _state.value = latest.fold(
            onSuccess = { v ->
                if (v != null && v.versionCode > BuildConfig.VERSION_CODE) State.Available(v) else State.UpToDate
            },
            onFailure = {
                Log.d(TAG, "update check: ${it.message}")
                if (quiet) State.Idle else State.Failed("Couldn't check for updates. Try again in a minute.")
            },
        )
    }

    /** Downloads [v], checks it, and starts installing it. */
    suspend fun install(context: Context, v: AppVersion) {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            _state.value = State.NeedsPermission(v)
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        _state.value = State.Downloading(v, 0f)
        val file = runCatching { download(context, v) }.getOrElse {
            Log.w(TAG, "update download", it)
            _state.value = State.Failed(it.message ?: "The download didn't finish.")
            return
        }
        _state.value = State.Installing(v)
        if (classic()) {
            runCatching { openInstaller(context, file) }.onSuccess {
                // Android's installer is on screen now. Installed, Ember
                // restarts; backed out, it's offered again.
                _state.value = State.Available(v)
            }.onFailure {
                Log.w(TAG, "update install", it)
                _state.value = State.Failed("Android couldn't open its installer.")
            }
            return
        }
        runCatching { commit(context, file) }.onFailure {
            Log.w(TAG, "update install", it)
            _state.value = State.Failed("Android wouldn't install it.")
        }
    }

    private suspend fun download(context: Context, v: AppVersion): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "ember-${v.versionCode}.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        // The site sends a path ("/app/watch-on-vseebox.apk"): from the server we talk to.
        val url = if (v.url.startsWith("/")) BuildConfig.API_BASE.trimEnd('/') + v.url else v.url
        http.newCall(Request.Builder().url(url).get().build()).execute().use { res ->
            if (!res.isSuccessful) throw java.io.IOException("The download failed (${res.code}).")
            val body = res.body ?: throw java.io.IOException("The download was empty.")
            val total = body.contentLength().takeIf { it > 0 } ?: v.size
            body.byteStream().use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var got = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        got += n
                        if (total > 0) _state.value = State.Downloading(v, (got.toFloat() / total).coerceAtMost(1f))
                    }
                }
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        if (!hex.equals(v.sha256, ignoreCase = true)) {
            out.delete()
            throw java.io.IOException("The download didn't check out. Try again.")
        }
        out
    }

    /**
     * Android 7 to 12: open the file in Android's installer rather than a
     * session. On some boxes there (a vSeeBox Elite Ultra, Android 12) the
     * installer can't read a session's file ("There was a problem parsing
     * the package"), and "restricted settings", the reason for the session,
     * only arrived in Android 13.
     */
    private fun classic() = Build.VERSION.SDK_INT in 24..32

    @Suppress("DEPRECATION")
    private fun openInstaller(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        context.startActivity(
            Intent(Intent.ACTION_INSTALL_PACKAGE)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private suspend fun commit(context: Context, apk: File) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            .apply {
                setAppPackageName(context.packageName)
                setSize(apk.length())
            }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val status = PendingIntent.getBroadcast(
                context, id, Intent(context, InstallReceiver::class.java), flags,
            )
            session.commit(status.intentSender)
        }
    }

    internal fun failed(message: String) {
        _state.value = State.Failed(message)
    }

    /** After a failure is shown: back to nothing to show. */
    fun reset() {
        _state.value = State.Idle
    }
}

/**
 * Android's installer reporting back: it needs the person to confirm (show
 * its dialog), or it's done. On success Ember is replaced and restarts, so
 * there's nothing more to do here.
 */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Log.i("Ember", "update installed")
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Log.w("Ember", "update install: status $status: $msg")
                Updater.failed(
                    if (status == PackageInstaller.STATUS_FAILURE_ABORTED) "The update was cancelled."
                    else "Android wouldn't install it" + (msg?.let { ": $it" } ?: "."),
                )
            }
        }
    }
}
