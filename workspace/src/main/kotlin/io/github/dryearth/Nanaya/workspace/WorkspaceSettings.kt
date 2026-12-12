package io.github.dryearth.Nanaya.workspace

import android.content.Context
import io.github.dryearth.Nanaya.workspace.apps.LauncherAppRepository
import io.github.dryearth.Nanaya.workspace.config.AppLanguage
import io.github.dryearth.Nanaya.workspace.config.SettingsRepository
import java.util.Locale

/**
 * Public surface used by Nanaya's Compose settings.
 *
 * The workspace engine deliberately keeps its repositories internal;
 * this facade is the only settings API the host app needs.
 */
class WorkspaceSettings(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val repository = SettingsRepository(appContext)

    fun snapshot(): SettingsRepository.TopBarSettings = repository.topBarSettings()

    fun setFrostStrength(value: Int) = repository.setFrostStrength(value)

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

    fun setIslandEnabled(enabled: Boolean) = repository.setIslandEnabled(enabled)

    fun setIslandScale(percent: Int) = repository.setIslandScale(percent)

    fun setIslandBottomMargin(tenths: Int) = repository.setIslandBottomMargin(tenths)

    fun setIslandNotifyEnabled(enabled: Boolean) = repository.setIslandNotifyEnabled(enabled)

    fun setIslandNotifyNavigation(enabled: Boolean) = repository.setIslandNotifyNavigation(enabled)

    fun setIslandNotifyProgress(enabled: Boolean) = repository.setIslandNotifyProgress(enabled)

    fun setIslandNotifyTimer(enabled: Boolean) = repository.setIslandNotifyTimer(enabled)

    fun setIslandNotifyOngoing(enabled: Boolean) = repository.setIslandNotifyOngoing(enabled)

    fun setIslandNotifyAllow(packages: Set<String>) = repository.setIslandNotifyAllow(packages)

    fun setIslandNotifyBlock(packages: Set<String>) = repository.setIslandNotifyBlock(packages)

    fun setIslandNotifyKeywords(include: String, exclude: String) =
        repository.setIslandNotifyKeywords(include, exclude)

    fun appCatalog(): List<LauncherAppRepository.AppEntry> =
        LauncherAppRepository(appContext).load(includeProfiles = false)

    fun languageTags(): List<String> = AppLanguage.languageTags

    fun selectedLanguageTag(): String = AppLanguage.selectedTag(appContext)

    fun selectLanguage(tag: String) = AppLanguage.select(appContext, tag)

    fun languageLabel(tag: String): String =
        if (tag.isBlank()) "跟随系统" else Locale.forLanguageTag(tag).getDisplayName(Locale.getDefault())
}
