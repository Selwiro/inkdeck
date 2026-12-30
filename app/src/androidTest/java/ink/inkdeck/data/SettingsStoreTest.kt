package ink.inkdeck.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** T042：自动播放开关默认开启，修改后写 SharedPreferences，重启（新实例）仍保持。 */
@RunWith(AndroidJUnit4::class)
class SettingsStoreTest {

    @Test
    fun audioAutoplaySwitchPersistsAcrossInstances() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsName = "test_settings_${System.nanoTime()}"
        try {
            val store = SettingsStore(context, prefsName)
            assertTrue("默认应开启自动播放", store.audioAutoplay)
            store.updateAudioAutoplay(false)
            assertFalse(store.audioAutoplay)

            val reopened = SettingsStore(context, prefsName)
            assertFalse("重启后应保持关闭", reopened.audioAutoplay)
            reopened.updateAudioAutoplay(true)
            assertTrue(SettingsStore(context, prefsName).audioAutoplay)
        } finally {
            context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
}
