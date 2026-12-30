package code.name.monkey.retromusic.util

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import code.name.monkey.retromusic.R

/** Switches the launcher icon by enabling one of the activity aliases in the manifest. */
object AppIconManager {
    enum class AppIcon(
        private val alias: String,
        @StringRes val title: Int,
        @DrawableRes val icon: Int
    ) {
        Classic("IconClassic", R.string.app_icon_classic, R.mipmap.ic_launcher),
        Sunset("IconSunset", R.string.app_icon_sunset, R.mipmap.ic_launcher_sunset),
        Ocean("IconOcean", R.string.app_icon_ocean, R.mipmap.ic_launcher_ocean),
        Night("IconNight", R.string.app_icon_night, R.mipmap.ic_launcher_night),
        Mint("IconMint", R.string.app_icon_mint, R.mipmap.ic_launcher_mint);

        // The class part uses the code namespace, which differs from the application id
        fun component(context: Context) =
            ComponentName(context.packageName, "code.name.monkey.retromusic.$alias")
    }

    fun current(context: Context): AppIcon = AppIcon.values().firstOrNull {
        context.packageManager.getComponentEnabledSetting(it.component(context)) ==
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    } ?: AppIcon.Classic

    fun select(context: Context, selected: AppIcon) {
        // Enable the new icon first so that the launcher never has zero entries
        set(context, selected, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        AppIcon.values().filter { it != selected }.forEach {
            set(context, it, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
        }
    }

    private fun set(context: Context, icon: AppIcon, state: Int) {
        context.packageManager.setComponentEnabledSetting(
            icon.component(context),
            state,
            PackageManager.DONT_KILL_APP
        )
    }
}
