package app.ember.tv.launch

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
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
 */
object AutopilotSetup {
    /** Android's name for the op behind "Allow restricted settings". */
    private const val OP_RESTRICTED = "android:access_restricted_settings"
    /** One service's page, with its switch (Android 11+; hidden from the SDK). */
    private const val ACTION_DETAILS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"
    // PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE / _LOCAL_FILE (API 33).
    private const val SOURCE_DOWNLOADED_FILE = 3
    private const val SOURCE_LOCAL_FILE = 4

    /** The Downloader code for Ember Installer (server/ember_release.gleam). */
    const val INSTALLER_CODE = "3436370"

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
        return runCatching {
            val ops = context.getSystemService(AppOpsManager::class.java)
            when (ops.unsafeCheckOpNoThrow(OP_RESTRICTED, Process.myUid(), context.packageName)) {
                AppOpsManager.MODE_ALLOWED -> false
                AppOpsManager.MODE_DEFAULT -> {
                    val source = context.packageManager.getInstallSourceInfo(context.packageName).packageSource
                    source == SOURCE_DOWNLOADED_FILE || source == SOURCE_LOCAL_FILE
                }
                else -> true
            }
        }.getOrNull()
    }


    /**
     * Opens Ember's own switch (Android 11+), or else the Accessibility list.
     * False if the box opens neither.
     */
    fun openSwitch(context: Context): Boolean {
        val component = ComponentName(context, UltraAutopilot::class.java).flattenToString()
        val tries = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(Intent(ACTION_DETAILS).putExtra(Intent.EXTRA_COMPONENT_NAME, component))
            }
            add(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        return tries.any { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }
    }

}
