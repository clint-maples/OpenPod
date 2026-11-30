package com.openpod.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "podcasts")
data class PodcastEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val feedUrl: String,
    val siteUrl: String = "",
    val author: String = "",
    val description: String = "",
    val imageUrl: String = "",
    val autoDownload: Boolean = false,
    val autoDelete: Boolean = false,
    val folderName: String = "",
    val skipIntroSec: Int = 0,
    val skipOutroSec: Int = 0,
    val autoArchive: Boolean = false,
    // -1 keeps the historical title sort. A drag assigns 0..n-1 and later shows sort after that.
    @ColumnInfo(defaultValue = "-1")
    val libraryOrder: Int = UNORDERED,
    /** Null inherits the global playback speed. */
    val playbackSpeed: Float? = null,
    /** Null inherits the global trim-silence setting. */
    val skipSilence: Boolean? = null,
    /** Null inherits the global volume boost. */
    val volumeBoost: Float? = null
) {
    companion object {
        const val UNORDERED = -1
    }

    fun hasPlaybackOverride(): Boolean =
        playbackSpeed != null || skipSilence != null || volumeBoost != null
}

@Entity(
    tableName = "episodes",
    foreignKeys = [
        ForeignKey(
            entity = PodcastEntity::class,
            parentColumns = ["id"],
            childColumns = ["podcastId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("podcastId"), Index(value = ["podcastId", "guid"], unique = true)]
)
data class EpisodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val podcastId: Long,
    val guid: String,
    val title: String,
    val description: String = "",
    val audioUrl: String,
    val permalink: String = "",
    val mimeType: String = "audio/mpeg",
    val pubDate: Long = 0L,
    val durationMs: Long = 0L,
    val episodeNumber: Int? = null,
    val seasonNumber: Int? = null,
    val imageUrl: String = "",
    val transcriptUrl: String = "",
    val transcriptType: String = "",
    val chaptersUrl: String = "",
    val localUri: String = "",
    val fileName: String = "",
    val downloadStatus: String = STATUS_NONE,
    val positionMs: Long = 0L,
    val completed: Boolean = false,
    val archived: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val favorite: Boolean = false,
    /** Wall-clock time this episode last started playing. 0 = never, or played before 1.65. */
    @ColumnInfo(defaultValue = "0")
    val lastPlayedAt: Long = 0L
) {
    companion object {
        const val STATUS_NONE = "none"
        const val STATUS_QUEUED = "queued"
        const val STATUS_DOWNLOADING = "downloading"
        const val STATUS_DONE = "done"
        const val STATUS_ERROR = "error"
    }
}

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val isSmart: Boolean = false,
    val playFilter: String = PLAY_ALL,
    val downloadFilter: String = DOWNLOAD_ALL
) {
    companion object {
        const val PLAY_ALL = "all"
        const val PLAY_UNPLAYED = "unplayed"
        const val PLAY_IN_PROGRESS = "in_progress"
        const val PLAY_PLAYED = "played"
        const val DOWNLOAD_ALL = "all"
        const val DOWNLOAD_DOWNLOADED = "downloaded"
        const val DOWNLOAD_NOT_DOWNLOADED = "not_downloaded"
    }
}

@Entity(
    tableName = "playlist_items",
    primaryKeys = ["playlistId", "episodeId"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = EpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("episodeId")]
)
data class PlaylistItemEntity(
    val playlistId: Long,
    val episodeId: Long,
    val sortOrder: Int
)

@Entity(
    tableName = "queue_items",
    foreignKeys = [
        ForeignKey(
            entity = EpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("sortOrder")]
)
data class QueueItemEntity(
    @PrimaryKey val episodeId: Long,
    val sortOrder: Int
)

@Entity(tableName = "settings", primaryKeys = ["id"])
data class SettingsEntity(
    val id: Int = 1,
    val downloadTreeUri: String = "",
    val namingPattern: String = "{podcast} - {episode}",
    val skipForwardSec: Int = 30,
    val skipBackSec: Int = 15,
    val autoDownloadDefault: Boolean = false,
    val autoDeleteDefault: Boolean = false,
    val eqEnabled: Boolean = false,
    val eqBandsJson: String = "",
    val showArchived: Boolean = false,
    val syncFrequency: String = SYNC_30_MIN,
    val syncHour: Int = 6,
    val syncMinute: Int = 0,
    val lastEpisodeId: Long = 0L,
    val volumeBoost: Float = 0f,
    val libraryLayout: String = LAYOUT_LIST,
    val skipSilence: Boolean = false,
    val playbackSpeed: Float = 1f,
    val themeMode: String = THEME_DARK,
    val darkBackground: String = BACKGROUND_SOFT,
    val accent: String = ACCENT_TEAL
) {
    companion object {
        const val SYNC_30_MIN = "30min"
        const val SYNC_HOURLY = "hourly"
        const val SYNC_DAILY = "daily"
        const val SYNC_WEEKLY = "weekly"
        const val LAYOUT_LIST = "list"
        const val LAYOUT_GRID = "grid"
        const val THEME_DARK = "dark"
        const val THEME_LIGHT = "light"
        const val THEME_SYSTEM = "system"
        const val BACKGROUND_SOFT = "soft"
        const val BACKGROUND_TRUE_BLACK = "true_black"
        const val ACCENT_TEAL = "teal"
        const val ACCENT_AMBER = "amber"
        const val ACCENT_CORAL = "coral"
        const val ACCENT_GREEN = "green"
        const val ACCENT_PURPLE = "purple"
        const val ACCENT_GRAPHITE = "graphite"

        fun sanitizeThemeMode(value: String): String = when (value) {
            THEME_LIGHT, THEME_SYSTEM -> value
            else -> THEME_DARK
        }

        fun sanitizeDarkBackground(value: String): String = when (value) {
            BACKGROUND_TRUE_BLACK -> value
            else -> BACKGROUND_SOFT
        }

        fun sanitizeAccent(value: String): String = when (value) {
            ACCENT_AMBER, ACCENT_CORAL, ACCENT_GREEN, ACCENT_PURPLE, ACCENT_GRAPHITE -> value
            else -> ACCENT_TEAL
        }
    }
}

data class EpisodeWithPodcast(
    @Embedded val episode: EpisodeEntity,
    val podcastTitle: String,
    val podcastImage: String
)
