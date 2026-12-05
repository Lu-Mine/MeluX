package io.github.lumine.melux.core.prefs

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.FileSystem

class AppPreferencesTest {
    @Test
    fun `corrupt preferences recover to defaults and subsequent writes survive restart`() = runTest {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "melux-preferences-${Random.nextLong()}"
        val file = dir / "settings.preferences_pb"
        val fs = FileSystem.SYSTEM
        fs.createDirectory(dir, mustCreate = true)
        suspend fun open(block: suspend (AppPreferences) -> Unit) {
            val job = SupervisorJob(coroutineContext[Job])
            val store = PreferenceDataStoreFactory.createWithPath(
                corruptionHandler = AppPreferences.corruptionHandler,
                scope = CoroutineScope(coroutineContext + job),
                produceFile = { file },
            )
            try {
                block(AppPreferences(store))
            } finally {
                job.cancelAndJoin()
            }
        }
        try {
            fs.write(file) { writeByte(0xff) } // Truncated protobuf varint.
            open { preferences ->
                assertNull(preferences.defaultProviderId.first())
                assertFalse(preferences.sidebarCollapsed.first())
                preferences.setDefaultProviderId("org.working")
            }
            open { preferences -> assertEquals("org.working", preferences.defaultProviderId.first()) }
        } finally {
            fs.deleteRecursively(dir)
        }
    }
}
