package com.lezzetasistani.app.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lezzetasistani.app.update.UpdateManager
import com.lezzetasistani.app.update.UpdateState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class UpdateViewModel(application: Application) : AndroidViewModel(application) {

    private val updateManager = UpdateManager()
    val updateState: StateFlow<UpdateState> = updateManager.updateState

    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var hasCheckedInSession = false

    fun checkForUpdatesIfNeeded() {
        if (hasCheckedInSession) return
        hasCheckedInSession = true
        val skippedVersion = prefs.getString(KEY_SKIPPED_VERSION, null)
        viewModelScope.launch {
            updateManager.checkForUpdates(skippedVersion = skippedVersion)
        }
    }

    fun startDownloadAndInstall(downloadUrl: String) {
        val current = updateState.value
        val expectedSize = (current as? UpdateState.UpdateAvailable)?.assetSizeBytes ?: 0L
        viewModelScope.launch {
            updateManager.startDownloadAndInstall(
                context = getApplication(),
                downloadUrl = downloadUrl,
                expectedSizeBytes = expectedSize
            )
        }
    }

    fun installDownloadedApk() {
        val current = updateState.value
        if (current is UpdateState.ReadyToInstall) {
            updateManager.installApk(getApplication(), current.apkFile)
        }
    }

    fun openInstallPermissionSettings() {
        updateManager.openInstallPermissionSettings(getApplication())
    }

    fun onAppResumed() {
        updateManager.retryInstallIfPermitted(getApplication())
    }

    fun skipVersion(version: String) {
        prefs.edit().putString(KEY_SKIPPED_VERSION, version.trim()).apply()
        updateManager.dismissUpdate()
    }

    fun dismissUpdate() {
        updateManager.dismissUpdate()
    }

    companion object {
        private const val PREFS_NAME = "lezzet_asistani_update_prefs"
        private const val KEY_SKIPPED_VERSION = "skipped_version"
    }
}
