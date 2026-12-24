/*
 * This file is part of MonadBox - A customized edition of YumeBox.
 *
 * MonadBox is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * Copyright (c) YumeLira 2025 - 2026
 * Copyright (c) MonadBox Contributors 2026 - Present
 *
 */

package com.github.nomadboxlab.monadbox.data.repository

import com.github.nomadboxlab.monadbox.core.Clash
import com.github.nomadboxlab.monadbox.core.NetworkConstants
import com.github.nomadboxlab.monadbox.data.model.AppLanguage
import com.github.nomadboxlab.monadbox.data.model.CleanupPolicy
import com.github.nomadboxlab.monadbox.data.model.ThemeMode
import com.github.nomadboxlab.monadbox.data.store.AppSettingsStorage
import com.github.nomadboxlab.monadbox.data.store.Preference

class AppSettingsRepository(private val storage: AppSettingsStorage) {
    val initialSetupCompleted: Preference<Boolean> = storage.initialSetupCompleted
    val privacyPolicyAccepted: Preference<Boolean> = storage.privacyPolicyAccepted

    val appLanguage: Preference<AppLanguage> = storage.appLanguage
    val themeMode: Preference<ThemeMode> = storage.themeMode
    val themeSeedColorArgb: Preference<Long> = storage.themeAccentColorArgb
    val automaticRestart: Preference<Boolean> = storage.automaticRestart
    val autoUpdateCurrentProfileOnStart: Preference<Boolean> =
        storage.autoUpdateCurrentProfileOnStart
    val hideAppIcon: Preference<Boolean> = storage.hideAppIcon
    val excludeFromRecents: Preference<Boolean> = storage.excludeFromRecents
    val showTrafficNotification: Preference<Boolean> = storage.showTrafficNotification
    val autoStartLogRecording: Preference<Boolean> = storage.autoStartLogRecording
    val bottomBarAutoHide: Preference<Boolean> = storage.bottomBarAutoHide
    val topBarBlurEnabled: Preference<Boolean> = storage.topBarBlurEnabled
    val bottomBarLiquidGlassEnabled: Preference<Boolean> = storage.bottomBarLiquidGlassEnabled
    val pageScale: Preference<Float> = storage.pageScale
    val singleNodeTest: Preference<Boolean> = storage.singleNodeTest
    val cleanupAutoEnabled: Preference<Boolean> = storage.cleanupAutoEnabled
    val cleanupPolicy: Preference<CleanupPolicy> = storage.cleanupPolicy
    val cleanupThresholdMb: Preference<Int> = storage.cleanupThresholdMb
    val cleanupIntervalHours: Preference<Int> = storage.cleanupIntervalHours
    val cleanupLastRunAt: Preference<Long> = storage.cleanupLastRunAt

    val customUserAgent: Preference<String> = storage.customUserAgent
    val effectiveUserAgent: String
        get() = NetworkConstants.resolveUserAgent(customUserAgent.value)

    val externalIpLookupUrl: Preference<String> = storage.externalIpLookupUrl

    fun onAppLanguageChange(language: AppLanguage) = appLanguage.set(language)

    fun onThemeModeChange(mode: ThemeMode) = themeMode.set(mode)

    fun onThemeSeedColorChange(argb: Long) = themeSeedColorArgb.set(argb)

    fun setPrivacyPolicyAccepted(accepted: Boolean) = privacyPolicyAccepted.set(accepted)

    fun setInitialSetupCompleted(completed: Boolean) = initialSetupCompleted.set(completed)

    fun applyCustomUserAgent(userAgent: String) {
        customUserAgent.set(userAgent)
        Clash.setCustomUserAgent(NetworkConstants.resolveUserAgent(userAgent))
    }
}
