package com.localmusic.data

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers

@Database(entities = [TrackRow::class, SourceRow::class, PlaylistRow::class, PlaylistEntryRow::class,
    FavoriteRow::class, LyricsRow::class, LyricsSelectionRow::class, SessionRow::class,
    SessionProblemRow::class, ResumeRow::class, FolderGrantRow::class, LibraryExtraRow::class, FileEditRow::class, PlayCountRow::class,
    DiscoveryArtistRow::class, DiscoveryResultRow::class, NotInterestedRow::class], version = 7, exportSchema = true)
@ConstructedBy(PlayerDatabaseConstructor::class)
abstract class PlayerDatabase : RoomDatabase() { abstract fun records(): PlayerDao }

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object PlayerDatabaseConstructor : RoomDatabaseConstructor<PlayerDatabase> {
    override fun initialize(): PlayerDatabase
}

object PlayerMigrations {
    /** Adds only the three discovery tables; every existing table and row is left as it is. */
    val from6To7 = object : Migration(6, 7) {
        override fun migrate(connection: SQLiteConnection) {
            connection.execSQL("CREATE TABLE IF NOT EXISTS `discovery_artist` (`artistKey` TEXT NOT NULL, `channelId` TEXT NOT NULL, `name` TEXT NOT NULL, `photoUrl` TEXT, `chosen` INTEGER NOT NULL, `matchedAtMs` INTEGER NOT NULL, PRIMARY KEY(`artistKey`))")
            connection.execSQL("CREATE TABLE IF NOT EXISTS `discovery_result` (`artistKey` TEXT NOT NULL, `channelId` TEXT NOT NULL, `payload` TEXT NOT NULL, `fetchedAtMs` INTEGER NOT NULL, PRIMARY KEY(`artistKey`))")
            connection.execSQL("CREATE TABLE IF NOT EXISTS `discovery_not_interested` (`channelId` TEXT NOT NULL, `name` TEXT NOT NULL, `addedAtMs` INTEGER NOT NULL, PRIMARY KEY(`channelId`))")
        }
    }
    /** Adds only the new play_count table; every existing table and row is left as it is. */
    val from5To6 = object : Migration(5, 6) {
        override fun migrate(connection: SQLiteConnection) {
            connection.execSQL("CREATE TABLE IF NOT EXISTS `play_count` (`trackId` TEXT NOT NULL, `plays` INTEGER NOT NULL, `lastPlayedAtMs` INTEGER NOT NULL, PRIMARY KEY(`trackId`), FOREIGN KEY(`trackId`) REFERENCES `track`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )")
        }
    }
    val from4To5 = object : Migration(4, 5) {
        override fun migrate(connection: SQLiteConnection) {
            try { connection.execSQL("ALTER TABLE playlist ADD COLUMN description TEXT") } catch (_: Throwable) {}
        }
    }
    val from3To4 = object : Migration(3, 4) {
        override fun migrate(connection: SQLiteConnection) {
            try { connection.execSQL("ALTER TABLE playlist ADD COLUMN artwork TEXT") } catch (_: Throwable) {}
        }
    }
    val from2To3 = object : Migration(2, 3) {
        override fun migrate(connection: SQLiteConnection) {
            connection.execSQL("CREATE TABLE IF NOT EXISTS `library_extra` (`trackId` TEXT NOT NULL, `payload` TEXT NOT NULL, PRIMARY KEY(`trackId`), FOREIGN KEY(`trackId`) REFERENCES `track`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT)")
            connection.execSQL("CREATE TABLE IF NOT EXISTS `file_edit` (`id` TEXT NOT NULL, `batchId` TEXT NOT NULL, `trackId` TEXT NOT NULL, `sourceUri` TEXT NOT NULL, `displayName` TEXT NOT NULL, `phase` TEXT NOT NULL, `backupPath` TEXT NOT NULL, `stagedPath` TEXT NOT NULL, `originalSha` TEXT NOT NULL, `stagedSha` TEXT NOT NULL, `payloadSha` TEXT NOT NULL, `patch` TEXT NOT NULL, `beforeJson` TEXT NOT NULL, `afterJson` TEXT NOT NULL, `coverMode` INTEGER NOT NULL, `createdAtMs` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL, `result` TEXT NOT NULL, PRIMARY KEY(`id`))")
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_file_edit_trackId` ON `file_edit` (`trackId`)")
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_file_edit_batchId` ON `file_edit` (`batchId`)")
        }
    }
    val from1To2 = object : Migration(1, 2) {
        override fun migrate(connection: SQLiteConnection) {
            connection.execSQL("CREATE TABLE IF NOT EXISTS `session_problem` (`id` TEXT NOT NULL, `slot` TEXT NOT NULL, `payload` TEXT NOT NULL, `sha256` TEXT NOT NULL, `savedAtMs` INTEGER NOT NULL, `problem` TEXT NOT NULL, PRIMARY KEY(`id`))")
        }
    }
}

fun RoomDatabase.Builder<PlayerDatabase>.configured(): PlayerDatabase =
    setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO)
        .addMigrations(PlayerMigrations.from1To2, PlayerMigrations.from2To3, PlayerMigrations.from3To4, PlayerMigrations.from4To5, PlayerMigrations.from5To6, PlayerMigrations.from6To7).build()
