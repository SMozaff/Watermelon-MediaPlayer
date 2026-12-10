package com.watermelon.storage.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.watermelon.storage.db.migrations.MigrationV1ToV2
import com.watermelon.storage.db.migrations.MigrationV2ToV3
import com.watermelon.storage.db.migrations.MigrationV3ToV4
import com.watermelon.storage.db.migrations.MigrationV4ToV5
import com.watermelon.storage.db.migrations.MigrationV5ToV6
import com.watermelon.storage.db.migrations.MigrationV6ToV7
import com.watermelon.storage.db.migrations.MigrationV7ToV8
import com.watermelon.storage.db.migrations.MigrationV8ToV9
import com.watermelon.storage.db.migrations.MigrationV9ToV10
import com.watermelon.storage.db.migrations.MigrationV10ToV11
import com.watermelon.storage.db.migrations.MigrationV11ToV12

/**
 * Hand-written [SQLiteOpenHelper] (no Room). Schema is frozen — Handover §2.2 / Manifest §10.1.
 *
 * Migration policy (Manifest §10.1 "Migration Rules"):
 *  - [onUpgrade] iterates oldVersion → newVersion applying ordered, idempotent steps.
 *  - Every step guards with `IF NOT EXISTS`; drop-and-recreate is forbidden.
 *  - `PlaybackPositions` and `SubtitleOffsets` are never dropped or truncated.
 */
class WatermelonDatabase(context: Context) : SQLiteOpenHelper(
    context, DATABASE_NAME, null, DATABASE_VERSION
) {

    override fun onCreate(db: SQLiteDatabase) {
        createBaselineV1(db)
        runMigrations(db, fromVersion = 1, toVersion = DATABASE_VERSION)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        runMigrations(db, fromVersion = oldVersion, toVersion = newVersion)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    private fun runMigrations(db: SQLiteDatabase, fromVersion: Int, toVersion: Int) {
        com.watermelon.common.util.FileLogger.diagnostic("Database", "migration_from", fromVersion.toLong())
        com.watermelon.common.util.FileLogger.diagnostic("Database", "migration_target", toVersion.toLong())
        for (version in fromVersion until toVersion) {
            com.watermelon.common.util.FileLogger.diagnostic("Database", "migration_step", version.toLong())
            // SQLiteOpenHelper stamps the new version even if this loop does nothing, so an
            // unregistered step would silently mark the DB migrated while its schema stayed
            // old. Fail loudly instead. [DATABASE_VERSION] is derived from the same ladder,
            // so this can only trigger if a caller passes a bogus target version.
            val step = MIGRATION_STEPS.getOrNull(version - 1)
                ?: error("no migration registered for database version $version")
            step(db)
        }
        com.watermelon.common.util.FileLogger.diagnostic("Database", "migration_complete", toVersion.toLong())
    }

    private fun createBaselineV1(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS MediaItems (
                mediaId      TEXT PRIMARY KEY,
                fileSize     INTEGER NOT NULL,
                displayName  TEXT NOT NULL,
                parentFolder TEXT NOT NULL,
                durationMs   INTEGER,
                width        INTEGER,
                height       INTEGER,
                mimeType     TEXT
            );
            """.trimIndent()
        )
        // NOTE: `Folders` is legacy/unused — the folder tree and per-folder item counts shown
        // in the UI are computed live by Phase1Sweep/FolderRepositoryImpl from MediaStore, and
        // "Recently Added"/other playlist counts come from MediaItems via PlaylistRepositoryImpl.
        // Nothing reads or writes this table. It's kept in the v1 baseline (rather than dropped)
        // because the schema/migration ladder is frozen and version-gated (Manifest §10.1) —
        // dropping a table that already exists in every installed database would need its own
        // migration step for no real benefit, since an empty, untouched table costs nothing.
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS Folders (
                folderPath    TEXT PRIMARY KEY,
                displayName   TEXT NOT NULL,
                itemCount     INTEGER DEFAULT 0,
                lastScannedAt INTEGER
            );
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS PlaybackPositions (
                mediaId    TEXT NOT NULL,
                fileSize   INTEGER NOT NULL,
                positionMs INTEGER NOT NULL,
                updatedAt  INTEGER,
                PRIMARY KEY (mediaId, fileSize)
            );
            """.trimIndent()
        )
    }

    companion object {
        const val DATABASE_NAME = "watermelon.db"

        /**
         * The ordered migration ladder. Index 0 is v1→v2, index 1 is v2→v3, and so on.
         *
         * This is the single source of truth for both execution order and the database
         * version: [DATABASE_VERSION] is derived from the list's size. Previously the
         * version was a second hand-maintained constant (`12`) plus an independent `when`
         * ladder, so adding a step without bumping the constant (or bumping the constant
         * without registering a step) silently shipped a database with the wrong schema.
         * The migration instrumented tests assert the ladder covers every shipped version.
         */
        internal val MIGRATION_STEPS: List<(SQLiteDatabase) -> Unit> = listOf(
            MigrationV1ToV2::migrate,
            MigrationV2ToV3::migrate,
            MigrationV3ToV4::migrate,
            MigrationV4ToV5::migrate,
            MigrationV5ToV6::migrate,
            MigrationV6ToV7::migrate,
            MigrationV7ToV8::migrate,
            MigrationV8ToV9::migrate,
            MigrationV9ToV10::migrate,
            MigrationV10ToV11::migrate,
            MigrationV11ToV12::migrate,
        )

        /** One past the last registered step: every shipped version has an upgrade path. */
        val DATABASE_VERSION: Int = MIGRATION_STEPS.size + 1
    }
}