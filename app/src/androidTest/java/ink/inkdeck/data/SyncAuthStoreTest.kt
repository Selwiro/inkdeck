package ink.inkdeck.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SyncAuthStoreTest {

    @Test
    fun savesEncryptedLoadsAndClearsHostKey() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsName = "test_sync_auth_${System.nanoTime()}"
        try {
            val store = SyncAuthStore(context, prefsName)
            val original = SyncAuthConfig(
                hkey = "secret-hkey-for-test-123",
                endpoint = "https://sync.ankiweb.net/",
            )
            store.save(original)

            val raw = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
                .all.values.joinToString("|")
            assertFalse("明文 hkey 不应出现在 SharedPreferences 中", raw.contains(original.hkey))
            assertTrue("应保存了密文", raw.isNotBlank())
            assertEquals(original, SyncAuthStore(context, prefsName).load())

            store.clear()
            assertNull(SyncAuthStore(context, prefsName).load())
        } finally {
            context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
}
