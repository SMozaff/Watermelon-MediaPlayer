package com.watermelon.storage.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM-level guard on the database version contract.
 *
 * SQLite itself cannot run in a plain JVM unit test (the android.jar stubs throw), but the
 * ladder's shape and the derived version can be checked here in milliseconds while the
 * instrumented [ExtendedMigrationLadderTest] checks the actual SQL. Between them there is no
 * way to bump one without the other.
 */
class DatabaseVersionTest {

    @Test
    fun `database version is one past the last registered migration step`() {
        assertTrue("the migration ladder must not be empty", WatermelonDatabase.MIGRATION_STEPS.isNotEmpty())
        assertEquals(
            WatermelonDatabase.MIGRATION_STEPS.size + 1,
            WatermelonDatabase.DATABASE_VERSION,
        )
    }

    @Test
    fun `ladder length matches the shipped schema version`() {
        assertEquals(
            "a new migration step must also update this expectation and the instrumented " +
                "schema assertions in ExtendedMigrationLadderTest",
            11,
            WatermelonDatabase.MIGRATION_STEPS.size,
        )
        assertEquals(12, WatermelonDatabase.DATABASE_VERSION)
    }
}
