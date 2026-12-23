package br.com.cido.ui.onboarding

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import br.com.cido.core.data.local.entity.LocalProfileEntity
import br.com.cido.core.domain.model.*

data class Appearance(
    val name: String = "",
    val preset: ThemePreset = ThemePreset.SLATE_INDIGO,
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val atmosphere: SurfaceAtmosphere = SurfaceAtmosphere.EDITORIAL_LIGHT,
    val custom: Long? = null,
    val dynamic: Boolean = false,
    val cards: CardVisualStyle = CardVisualStyle.SOFT_ELEVATED,
    val density: UiDensity = UiDensity.COMFORTABLE,
    val icon: AppIconVariant = AppIconVariant.SLATE_INDIGO,
    val experience: ExperienceMode = ExperienceMode.ESSENTIAL,
) {
    val fixedAtmosphere get() = atmosphere.takeUnless { mode == ThemeMode.SYSTEM }

    fun applyTo(profile: LocalProfileEntity) = profile.copy(
        displayName = name.trim().ifEmpty { null },
        themePreset = preset.name, themeMode = mode.name, surfaceAtmosphere = atmosphere.name,
        customAccentArgb = custom, dynamicColorEnabled = dynamic, cardStyle = cards.name,
        uiDensity = density.name, appIconVariant = icon.name, experienceMode = experience.name,
    )
}

private inline fun <reified T : Enum<T>> String.readOr(default: T) = enumValues<T>().find { it.name == this } ?: default

fun LocalProfileEntity.appearance() = Appearance(
    displayName.orEmpty(), themePreset.readOr(ThemePreset.SLATE_INDIGO), themeMode.readOr(ThemeMode.SYSTEM),
    surfaceAtmosphere.readOr(SurfaceAtmosphere.EDITORIAL_LIGHT), customAccentArgb, dynamicColorEnabled,
    cardStyle.readOr(CardVisualStyle.SOFT_ELEVATED), uiDensity.readOr(UiDensity.COMFORTABLE),
    appIconVariant.readOr(AppIconVariant.SLATE_INDIGO), experienceMode.readOr(ExperienceMode.ESSENTIAL),
)

internal fun applyLauncherIcon(context: Context, selected: AppIconVariant): Boolean = runCatching {
    val pm = context.packageManager
    fun set(variant: AppIconVariant, enabled: Boolean) {
        val component = ComponentName(context, "${context.packageName}.launcher.${variant.name}")
        val current = when (pm.getComponentEnabledSetting(component)) {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> variant == AppIconVariant.SLATE_INDIGO
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            else -> false
        }
        if (current != enabled) {
            pm.setComponentEnabledSetting(
                component,
                if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
    }
    set(selected, true)
    AppIconVariant.entries.filterNot { it == selected }.forEach { set(it, false) }
}.isSuccess
