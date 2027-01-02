package app.aurora.gallery.extra

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/** Which icon and name appear on the home screen. Off by default. */
object Disguise {
    val choices = listOf("LauncherDefault" to "Aurora Gallery", "LauncherCalculator" to "Calculator", "LauncherNotes" to "Notes")

    private fun component(context: Context, alias: String) = ComponentName(context.packageName, "app.aurora.gallery.$alias")

    fun current(context: Context): String = choices.map { it.first }.firstOrNull { alias ->
        alias != "LauncherDefault" &&
            context.packageManager.getComponentEnabledSetting(component(context, alias)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    } ?: "LauncherDefault"

    fun set(context: Context, chosen: String) {
        // Enable the new entry before disabling the others, so an icon always exists.
        for ((alias, _) in choices.sortedBy { it.first != chosen }) {
            context.packageManager.setComponentEnabledSetting(
                component(context, alias),
                if (alias == chosen) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
    }
}
