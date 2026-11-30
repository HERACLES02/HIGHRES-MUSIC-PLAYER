package com.localmusic.data

import androidx.room.Database
import androidx.room.RoomDatabase

/** Installed 0.14.x baseline. The migration check compares its identity hash with the frozen PlayerDatabase/5.json. */
@Database(entities = [TrackRow::class, SourceRow::class, PlaylistRow::class, PlaylistEntryRow::class,
    FavoriteRow::class, LyricsRow::class, LyricsSelectionRow::class, SessionRow::class,
    SessionProblemRow::class, ResumeRow::class, FolderGrantRow::class, LibraryExtraRow::class, FileEditRow::class], version = 5, exportSchema = false)
abstract class LegacyDatabaseV5 : RoomDatabase() { abstract fun seed(): LegacyDaoV1 }
