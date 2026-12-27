package app.ember.tv.launch

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings

/**
 * Turning on the autopilot (UltraAutopilot, the website build): Android lets
 * only the person switch on an accessibility service. And since Android 13,
 * for an app installed from a download (Downloader), the switch is
 * "restricted". Phones can lift that (App info → ⋮ → Allow restricted
 * settings); Android TV's settings can't. So the website's Downloader code
 * installs Ember Installer (tv/installer), which installs Ember the way an
 * app store does, unrestricted; an Ember installed from a file is told to
 * reinstall that way.
 *
 * Android TV boxes differ in which screen answers an Intent: most open
 * TvSettings' Accessibility screen for `android.settings.ACCESSIBILITY_SETTINGS`,
 * some only for Android TV's own `..._TV_OEM_LINK` action, some have the screen
 * but don't register either action, and some have none at all. A box with no
 * Accessibility screen still answers with Android TV's framework stub
 * (com.android.tv.frameworkpackagestubs), whose whole job is to show "You
 * don't have an app that can do this" and close: `startActivity` succeeds, so
 * a box without the screen looked like one that had just opened it (a chke
 * V3-Plus on Android 11, 2026-12-02). [openSwitch] now asks who would answer,
 * skips the stub, tries Android TV's own action and then the screen found
 * among the settings app's activities, and says what it got to.
 */
object AutopilotSetup {
    private const val TAG = "Ember"
    /** Android's name for the op behind "Allow restricted settings". */
    private const val OP_RESTRICTED = "android:access_restricted_settings"
    /** One service's page, with its switch (Android 11+; hidden from the SDK). */
    private const val ACTION_DETAILS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"
    /** Android TV's own action for its Accessibility screen (TvSettings). */
    private const val ACTION_TV_OEM_LINK = "android.settings.ACCESSIBILITY_TV_OEM_LINK"
    // PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE / _LOCAL_FILE (API 33).
    private const val SOURCE_DOWNLOADED_FILE = 3
    private const val SOURCE_LOCAL_FILE = 4

    /** The Downloader code for Ember Installer (server/ember_release.gleam). */
    const val INSTALLER_CODE = "3436370"

    /**
     * Activities that only say the box can't do it: Android TV's standalone
     * stubs, which answer settings Intents the box has no screen for. Their
     * package always says so; some boxes wrap one in an activity named
     * "…StubActivity" instead.
     */
    private fun isStub(activity: ActivityInfo): Boolean =
        isStubPackage(activity.packageName) ||
            activity.name.substringAfterLast('.').startsWith("Stub")

    private fun isStubPackage(pkg: String): Boolean =
        pkg.contains("frameworkpackagestubs", ignoreCase = true)

    /** The settings apps to look in for an Accessibility screen (by activity name). */
    private val SETTINGS_PKGS = listOf("com.android.tv.settings", "com.android.settings")

    /** Where "Open the setting" got to. */
    enum class SwitchScreen {
        /** Ember's own page, with its switch. */
        Details,
        /** The box's list of accessibility services. */
        List,
        /** Only the Settings app opened: they walk to it from there. */
        Settings,
        /** Nothing that could show it opened: no usable Accessibility screen. */
        None,
    }

    fun isOn(context: Context): Boolean = UltraAutopilot.isEnabled(context)

    /**
     * Whether Android blocks the switch (true), lets it be used (false), or
     * we can't tell (null). Blocked: Android has said so (Android 13-14 stamp
     * it at install, and keep it through updates), or, where it decides only
     * when the switch is tried (Android 15+), Ember came from a downloaded
     * file. Only a fresh install by Ember Installer (or a store) clears it.
     */
    fun restricted(context: Context): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val fromSource = {
            val source = context.packageManager.getInstallSourceInfo(context.packageName).packageSource
            source == SOURCE_DOWNLOADED_FILE || source == SOURCE_LOCAL_FILE
        }
        return runCatching {
            val ops = context.getSystemService(AppOpsManager::class.java)
            when (ops.unsafeCheckOpNoThrow(OP_RESTRICTED, Process.myUid(), context.packageName)) {
                AppOpsManager.MODE_ALLOWED -> false
                AppOpsManager.MODE_DEFAULT -> fromSource()
                else -> true
            }
        }.getOrElse {
            // Some boxes throw on the hidden op; the install source still tells
            // a downloaded/local file (restricted) from an Installer or store install.
            runCatching { fromSource() }.getOrNull()
        }
    }

    /**
     * Opens Ember's own switch (Android 11+), or else the Accessibility list,
     * or else the Settings app: [SwitchScreen] says which, so the screen can
     * tell them where they are. Never the framework stub, whose toast ("You
     * don't have an app that can do this") is not a screen.
     */
    fun openSwitch(context: Context): SwitchScreen {
        val component = ComponentName(context, UltraAutopilot::class.java).flattenToString()
        val details = Intent(ACTION_DETAILS).putExtra(Intent.EXTRA_COMPONENT_NAME, component)
        if (startFirstReal(context, details)) return opened(SwitchScreen.Details, "its own page")
        // Android TV's screen, by the action it registered for; boxes that
        // dropped the first one often kept this.
        for (action in listOf(Settings.ACTION_ACCESSIBILITY_SETTINGS, ACTION_TV_OEM_LINK)) {
            if (startFirstReal(context, Intent(action))) return opened(SwitchScreen.List, action)
        }
        // A box whose settings app has the screen but registers neither action.
        findAccessibilityActivity(context)?.let { activity ->
            if (start(context, activity, Intent())) return opened(SwitchScreen.List, activity)
        }
        // At least its Settings app, to walk there by hand.
        if (startFirstReal(context, Intent(Settings.ACTION_SETTINGS))) {
            return opened(SwitchScreen.Settings, "the Settings app only")
        }
        log("nothing")
        return SwitchScreen.None
    }

    /** For the log in a problem report: where a press got to. */
    private fun opened(screen: SwitchScreen, where: Any): SwitchScreen {
        log("$screen ($where)")
        return screen
    }

    /**
     * Whether this box has an Accessibility screen Ember can open (not the
     * framework stub). False: the prompt says where to look by hand, rather
     * than offering a button that only toasts.
     */
    fun hasAccessibilityScreen(context: Context): Boolean {
        val component = ComponentName(context, UltraAutopilot::class.java).flattenToString()
        val details = Intent(ACTION_DETAILS).putExtra(Intent.EXTRA_COMPONENT_NAME, component)
        if (realHandler(context, details) != null) return true
        if (listOf(Settings.ACTION_ACCESSIBILITY_SETTINGS, ACTION_TV_OEM_LINK)
                .any { realHandler(context, Intent(it)) != null }
        ) return true
        return findAccessibilityActivity(context) != null
    }

    /** The best activity that would answer [intent], ignoring the stubs. */
    private fun realHandler(context: Context, intent: Intent): ActivityInfo? = runCatching {
        context.packageManager.queryIntentActivities(intent, 0)
            .mapNotNull { it.activityInfo }
            .firstOrNull { usable(context, it) }
    }.getOrNull()

    /** Exported, and not turned off for this box (a vendor can disable its own screen). */
    private fun usable(context: Context, activity: ActivityInfo): Boolean {
        if (!activity.exported || !activity.enabled) return false
        if (isStub(activity)) return false
        val state = runCatching {
            context.packageManager.getComponentEnabledSetting(ComponentName(activity.packageName, activity.name))
        }.getOrNull()
        return state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED &&
            state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER &&
            state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
    }

    /** Starts [intent] on its best real handler, with the intent's own extras. */
    private fun startFirstReal(context: Context, intent: Intent): Boolean {
        val handler = realHandler(context, intent) ?: return false
        return start(context, ComponentName(handler.packageName, handler.name), intent)
    }

    private fun start(context: Context, component: ComponentName, from: Intent): Boolean = runCatching {
        context.startActivity(
            Intent(from).setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    }.getOrDefault(false)

    /**
     * The settings app's own Accessibility activity, found by name: some boxes
     * have the screen but register neither accessibility action for it.
     * Prefers the list ("…AccessibilityActivity") over one feature's page.
     */
    private fun findAccessibilityActivity(context: Context): ComponentName? {
        val pm = context.packageManager
        for (pkg in settingsPackages(context)) {
            val activities = runCatching {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES).activities.orEmpty()
            }.getOrNull().orEmpty()
            activities
                .filter { usable(context, it) && it.name.contains("accessib", ignoreCase = true) }
                .sortedByDescending { a ->
                    when {
                        a.name.endsWith("AccessibilitySettingsActivity") -> 2
                        a.name.endsWith("AccessibilityActivity") -> 1
                        else -> 0
                    }
                }
                .firstOrNull()?.let { return ComponentName(it.packageName, it.name) }
        }
        return null
    }

    /** The known settings apps, plus whichever app the box opens Settings with. */
    private fun settingsPackages(context: Context): List<String> {
        val found = runCatching {
            context.packageManager.queryIntentActivities(Intent(Settings.ACTION_SETTINGS), 0)
                .mapNotNull { it.activityInfo?.packageName }
                .filter { !isStubPackage(it) }
        }.getOrDefault(emptyList())
        return (SETTINGS_PKGS + found).distinct()
    }

    private fun log(where: String) {
        android.util.Log.i(TAG, "autopilot: accessibility screen → $where")
    }
}
