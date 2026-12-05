package io.github.lumine.melux.core.db

import androidx.room.RoomDatabaseConstructor

/** The platform builder lives in `jvmMain`; Room generates the implementation. */
@Suppress("NO_ACTUAL_FOR_EXPECT", "KotlinNoActualForExpect")
expect object MeluxDatabaseConstructor : RoomDatabaseConstructor<MeluxDatabase> {
    override fun initialize(): MeluxDatabase
}
