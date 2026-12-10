package io.github.dryearth.Nanaya.workspace

import android.content.Context
import io.github.dryearth.Nanaya.workspace.apps.LauncherAppRepository
import io.github.dryearth.Nanaya.workspace.config.AppLanguage
import io.github.dryearth.Nanaya.workspace.config.SettingsRepository
import io.github.dryearth.Nanaya.workspace.config.TopTextStyle
import io.github.dryearth.Nanaya.workspace.monitoring.WorkspaceMetric
import java.util.Locale

/**
 * Public surface used by Nanaya's Compose settings.
 *
 * The workspace engine deliberately keeps its repositories and metric enums
 * internal; this facade is the only settings API the host app needs.
 */
class WorkspaceSettings(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val repository = SettingsRepository(appContext)

    data class MonitorOption(
        val id: String,
        val label: String,
        val compactLabel: String,
    )

    fun snapshot(): SettingsRepository.TopBarSettings = repository.topBarSettings()

    fun titleDraft(): String = repository.topTitleDraft()

    fun setTitleDraft(value: String) = repository.setTopTitleDraft(value)

    fun setTitle(value: String) = repository.setTopTitle(value)

    fun setContentMode(mode: String) = repository.setTopContentMode(mode)

    fun setShowSeconds(enabled: Boolean) = repository.setTopShowSeconds(enabled)

    fun setFrostStrength(value: Int) = repository.setFrostStrength(value)

    fun setTextScroll(enabled: Boolean) = repository.setTopTextScroll(enabled)

    fun setTextFontFamily(family: String) = repository.setTopTextFontFamily(family)

    fun setTextSize(sizeSp: Int) = repository.setTopTextSize(sizeSp)

    fun setTextBold(enabled: Boolean) = repository.setTopTextBold(enabled)

    fun setTextMonet(enabled: Boolean) = repository.setTopTextMonet(enabled)

    fun setManualAppOrder(enabled: Boolean) = repository.setManualAppOrder(enabled)

    fun setTopApps(components: List<String>) = repository.setTopApps(components)

    fun setStatusBarGestureEnabled(enabled: Boolean) = repository.setStatusBarGestureEnabled(enabled)

    fun setSlotBackgroundSwipeEnabled(enabled: Boolean) = repository.setSlotBackgroundSwipeEnabled(enabled)

    fun setAutoMinimizeMainOnTopAppSwitch(enabled: Boolean) =
        repository.setAutoMinimizeMainOnTopAppSwitch(enabled)

    fun setNavigationButtonsEnabled(enabled: Boolean) = repository.setNavigationButtonsEnabled(enabled)

    fun setSwapAnimationDurationMs(durationMs: Int) = repository.setSwapAnimationDurationMs(durationMs)

    fun setFourFingerGestureEnabled(enabled: Boolean) = repository.setFourFingerGestureEnabled(enabled)

    fun setFourFingerGestureBlockGames(enabled: Boolean) = repository.setFourFingerGestureBlockGames(enabled)

    fun setFourFingerGestureBlacklist(packages: Set<String>) =
        repository.setFourFingerGestureBlacklist(packages)

    fun setBlockSystemDragShareEnabled(enabled: Boolean) =
        repository.setBlockSystemDragShareEnabled(enabled)

    fun setReturnAfterSharingEnabled(enabled: Boolean) = repository.setReturnAfterSharingEnabled(enabled)

    fun monitorOptions(): List<MonitorOption> = WorkspaceMetric.entries.map { metric ->
        MonitorOption(
            id = metric.id,
            label = appContext.getString(metric.label),
            compactLabel = appContext.getString(metric.compactLabel),
        )
    }

    fun setMonitor(items: List<String>, hidden: Boolean) =
        repository.setWorkspaceMonitor(items, hidden)

    fun fontFamilies(): List<Pair<String, String>> = TopTextStyle.families(appContext)

    fun fontFamilyLabel(family: String): String = TopTextStyle.familyLabel(appContext, family)

    fun appCatalog(): List<LauncherAppRepository.AppEntry> =
        LauncherAppRepository(appContext).load(includeProfiles = false)

    fun languageTags(): List<String> = AppLanguage.languageTags

    fun selectedLanguageTag(): String = AppLanguage.selectedTag(appContext)

    fun selectLanguage(tag: String) = AppLanguage.select(appContext, tag)

    fun languageLabel(tag: String): String =
        if (tag.isBlank()) "跟随系统" else Locale.forLanguageTag(tag).getDisplayName(Locale.getDefault())
}
