package io.github.lumine.melux.core.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.github.lumine.melux.core.platform.MeluxPaths
import kotlinx.coroutines.Dispatchers

/** Room generates the `actual` constructor; only the file-system bound builder is platform code. */
fun createMeluxDatabase(): MeluxDatabase {
    MeluxPaths.ensureDirectories()
    return Room.databaseBuilder<MeluxDatabase>(name = MeluxPaths.database.toAbsolutePath().toString())
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addMigrations(*MeluxDatabase.MIGRATIONS)
        .build()
}
