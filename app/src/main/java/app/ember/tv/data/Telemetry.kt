package app.ember.tv.data

import android.content.Context
import android.os.Build
import android.util.Log
import app.ember.tv.BuildConfig
import app.ember.tv.launch.UltraAutopilot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Anonymous usage counts for the site's admins (server/app_stats.gleam,
 * /admin/app-stats): how many installs, how many active, what's watched.
 * Nothing about the person: an ID made up on the first run (random, tied to
 * nothing), the app's version and build, the box's model and Android
 * version, whether it's signed in and the autopilot on, and events:
 *   open   the app came to the front (at most once an hour);
 *   watch  a title or channel opened (which app, the title, from the TV or
 *          sent from the website).
 * Sent a few at a time, in the background; if it fails, they wait for the
 * next try (at most [MAX_QUEUED]), and nothing else is affected.
 */
object Telemetry {
    private const val TAG = "Ember"
    private const val PREFS = "telemetry"
    private const val KEY_ID = "install_id"
    private const val KEY_LAST_OPEN = "last_open"
    private const val OPEN_EVERY_MS = 60 * 60_000L
    private const val MAX_QUEUED = 200
    private const val SEND_AFTER_MS = 3_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = mutableListOf<JsonObject>()
    private var sending: Job? = null
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    /** Whether the TV is signed in, as of now (Session). */
    @Volatile var signedIn: () -> Boolean = { false }

    /** The app came to the front: an "open", at most once an hour. */
    fun opened(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(KEY_LAST_OPEN, 0L) < OPEN_EVERY_MS) return
        prefs.edit().putLong(KEY_LAST_OPEN, now).apply()
        add(context, buildJsonObject { put("type", "open"); put("at", now) })
    }

    /**
     * A title or channel opened. [app]: heatvod, vodultra, heatlive,
     * heatlivebackup; [kind]: movie, show, episode, channel; [via]: tv, or
     * phone (Play on TV).
     */
    fun watched(context: Context, app: String, kind: String, titleKey: String, title: String, via: String) {
        add(context, buildJsonObject {
            put("type", "watch")
            put("at", System.currentTimeMillis())
            put("app", app)
            put("kind", kind)
            put("title_key", titleKey)
            put("title", title)
            put("via", via)
        })
    }

    private fun add(context: Context, event: JsonObject) {
        val app = context.applicationContext
        synchronized(queue) {
            queue += event
            while (queue.size > MAX_QUEUED) queue.removeAt(0)
        }
        // A few moments' wait, so events close together go as one.
        if (sending?.isActive == true) return
        sending = scope.launch {
            delay(SEND_AFTER_MS)
            send(app)
        }
    }

    /** This install's random id (also on its problem reports). */
    fun installId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_ID, it).apply()
        }
    }

    private fun send(context: Context) {
        val events = synchronized(queue) { queue.toList().also { queue.clear() } }
        if (events.isEmpty()) return
        val body = buildJsonObject {
            put("install_id", installId(context))
            put("version_code", BuildConfig.VERSION_CODE)
            put("store", BuildConfig.STORE)
            put("model", Build.MODEL)
            put("sdk", Build.VERSION.SDK_INT)
            put("signed_in", JsonPrimitive(runCatching { signedIn() }.getOrDefault(false)))
            put("autopilot", JsonPrimitive(runCatching { UltraAutopilot.isEnabled(context) }.getOrDefault(false)))
            put("events", JsonArray(events))
        }
        val request = Request.Builder()
            .url(BuildConfig.API_BASE.trimEnd('/') + "/api/app/events")
            // As every request of the app's: counted apart in /admin/speed.
            .header("X-Ember-Store", BuildConfig.STORE)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val ok = runCatching { http.newCall(request).execute().use { it.isSuccessful } }.getOrDefault(false)
        if (!ok) {
            Log.d(TAG, "usage events: not sent, kept for later")
            synchronized(queue) {
                queue.addAll(0, events)
                while (queue.size > MAX_QUEUED) queue.removeAt(0)
            }
        }
    }
}
