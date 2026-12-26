package com.samluiz.gyst.data.sync

import com.samluiz.gyst.domain.model.sha256
import com.samluiz.gyst.domain.service.SyncConflictResolution
import com.samluiz.gyst.domain.service.SyncOutcome
import com.samluiz.gyst.domain.service.SyncPolicy
import com.samluiz.gyst.domain.service.SyncSource
import kotlinx.serialization.Serializable
import kotlin.time.Clock

@Serializable
data class DriveSyncMetadata(
    val autoSyncEnabled: Boolean = true,
    val lastSyncAtIso: String? = null,
    val lastSyncedRemoteModifiedAtIso: String? = null,
    val lastSyncedSha256: String? = null,
    val lastCloudBackupAtIso: String? = null,
    val pendingConflict: Boolean = false,
    val pendingConflictRemoteModifiedAtIso: String? = null,
)

interface DriveSyncMetadataStore {
    fun load(): DriveSyncMetadata

    fun save(metadata: DriveSyncMetadata)

    fun clearSyncAnchors() {
        val current = load()
        save(
            DriveSyncMetadata(
                autoSyncEnabled = current.autoSyncEnabled,
            ),
        )
    }
}

interface DriveBackupTransport {
    suspend fun findBackupFile(accessToken: String): DriveBackupFile?

    suspend fun createBackupFile(
        accessToken: String,
        content: ByteArray,
    ): DriveBackupFile?

    suspend fun updateBackupFile(
        accessToken: String,
        fileId: String,
        content: ByteArray,
    ): DriveBackupFile?

    suspend fun downloadBackupFile(
        accessToken: String,
        fileId: String,
    ): ByteArray

    suspend fun savePreviousSnapshot(
        accessToken: String,
        content: ByteArray,
    )
}

class DefaultDriveBackupTransport(
    private val client: GoogleDriveBackupClient,
) : DriveBackupTransport {
    override suspend fun findBackupFile(accessToken: String): DriveBackupFile? = client.findBackupFile(accessToken)

    override suspend fun createBackupFile(
        accessToken: String,
        content: ByteArray,
    ): DriveBackupFile? = client.createBackupFile(accessToken, content)

    override suspend fun updateBackupFile(
        accessToken: String,
        fileId: String,
        content: ByteArray,
    ): DriveBackupFile? = client.updateBackupFile(accessToken, fileId, content)

    override suspend fun downloadBackupFile(
        accessToken: String,
        fileId: String,
    ): ByteArray = client.downloadBackupFile(accessToken, fileId)

    override suspend fun savePreviousSnapshot(
        accessToken: String,
        content: ByteArray,
    ) {
        val fileName = PREVIOUS_BACKUP_FILE_NAME
        val existing = client.findFile(accessToken, fileName)
        if (existing == null) {
            client.createFile(
                accessToken = accessToken,
                fileName = fileName,
                content = content,
                contentTypeHeader = "application/octet-stream",
            )
        } else {
            client.updateFile(
                accessToken = accessToken,
                fileId = existing.id,
                fileName = fileName,
                content = content,
                contentTypeHeader = "application/octet-stream",
            )
        }
    }

    companion object {
        const val PREVIOUS_BACKUP_FILE_NAME = "gyst-backup-prev.db"
    }
}

interface LocalDatabaseAccess {
    suspend fun readDatabaseBytesOrNull(): ByteArray?

    suspend fun writeDatabaseBytes(rawSqliteBytes: ByteArray)
}

data class DriveSyncResult(
    val outcome: SyncOutcome,
    val metadata: DriveSyncMetadata,
    val source: SyncSource? = null,
    val policy: SyncPolicy = SyncPolicy.THREE_WAY_SAFE,
    val statusMessage: String? = null,
)

/**
 * Shared 3-way safe Google Drive sync engine used by both Android and Desktop.
 *
 * Guarantees:
 * - Never overwrites newer cloud or local edits silently (flags [SyncOutcome.CONFLICT_PENDING]).
 * - Deduplicates identical payloads via SHA-256 (0 bytes uploaded when unchanged).
 * - GZIP-compresses uploads while remaining backward-compatible with uncompressed `.db` backups.
 * - Saves a previous cloud safety snapshot before overwriting remote on explicit conflict resolution.
 */
class GoogleDriveSyncCoordinator(
    private val transport: DriveBackupTransport,
    private val metadataStore: DriveSyncMetadataStore,
    private val localDb: LocalDatabaseAccess,
    private val nowIso: () -> String = { Clock.System.now().toString() },
) {
    fun loadMetadata(): DriveSyncMetadata = metadataStore.load()

    fun setAutoSyncEnabled(enabled: Boolean): DriveSyncMetadata {
        val updated = metadataStore.load().copy(autoSyncEnabled = enabled)
        metadataStore.save(updated)
        return updated
    }

    fun recordRemoteBackupTimestamp(remoteModifiedAtIso: String?): DriveSyncMetadata {
        val current = metadataStore.load()
        val updated = current.copy(lastCloudBackupAtIso = remoteModifiedAtIso)
        metadataStore.save(updated)
        return updated
    }

    suspend fun sync(
        accessToken: String,
        silentAuto: Boolean = false,
        forceCheckRemote: Boolean = false,
    ): DriveSyncResult {
        val metadata = metadataStore.load()
        val localBytes = localDb.readDatabaseBytesOrNull()
        val localSha = localBytes?.let(::sha256)

        try {
            if (
                silentAuto &&
                !forceCheckRemote &&
                localSha != null &&
                localSha == metadata.lastSyncedSha256 &&
                !metadata.pendingConflict
            ) {
                return DriveSyncResult(
                    outcome = SyncOutcome.UP_TO_DATE,
                    metadata = metadata,
                    statusMessage = "Already up to date.",
                )
            }

            val remote = transport.findBackupFile(accessToken)
            if (remote == null && localBytes == null) {
                throw IllegalStateException("No local data available to sync.")
            }

            if (remote == null && localBytes != null) {
                val compressed = compressDatabasePayload(localBytes)
                val uploaded =
                    try {
                        transport.createBackupFile(accessToken, compressed)
                    } finally {
                        compressed.fill(0)
                    }
                val syncedIso =
                    uploaded?.modifiedAt?.toString()
                        ?: transport.findBackupFile(accessToken)?.modifiedAt?.toString()
                        ?: nowIso()
                val updated =
                    metadata.copy(
                        lastSyncAtIso = syncedIso,
                        lastSyncedRemoteModifiedAtIso = syncedIso,
                        lastSyncedSha256 = localSha,
                        lastCloudBackupAtIso = syncedIso,
                        pendingConflict = false,
                        pendingConflictRemoteModifiedAtIso = null,
                    )
                metadataStore.save(updated)
                return DriveSyncResult(
                    outcome = SyncOutcome.PUSHED,
                    metadata = updated,
                    source = SyncSource.LOCAL_TO_CLOUD,
                    statusMessage = "Uploaded local data to Google Drive.",
                )
            }

            val existingRemote = requireNotNull(remote)
            val remoteModifiedIso = existingRemote.modifiedAt?.toString()

            if (localBytes == null) {
                return pullRemoteBackup(
                    accessToken = accessToken,
                    remote = existingRemote,
                    metadata = metadata,
                    policy = SyncPolicy.THREE_WAY_SAFE,
                    statusMessage = "Recovered local data from Google Drive.",
                )
            }

            val localChanged = metadata.lastSyncedSha256 == null || localSha != metadata.lastSyncedSha256
            val remoteChanged =
                metadata.lastSyncedRemoteModifiedAtIso == null ||
                    (remoteModifiedIso != null && remoteModifiedIso != metadata.lastSyncedRemoteModifiedAtIso)

            return when {
                !localChanged && !remoteChanged -> {
                    val updated =
                        metadata.copy(
                            lastCloudBackupAtIso = remoteModifiedIso ?: metadata.lastCloudBackupAtIso,
                            pendingConflict = false,
                            pendingConflictRemoteModifiedAtIso = null,
                        )
                    metadataStore.save(updated)
                    DriveSyncResult(
                        outcome = SyncOutcome.UP_TO_DATE,
                        metadata = updated,
                        statusMessage = "Already up to date.",
                    )
                }

                localChanged && !remoteChanged -> {
                    pushToExistingRemote(
                        accessToken = accessToken,
                        remoteId = existingRemote.id,
                        localBytes = localBytes,
                        localSha = requireNotNull(localSha),
                        metadata = metadata,
                    )
                }

                !localChanged && remoteChanged -> {
                    pullRemoteIfDifferent(
                        accessToken = accessToken,
                        remote = existingRemote,
                        localSha = requireNotNull(localSha),
                        metadata = metadata,
                    )
                }

                else -> {
                    // Both sides appear changed (or first sync on a device with existing local + cloud data).
                    // Inspect content hash before flagging conflict to avoid false positives.
                    val downloaded = transport.downloadBackupFile(accessToken, existingRemote.id)
                    val remoteRaw =
                        try {
                            decompressDatabasePayloadIfNeeded(downloaded)
                        } catch (error: Throwable) {
                            downloaded.fill(0)
                            throw error
                        }
                    if (remoteRaw !== downloaded) downloaded.fill(0)
                    val remoteSha =
                        try {
                            sha256(remoteRaw)
                        } finally {
                            remoteRaw.fill(0)
                        }
                    when {
                        remoteSha == localSha -> {
                            val syncedIso = remoteModifiedIso ?: nowIso()
                            val updated =
                                metadata.copy(
                                    lastSyncAtIso = syncedIso,
                                    lastSyncedRemoteModifiedAtIso = syncedIso,
                                    lastSyncedSha256 = localSha,
                                    lastCloudBackupAtIso = syncedIso,
                                    pendingConflict = false,
                                    pendingConflictRemoteModifiedAtIso = null,
                                )
                            metadataStore.save(updated)
                            DriveSyncResult(
                                outcome = SyncOutcome.UP_TO_DATE,
                                metadata = updated,
                                statusMessage = "Already up to date.",
                            )
                        }

                        metadata.lastSyncedSha256 != null && remoteSha == metadata.lastSyncedSha256 -> {
                            // Remote content matches our last synced base even though modifiedTime drifted
                            // (e.g. Drive eventual consistency). Not a conflict — push local safely.
                            pushToExistingRemote(
                                accessToken = accessToken,
                                remoteId = existingRemote.id,
                                localBytes = localBytes,
                                localSha = requireNotNull(localSha),
                                metadata = metadata,
                            )
                        }

                        else -> {
                            val updated =
                                metadata.copy(
                                    lastCloudBackupAtIso = remoteModifiedIso ?: metadata.lastCloudBackupAtIso,
                                    pendingConflict = true,
                                    pendingConflictRemoteModifiedAtIso = remoteModifiedIso ?: nowIso(),
                                )
                            metadataStore.save(updated)
                            DriveSyncResult(
                                outcome = SyncOutcome.CONFLICT_PENDING,
                                metadata = updated,
                                statusMessage = "Sync conflict detected: choose local or cloud version.",
                            )
                        }
                    }
                }
            }
        } finally {
            localBytes?.fill(0)
        }
    }

    suspend fun resolveConflict(
        accessToken: String,
        resolution: SyncConflictResolution,
    ): DriveSyncResult {
        val metadata = metadataStore.load()
        return when (resolution) {
            SyncConflictResolution.KEEP_LOCAL -> {
                val localBytes =
                    localDb.readDatabaseBytesOrNull()
                        ?: throw IllegalStateException("Local database was not found")
                try {
                    val localSha = sha256(localBytes)
                    val remote = transport.findBackupFile(accessToken)
                    if (remote != null) {
                        // Best-effort safety snapshot of previous cloud state before overwriting
                        runCatching {
                            val previousRemoteBytes = transport.downloadBackupFile(accessToken, remote.id)
                            try {
                                transport.savePreviousSnapshot(accessToken, previousRemoteBytes)
                            } finally {
                                previousRemoteBytes.fill(0)
                            }
                        }
                        pushToExistingRemote(
                            accessToken = accessToken,
                            remoteId = remote.id,
                            localBytes = localBytes,
                            localSha = localSha,
                            metadata = metadata,
                            statusMessage = "Conflict resolved: local version uploaded.",
                        )
                    } else {
                        val compressed = compressDatabasePayload(localBytes)
                        val uploaded =
                            try {
                                transport.createBackupFile(accessToken, compressed)
                            } finally {
                                compressed.fill(0)
                            }
                        val syncedIso =
                            uploaded?.modifiedAt?.toString()
                                ?: transport.findBackupFile(accessToken)?.modifiedAt?.toString()
                                ?: nowIso()
                        val updated =
                            metadata.copy(
                                lastSyncAtIso = syncedIso,
                                lastSyncedRemoteModifiedAtIso = syncedIso,
                                lastSyncedSha256 = localSha,
                                lastCloudBackupAtIso = syncedIso,
                                pendingConflict = false,
                                pendingConflictRemoteModifiedAtIso = null,
                            )
                        metadataStore.save(updated)
                        DriveSyncResult(
                            outcome = SyncOutcome.PUSHED,
                            metadata = updated,
                            source = SyncSource.LOCAL_TO_CLOUD,
                            statusMessage = "Conflict resolved: local version uploaded.",
                        )
                    }
                } finally {
                    localBytes.fill(0)
                }
            }

            SyncConflictResolution.USE_CLOUD -> {
                val remote =
                    transport.findBackupFile(accessToken)
                        ?: throw IllegalStateException("No backup found on Google Drive")
                pullRemoteBackup(
                    accessToken = accessToken,
                    remote = remote,
                    metadata = metadata,
                    policy = SyncPolicy.OVERWRITE_LOCAL,
                    statusMessage = "Conflict resolved: cloud version applied.",
                )
            }
        }
    }

    suspend fun restoreFromCloud(accessToken: String): DriveSyncResult {
        val metadata = metadataStore.load()
        val remote =
            transport.findBackupFile(accessToken)
                ?: throw IllegalStateException("No backup found on Google Drive")
        return pullRemoteBackup(
            accessToken = accessToken,
            remote = remote,
            metadata = metadata,
            policy = SyncPolicy.OVERWRITE_LOCAL,
            statusMessage = "Backup restored from cloud.",
        )
    }

    private suspend fun pushToExistingRemote(
        accessToken: String,
        remoteId: String,
        localBytes: ByteArray,
        localSha: String,
        metadata: DriveSyncMetadata,
        statusMessage: String = "Synced local data to Google Drive.",
    ): DriveSyncResult {
        val compressed = compressDatabasePayload(localBytes)
        val uploaded =
            try {
                transport.updateBackupFile(accessToken, remoteId, compressed)
            } finally {
                compressed.fill(0)
            }
        val syncedIso =
            uploaded?.modifiedAt?.toString()
                ?: transport.findBackupFile(accessToken)?.modifiedAt?.toString()
                ?: nowIso()
        val updated =
            metadata.copy(
                lastSyncAtIso = syncedIso,
                lastSyncedRemoteModifiedAtIso = syncedIso,
                lastSyncedSha256 = localSha,
                lastCloudBackupAtIso = syncedIso,
                pendingConflict = false,
                pendingConflictRemoteModifiedAtIso = null,
            )
        metadataStore.save(updated)
        return DriveSyncResult(
            outcome = SyncOutcome.PUSHED,
            metadata = updated,
            source = SyncSource.LOCAL_TO_CLOUD,
            statusMessage = statusMessage,
        )
    }

    private suspend fun pullRemoteIfDifferent(
        accessToken: String,
        remote: DriveBackupFile,
        localSha: String,
        metadata: DriveSyncMetadata,
    ): DriveSyncResult {
        val downloaded = transport.downloadBackupFile(accessToken, remote.id)
        val raw =
            try {
                decompressDatabasePayloadIfNeeded(downloaded)
            } catch (error: Throwable) {
                downloaded.fill(0)
                throw error
            }
        if (raw !== downloaded) downloaded.fill(0)
        try {
            val remoteSha = sha256(raw)
            val syncedIso = remote.modifiedAt?.toString() ?: nowIso()
            if (remoteSha == localSha) {
                val updated =
                    metadata.copy(
                        lastSyncAtIso = syncedIso,
                        lastSyncedRemoteModifiedAtIso = syncedIso,
                        lastSyncedSha256 = localSha,
                        lastCloudBackupAtIso = syncedIso,
                        pendingConflict = false,
                        pendingConflictRemoteModifiedAtIso = null,
                    )
                metadataStore.save(updated)
                return DriveSyncResult(
                    outcome = SyncOutcome.UP_TO_DATE,
                    metadata = updated,
                    statusMessage = "Already up to date.",
                )
            }
            localDb.writeDatabaseBytes(raw)
            val updated =
                metadata.copy(
                    lastSyncAtIso = syncedIso,
                    lastSyncedRemoteModifiedAtIso = syncedIso,
                    lastSyncedSha256 = remoteSha,
                    lastCloudBackupAtIso = syncedIso,
                    pendingConflict = false,
                    pendingConflictRemoteModifiedAtIso = null,
                )
            metadataStore.save(updated)
            return DriveSyncResult(
                outcome = SyncOutcome.PULLED,
                metadata = updated,
                source = SyncSource.CLOUD_TO_LOCAL,
                statusMessage = "Synced newer cloud data to this device.",
            )
        } finally {
            raw.fill(0)
        }
    }

    private suspend fun pullRemoteBackup(
        accessToken: String,
        remote: DriveBackupFile,
        metadata: DriveSyncMetadata,
        policy: SyncPolicy,
        statusMessage: String,
    ): DriveSyncResult {
        val downloaded = transport.downloadBackupFile(accessToken, remote.id)
        val raw =
            try {
                decompressDatabasePayloadIfNeeded(downloaded)
            } catch (error: Throwable) {
                downloaded.fill(0)
                throw error
            }
        if (raw !== downloaded) downloaded.fill(0)
        try {
            val remoteSha = sha256(raw)
            localDb.writeDatabaseBytes(raw)
            val syncedIso = remote.modifiedAt?.toString() ?: nowIso()
            val updated =
                metadata.copy(
                    lastSyncAtIso = syncedIso,
                    lastSyncedRemoteModifiedAtIso = syncedIso,
                    lastSyncedSha256 = remoteSha,
                    lastCloudBackupAtIso = syncedIso,
                    pendingConflict = false,
                    pendingConflictRemoteModifiedAtIso = null,
                )
            metadataStore.save(updated)
            return DriveSyncResult(
                outcome = SyncOutcome.PULLED,
                metadata = updated,
                source = SyncSource.CLOUD_TO_LOCAL,
                policy = policy,
                statusMessage = statusMessage,
            )
        } finally {
            raw.fill(0)
        }
    }
}
