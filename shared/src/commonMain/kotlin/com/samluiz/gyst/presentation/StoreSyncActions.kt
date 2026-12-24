package com.samluiz.gyst.presentation

import com.samluiz.gyst.domain.service.AppUpdateService
import com.samluiz.gyst.domain.service.GoogleAuthSyncService
import com.samluiz.gyst.domain.service.SyncConflictResolution
import com.samluiz.gyst.domain.service.SyncOutcome
import com.samluiz.gyst.domain.usecase.SeedDataInitializer

internal class StoreSyncActions(
    private val googleAuthSyncService: GoogleAuthSyncService,
    private val appUpdateService: AppUpdateService,
    private val seedDataInitializer: SeedDataInitializer,
    private val persistentRuntimeCoordinator: PersistentRuntimeCoordinator,
    private val updateState: ((MainState) -> MainState) -> Unit,
    private val refresh: suspend (Boolean) -> Unit,
) {
    suspend fun signInGoogle() = googleAuthSyncService.signIn()

    suspend fun signOutGoogle() = googleAuthSyncService.signOut()

    suspend fun checkForUpdates() = appUpdateService.checkForUpdates(silent = false)

    suspend fun startUpdate() = appUpdateService.startUpdate()

    suspend fun setGoogleDriveAutoSync(enabled: Boolean) {
        googleAuthSyncService.setAutoSyncEnabled(enabled)
    }

    suspend fun syncGoogleDrive() {
        persistentRuntimeCoordinator.whileDatabaseIsQuiesced {
            googleAuthSyncService.syncNow()
        }
        seedDataInitializer.ensureSeedData()
        refresh(false)
    }

    suspend fun syncGoogleDriveAuto(forceCheckRemote: Boolean = false): SyncOutcome {
        val outcome =
            persistentRuntimeCoordinator.whileDatabaseIsQuiesced {
                googleAuthSyncService.syncIfAutoEnabled(forceCheckRemote = forceCheckRemote)
            }
        if (outcome == SyncOutcome.PULLED) {
            seedDataInitializer.ensureSeedData()
            refresh(false)
        }
        return outcome
    }

    suspend fun resolveGoogleDriveConflict(
        resolution: SyncConflictResolution,
        blockingRestoreToken: String,
    ) {
        val needsBlocking = resolution == SyncConflictResolution.USE_CLOUD
        if (needsBlocking) {
            updateState { it.copy(isLoading = true, blockingMessage = blockingRestoreToken) }
        }
        try {
            persistentRuntimeCoordinator.whileDatabaseIsQuiesced {
                googleAuthSyncService.resolveSyncConflict(resolution)
            }
            if (needsBlocking) {
                seedDataInitializer.ensureSeedData()
            }
            refresh(false)
        } finally {
            if (needsBlocking) {
                updateState { it.copy(blockingMessage = null) }
            }
        }
    }

    suspend fun restoreFromGoogleDrive(
        overwriteLocal: Boolean,
        blockingRestoreToken: String,
    ) {
        updateState { it.copy(isLoading = true, blockingMessage = blockingRestoreToken) }
        try {
            persistentRuntimeCoordinator.whileDatabaseIsQuiesced {
                googleAuthSyncService.restoreFromCloud(overwriteLocal)
            }
            seedDataInitializer.ensureSeedData()
            refresh(false)
        } finally {
            updateState { it.copy(blockingMessage = null) }
        }
    }
}
