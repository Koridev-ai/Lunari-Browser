package com.lunari.browser

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

data class IconOption(val name: String, val alias: String, val color: Int)

object IconManager {

    private const val DEFAULT_ALIAS = "LauncherRed"
    private const val PACKAGE = "com.lunari.browser"

    val options = listOf(
        IconOption("Rojo", "LauncherRed", 0xFFE53935.toInt()),
        IconOption("Azul", "LauncherBlue", 0xFF1E88E5.toInt()),
        IconOption("Verde", "LauncherGreen", 0xFF43A047.toInt()),
        IconOption("Morado", "LauncherPurple", 0xFF8E24AA.toInt()),
        IconOption("Naranja", "LauncherOrange", 0xFFFB8C00.toInt()),
        IconOption("Rosa", "LauncherPink", 0xFFEC407A.toInt())
    )

    private fun component(context: Context, option: IconOption): ComponentName =
        ComponentName(context.packageName, "$PACKAGE.${option.alias}")

    fun current(context: Context): IconOption {
        val pm = context.packageManager
        for (option in options) {
            val state = pm.getComponentEnabledSetting(component(context, option))
            val enabled = state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && option.alias == DEFAULT_ALIAS)
            if (enabled) return option
        }
        return options.first()
    }

    fun select(context: Context, selected: IconOption) {
        val pm = context.packageManager
        pm.setComponentEnabledSetting(
            component(context, selected),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )
        for (option in options) {
            if (option != selected) {
                pm.setComponentEnabledSetting(
                    component(context, option),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
    }
}
