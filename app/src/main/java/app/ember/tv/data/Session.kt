package app.ember.tv.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The saved API key. [signedIn] drives which screen the app shows. */
class Session(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)
    private val _signedIn = MutableStateFlow(prefs.getString(KEY_TOKEN, null) != null)
    val signedIn: StateFlow<Boolean> = _signedIn

    val token: String? get() = prefs.getString(KEY_TOKEN, null)
    val email: String? get() = prefs.getString(KEY_EMAIL, null)

    /**
     * Four characters that tell this box from another of the same model
     * ("A3F9", from the install id): part of the name it signs in under, so
     * two Elite Ultras on one account are two TVs, not one signing the other out.
     */
    val boxTag: String get() = Telemetry.installId(appContext).filter { it.isLetterOrDigit() }.take(4).uppercase()

    /**
     * The account's default filters (Me.defaultFilters, "lang=en"), kept so
     * Home starts from them at once; cleared with the rest on sign-out.
     */
    var defaultFilters: String
        get() = prefs.getString(KEY_DEFAULTS, "") ?: ""
        set(v) { prefs.edit().putString(KEY_DEFAULTS, v).apply() }

    fun save(token: String, email: String) {
        prefs.edit().putString(KEY_TOKEN, token).putString(KEY_EMAIL, email).apply()
        _signedIn.value = true
    }

    fun clear() {
        prefs.edit().clear().apply()
        _signedIn.value = false
    }

    private companion object {
        const val KEY_TOKEN = "token"
        const val KEY_EMAIL = "email"
        const val KEY_DEFAULTS = "default_filters"
    }
}
