package com.samluiz.gyst.data.sync

import com.samluiz.gyst.domain.service.GoogleSyncState
import com.samluiz.gyst.domain.service.SyncConflictResolution
import com.samluiz.gyst.domain.service.SyncOutcome
import com.samluiz.gyst.presentation.CloudSyncStatus
import com.samluiz.gyst.presentation.cloudSyncStatus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class GoogleDriveSyncCoordinatorTest {
    private class InMemoryMetadataStore(
        var current: DriveSyncMetadata = DriveSyncMetadata(),
    ) : DriveSyncMetadataStore {
        override fun load(): DriveSyncMetadata = current

        override fun save(metadata: DriveSyncMetadata) {
            current = metadata
        }
    }

    private class FakeLocalDb(
        var bytes: ByteArray? = "SQLite format 3\u0000initial-local-db-content".encodeToByteArray(),
    ) : LocalDatabaseAccess {
        var writeCount = 0

        override suspend fun readDatabaseBytesOrNull(): ByteArray? = bytes?.copyOf()

        override suspend fun writeDatabaseBytes(rawSqliteBytes: ByteArray) {
            writeCount++
            bytes = rawSqliteBytes.copyOf()
        }
    }

    private class FakeTransport : DriveBackupTransport {
        var remoteBytes: ByteArray? = null
        var remoteModifiedAt: Instant? = null
        var previousSnapshotBytes: ByteArray? = null
        var findCalls = 0
        var uploadCalls = 0
        var downloadCalls = 0
        var failNextWith: Throwable? = null
        var clockTick = 1

        private fun nextInstant(): Instant = Instant.parse("2026-12-23T21:0${clockTick++}:00Z")

        private fun maybeFail() {
            failNextWith?.let {
                failNextWith = null
                throw it
            }
        }

        override suspend fun findBackupFile(accessToken: String): DriveBackupFile? {
            maybeFail()
            findCalls++
            if (remoteBytes == null) return null
            return DriveBackupFile(id = "file-1", modifiedAt = remoteModifiedAt)
        }

        override suspend fun createBackupFile(
            accessToken: String,
            content: ByteArray,
        ): DriveBackupFile? {
            maybeFail()
            uploadCalls++
            remoteBytes = content.copyOf()
            remoteModifiedAt = nextInstant()
            return DriveBackupFile(id = "file-1", modifiedAt = remoteModifiedAt)
        }

        override suspend fun updateBackupFile(
            accessToken: String,
            fileId: String,
            content: ByteArray,
        ): DriveBackupFile? {
            maybeFail()
            uploadCalls++
            remoteBytes = content.copyOf()
            remoteModifiedAt = nextInstant()
            return DriveBackupFile(id = fileId, modifiedAt = remoteModifiedAt)
        }

        override suspend fun downloadBackupFile(
            accessToken: String,
            fileId: String,
        ): ByteArray {
            maybeFail()
            downloadCalls++
            return requireNotNull(remoteBytes).copyOf()
        }

        override suspend fun savePreviousSnapshot(
            accessToken: String,
            content: ByteArray,
        ) {
            previousSnapshotBytes = content.copyOf()
        }
    }

    @Test
    fun firstPushUploadsCompressedPayloadAndSkipsRedundantAutoSync() =
        runTest {
            val metaStore = InMemoryMetadataStore()
            val localDb = FakeLocalDb()
            val transport = FakeTransport()
            val coordinator = GoogleDriveSyncCoordinator(transport, metaStore, localDb)

            val first = coordinator.sync(accessToken = "tok", silentAuto = true)
            assertEquals(SyncOutcome.PUSHED, first.outcome)
            assertEquals(1, transport.uploadCalls)
            assertNotNull(transport.remoteBytes)
            assertTrue(isGzipPayload(transport.remoteBytes!!), "Uploaded backup should be GZIP compressed")
            assertFalse(first.metadata.pendingConflict)

            // Silent auto-sync with unchanged local DB must short-circuit with 0 network calls!
            val findCallsBefore = transport.findCalls
            val second = coordinator.sync(accessToken = "tok", silentAuto = true, forceCheckRemote = false)
            assertEquals(SyncOutcome.UP_TO_DATE, second.outcome)
            assertEquals(findCallsBefore, transport.findCalls)
            assertEquals(1, transport.uploadCalls)
        }

    @Test
    fun pullsNewerCloudBackupWhenLocalIsUnchangedIncludingLegacyUncompressedPayload() =
        runTest {
            val metaStore = InMemoryMetadataStore()
            val localDb = FakeLocalDb("SQLite format 3\u0000v1".encodeToByteArray())
            val transport = FakeTransport()
            val coordinator = GoogleDriveSyncCoordinator(transport, metaStore, localDb)

            assertEquals(SyncOutcome.PUSHED, coordinator.sync("tok").outcome)

            // Another device uploads a legacy uncompressed SQLite backup
            val remoteV2 = "SQLite format 3\u0000v2-from-desktop".encodeToByteArray()
            transport.remoteBytes = remoteV2.copyOf()
            transport.remoteModifiedAt = Instant.parse("2026-12-23T22:30:00Z")

            val result = coordinator.sync("tok", silentAuto = true, forceCheckRemote = true)
            assertEquals(SyncOutcome.PULLED, result.outcome)
            assertContentEquals(remoteV2, localDb.bytes)
            assertFalse(result.metadata.pendingConflict)
            assertEquals(1, localDb.writeCount)
        }

    @Test
    fun flagsConflictWithoutOverwritingWhenBothSidesChangedAndSavesSafetySnapshotOnKeepLocal() =
        runTest {
            val metaStore = InMemoryMetadataStore()
            val localDb = FakeLocalDb("SQLite format 3\u0000base".encodeToByteArray())
            val transport = FakeTransport()
            val coordinator = GoogleDriveSyncCoordinator(transport, metaStore, localDb)

            assertEquals(SyncOutcome.PUSHED, coordinator.sync("tok").outcome)

            // Both local and cloud diverge!
            val localDiverged = "SQLite format 3\u0000local-edit".encodeToByteArray()
            val remoteDiverged = "SQLite format 3\u0000cloud-edit".encodeToByteArray()
            localDb.bytes = localDiverged.copyOf()
            transport.remoteBytes = compressDatabasePayload(remoteDiverged)
            transport.remoteModifiedAt = Instant.parse("2026-12-23T23:00:00Z")

            val conflict = coordinator.sync("tok", silentAuto = true, forceCheckRemote = true)
            assertEquals(SyncOutcome.CONFLICT_PENDING, conflict.outcome)
            assertTrue(conflict.metadata.pendingConflict)
            // Neither local nor remote was silently overwritten!
            assertContentEquals(localDiverged, localDb.bytes)
            assertEquals(
                CloudSyncStatus.CONFLICT,
                cloudSyncStatus(
                    GoogleSyncState(
                        isAvailable = true,
                        isSignedIn = true,
                        pendingConflict = true,
                    ),
                ),
            )

            // Resolve with KEEP_LOCAL -> saves remote safety snapshot before overwriting remote
            val resolved = coordinator.resolveConflict("tok", SyncConflictResolution.KEEP_LOCAL)
            assertEquals(SyncOutcome.PUSHED, resolved.outcome)
            assertFalse(resolved.metadata.pendingConflict)
            assertNotNull(transport.previousSnapshotBytes)
            assertContentEquals(
                remoteDiverged,
                decompressDatabasePayloadIfNeeded(transport.previousSnapshotBytes!!),
            )
            assertContentEquals(
                localDiverged,
                decompressDatabasePayloadIfNeeded(transport.remoteBytes!!),
            )
        }

    @Test
    fun networkFailurePreservesLocalDataAndSyncMetadataUntouched() =
        runTest {
            val metaStore = InMemoryMetadataStore()
            val initialBytes = "SQLite format 3\u0000safe-local".encodeToByteArray()
            val localDb = FakeLocalDb(initialBytes.copyOf())
            val transport = FakeTransport()
            val coordinator = GoogleDriveSyncCoordinator(transport, metaStore, localDb)

            val baseline = coordinator.sync("tok")
            assertEquals(SyncOutcome.PUSHED, baseline.outcome)

            // Simulate local edit + HTTP 503 failure
            val edited = "SQLite format 3\u0000edited-offline".encodeToByteArray()
            localDb.bytes = edited.copyOf()
            transport.failNextWith = IllegalStateException("Google API error (503)")

            assertFailsWith<IllegalStateException> {
                coordinator.sync("tok")
            }
            assertContentEquals(edited, localDb.bytes)
            assertEquals(baseline.metadata, metaStore.load())
        }

    @Test
    fun staleRemoteModifiedTimeWithoutContentChangeDoesNotCauseFalseConflict() =
        runTest {
            val metaStore = InMemoryMetadataStore()
            val localDb = FakeLocalDb("SQLite format 3\u0000base-v1".encodeToByteArray())
            val transport = FakeTransport()
            val coordinator = GoogleDriveSyncCoordinator(transport, metaStore, localDb)

            assertEquals(SyncOutcome.PUSHED, coordinator.sync("tok").outcome)

            // Simulate Google Drive metadata timestamp drift while remote content is still base-v1
            transport.remoteModifiedAt = Instant.parse("2026-12-23T23:55:00Z")
            // User edits local DB
            val localV2 = "SQLite format 3\u0000local-v2".encodeToByteArray()
            localDb.bytes = localV2.copyOf()

            val result = coordinator.sync("tok", silentAuto = true, forceCheckRemote = true)
            assertEquals(SyncOutcome.PUSHED, result.outcome)
            assertFalse(result.metadata.pendingConflict)
            assertContentEquals(localV2, decompressDatabasePayloadIfNeeded(transport.remoteBytes!!))
        }
}
