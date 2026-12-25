package net.jejer.hipda.feature.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import net.jejer.hipda.R

/**
 * 可切换桌面应用图标枚举（对应 `AndroidManifest.xml` 中的双 `activity-alias`）。
 *
 * 默认启用 [CLASSIC]（与旧版完全一致），仅在用户主动切换时启用 [MASCOT]。
 */
enum class AppLauncherIcon(
    val aliasClassName: String,
    @param:StringRes val labelRes: Int,
    @param:DrawableRes val previewRes: Int,
) {
    CLASSIC(
        aliasClassName = "net.jejer.hipda.LauncherClassic",
        labelRes = R.string.settings_app_icon_classic,
        previewRes = R.mipmap.ic_launcher,
    ),
    MASCOT(
        aliasClassName = "net.jejer.hipda.LauncherMascot",
        labelRes = R.string.settings_app_icon_mascot,
        previewRes = R.mipmap.ic_launcher_mascot,
    ),
}

/**
 * 安全切换桌面启动图标管理器：先启用目标别名、再禁用其余别名，
 * 确保任何时刻有且仅有一个 `MAIN/LAUNCHER` 入口生效。
 */
object AppIconManager {
    fun currentIcon(context: Context): AppLauncherIcon {
        val pm = context.packageManager
        val pkg = context.packageName
        for (icon in AppLauncherIcon.entries) {
            val state = runCatching {
                pm.getComponentEnabledSetting(ComponentName(pkg, icon.aliasClassName))
            }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return icon
            }
        }
        return AppLauncherIcon.CLASSIC
    }

    fun applyIcon(context: Context, target: AppLauncherIcon): Boolean = runCatching {
        val pm = context.packageManager
        val pkg = context.packageName
        val targetComponent = ComponentName(pkg, target.aliasClassName)
        pm.setComponentEnabledSetting(
            targetComponent,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP,
        )
        for (icon in AppLauncherIcon.entries) {
            if (icon == target) continue
            pm.setComponentEnabledSetting(
                ComponentName(pkg, icon.aliasClassName),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
        true
    }.getOrDefault(false)
}
