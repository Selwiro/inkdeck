package ink.inkdeck.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SyncEngineTest {

    private class FakeData : SyncDataSource {
        var loginResult: Result<SyncAuthConfig> = Result.success(SyncAuthConfig("hkey", null, "u"))
        var syncResult: Result<SyncCollectionResult> =
            Result.success(SyncCollectionResult(SyncRequired.NO_CHANGES, 0, "", null, 1))
        var mediaStatuses = ArrayDeque<Result<MediaSyncSnapshot>>().apply {
            addLast(Result.success(MediaSyncSnapshot(false, "1", "", "")))
        }
        var fullError: Throwable? = null
        val fullCalls = mutableListOf<Pair<Boolean, Int?>>()
        var abortSyncCalls = 0
        var abortMediaCalls = 0
        var mediaSyncCalls = 0
        var lastMediaEndpoint: String? = null

        override suspend fun login(username: String, password: String, endpoint: String?): SyncAuthConfig =
            loginResult.getOrThrow()

        override suspend fun syncCollection(auth: SyncAuthConfig, syncMedia: Boolean): SyncCollectionResult =
            syncResult.getOrThrow()

        override suspend fun fullUploadOrDownload(auth: SyncAuthConfig, upload: Boolean, serverUsn: Int?) {
            fullCalls += upload to serverUsn
            fullError?.let { throw it }
        }

        override suspend fun mediaSyncStatus(): MediaSyncSnapshot =
            (mediaStatuses.removeFirstOrNull() ?: Result.success(MediaSyncSnapshot(false, "1", "", "")))
                .getOrThrow()

        override suspend fun syncMedia(auth: SyncAuthConfig) {
            mediaSyncCalls++
            lastMediaEndpoint = auth.endpoint
        }

        override suspend fun abortSync() { abortSyncCalls++ }
        override suspend fun abortMediaSync() { abortMediaCalls++ }
    }

    private class FakeStorage : SyncAuthStorage {
        var value: SyncAuthConfig? = null
        var cleared = false
        override fun load(): SyncAuthConfig? = value
        override fun save(auth: SyncAuthConfig) { value = auth }
        override fun clear() { value = null; cleared = true }
    }

    private class FakeHost : SyncHost {
        var backups = 0
        var restores = 0
        var replaced = 0
        override suspend fun backupCurrent(): File {
            backups++
            return File("/tmp/fake-safety.colpkg")
        }
        override suspend fun restoreBackup(file: File) { restores++ }
        override fun onCollectionReplaced() { replaced++ }
    }

    private fun engine(data: FakeData, storage: FakeStorage = FakeStorage(), host: FakeHost = FakeHost()) =
        SyncEngine(data, storage, host, CoroutineScope(Dispatchers.Unconfined), pollDelayMs = 1)

    private fun awaitState(engine: SyncEngine, predicate: (SyncState) -> Boolean) = runBlocking {
        withTimeout(2_000) {
            while (!predicate(engine.state)) delay(5)
        }
    }

    @Test
    fun loginSavesEncryptedAuthAndLogoutClearsIt() {
        val data = FakeData()
        val storage = FakeStorage()
        val engine = engine(data, storage)
        engine.login("user@example.com", "pw")
        assertTrue(engine.state is SyncState.Idle)
        assertEquals("hkey", storage.value?.hkey)
        assertEquals("user@example.com", storage.value?.username)

        engine.logout()
        assertTrue(engine.state is SyncState.LoggedOut)
        assertNull(storage.value)
        assertTrue(storage.cleared)
    }

    @Test
    fun normalSyncWaitsForMediaAndSucceeds() = runBlocking {
        val data = FakeData()
        data.mediaStatuses = ArrayDeque<Result<MediaSyncSnapshot>>().apply {
            addLast(Result.success(MediaSyncSnapshot(true, "10", "2", "1")))
            addLast(Result.success(MediaSyncSnapshot(false, "10", "2", "1")))
        }
        val engine = engine(data)
        engine.login("u", "p")
        engine.sync()
        awaitState(engine) { it is SyncState.Success }
        assertEquals("2", engine.mediaProgress?.added)
        assertEquals(1, data.mediaSyncCalls)
    }

    @Test
    fun fullSyncRequiresConfirmationAndDownloadBacksUpAndReplaces() = runBlocking {
        val data = FakeData()
        val host = FakeHost()
        data.syncResult = Result.success(
            SyncCollectionResult(SyncRequired.FULL_SYNC, 42, "server msg", null, 1),
        )
        val engine = engine(data, host = host)
        engine.login("u", "p")
        engine.sync()
        awaitState(engine) { it is SyncState.FullSyncRequired }
        assertEquals(0, host.backups)

        engine.confirmFullSync(upload = false)
        awaitState(engine) { it is SyncState.Success }
        assertEquals(1, host.backups)
        assertEquals(1, host.replaced)
        assertEquals(listOf(false to 42), data.fullCalls)
        assertTrue((engine.state as SyncState.Success).collectionReplaced)
    }

    @Test
    fun newEndpointFromFirstSyncIsUsedForMediaSync() = runBlocking {
        val data = FakeData()
        data.syncResult = Result.success(
            SyncCollectionResult(
                SyncRequired.NORMAL_SYNC,
                0,
                "",
                "https://sync12.ankiweb.net/",
                1,
            ),
        )
        val storage = FakeStorage()
        val engine = engine(data, storage)
        engine.login("u", "p")
        engine.sync()
        awaitState(engine) { it is SyncState.Success }
        assertEquals("https://sync12.ankiweb.net/", engine.auth?.endpoint)
        assertEquals("https://sync12.ankiweb.net/", data.lastMediaEndpoint)
        assertEquals("https://sync12.ankiweb.net/", storage.value?.endpoint)
    }

    @Test
    fun fullUploadDoesNotBackupAndUsesServerUsn() = runBlocking {
        val data = FakeData()
        val host = FakeHost()
        data.syncResult = Result.success(
            SyncCollectionResult(SyncRequired.FULL_UPLOAD, 7, "", null, 1),
        )
        val engine = engine(data, host = host)
        engine.login("u", "p")
        engine.sync()
        awaitState(engine) { it is SyncState.FullSyncRequired }
        engine.confirmFullSync(upload = true)
        awaitState(engine) { it is SyncState.Success }
        assertEquals(0, host.backups)
        assertEquals(listOf(true to 7), data.fullCalls)
    }

    @Test
    fun fullSyncAllowsUploadWhenBothDirectionsAllowedAndKeepsServerMessage() = runBlocking {
        val data = FakeData()
        val host = FakeHost()
        data.syncResult = Result.success(
            SyncCollectionResult(SyncRequired.FULL_SYNC, 9, "server notice", null, 1),
        )
        val engine = engine(data, host = host)
        engine.login("u", "p")
        engine.sync()
        awaitState(engine) { it is SyncState.FullSyncRequired }
        assertEquals("server notice", engine.serverMessage)
        engine.confirmFullSync(upload = true)
        awaitState(engine) { it is SyncState.Success }
        assertEquals(listOf(true to 9), data.fullCalls)
        assertEquals(0, host.backups)
    }

    @Test
    fun fullDownloadFailureRestoresSafetyBackup() = runBlocking {
        val data = FakeData()
        val host = FakeHost()
        data.syncResult = Result.success(
            SyncCollectionResult(SyncRequired.FULL_DOWNLOAD, 3, "", null, 1),
        )
        data.fullError = IllegalStateException("download failed")
        val engine = engine(data, host = host)
        engine.login("u", "p")
        engine.sync()
        awaitState(engine) { it is SyncState.FullSyncRequired }
        engine.confirmFullSync(upload = false)
        awaitState(engine) { it is SyncState.Failed }
        assertEquals(1, host.backups)
        assertEquals(1, host.restores)
    }

    @Test
    fun abortCallsBothSyncAndMediaAbort() {
        val data = FakeData()
        val engine = engine(data)
        engine.login("u", "p")
        engine.abort()
        assertTrue(data.abortSyncCalls == 1)
        assertTrue(data.abortMediaCalls == 1)
    }

    @Test
    fun mediaSyncErrorFailsTheSync() = runBlocking {
        val data = FakeData()
        data.mediaStatuses = ArrayDeque<Result<MediaSyncSnapshot>>().apply {
            addLast(Result.failure(IllegalStateException("media failed")))
        }
        val engine = engine(data)
        engine.login("u", "p")
        engine.sync()
        awaitState(engine) { it is SyncState.Failed }
        assertTrue((engine.state as SyncState.Failed).message.contains("media failed"))
    }

    @Test
    fun loginFailureShowsError() {
        val data = FakeData()
        data.loginResult = Result.failure(IllegalStateException("bad password"))
        val engine = engine(data)
        engine.login("u", "p")
        assertTrue(engine.state is SyncState.Failed)
        assertTrue((engine.state as SyncState.Failed).message.contains("bad password"))
    }
}
