package com.localmusic.data

import androidx.room.Database
import androidx.room.RoomDatabase

/** Installed 0.15.0 baseline. The migration check compares its identity hash with the frozen PlayerDatabase/6.json. */
@Database(entities = [TrackRow::class, SourceRow::class, PlaylistRow::class, PlaylistEntryRow::class,
    FavoriteRow::class, LyricsRow::class, LyricsSelectionRow::class, SessionRow::class,
    SessionProblemRow::class, ResumeRow::class, FolderGrantRow::class, LibraryExtraRow::class, FileEditRow::class, PlayCountRow::class], version = 6, exportSchema = false)
abstract class LegacyDatabaseV6 : RoomDatabase() { abstract fun seed(): LegacyDaoV1 }
