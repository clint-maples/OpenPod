package com.openpod.app.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.openpod.app.data.backup.Opml
import com.openpod.app.data.backup.OpmlFeed
import com.openpod.app.data.backup.SubscriptionImportResult
import com.openpod.app.data.db.AppDatabase
import com.openpod.app.data.db.EpisodeEntity
import com.openpod.app.data.db.EpisodeWithPodcast
import com.openpod.app.data.db.PlaylistEntity
import com.openpod.app.data.db.PlaylistItemEntity
import com.openpod.app.data.db.PodcastDao
import com.openpod.app.data.db.PodcastEntity
import com.openpod.app.data.db.QueueItemEntity
import com.openpod.app.data.db.SettingsEntity
import com.openpod.app.playback.EpisodeTrim
import com.openpod.app.playback.PlaybackQueue
import com.openpod.app.data.rss.RssParser
import com.openpod.app.data.search.ItunesSearch
import com.openpod.app.data.search.TopPodcastCharts
import com.openpod.app.data.search.ChartCache
import java.io.File
import com.openpod.app.download.DownloadFolderScanner
import com.openpod.app.download.DownloadScanResult
import com.openpod.app.download.DownloadTracker
import com.openpod.app.download.EpisodeDownloadWork
import com.openpod.app.download.EpisodeDownloader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class Chapter(val startMs: Long, val title: String)
data class TranscriptLine(val startMs: Long?, val text: String)

internal suspend fun reorderPodcastRows(dao: PodcastDao, orderedIds: List<Long>) {
    val existing = dao.all()
    val merged = LibraryOrder.merge(existing.map { it.id }, orderedIds)
    if (merged == existing.map { it.id }) return
    merged.forEachIndexed { index, id -> dao.setLibraryOrder(id, index) }
}

class PodRepository(context: Context) {
    private val app = context.applicationContext
    val db = AppDatabase.get(app)
    private val downloader = EpisodeDownloader(app)
    private val topCharts = TopPodcastCharts(ChartCache(File(app.cacheDir, "top-podcasts")))

    fun podcasts() = db.podcasts().observeAll()
    fun episodes(podcastId: Long) = db.episodes().observeForPodcast(podcastId)

    fun episodes(podcastId: Long, showArchived: Boolean) =
        db.episodes().observeForPodcastFiltered(podcastId, showArchived)
    fun episode(id: Long) = db.episodes().observeById(id)
    fun playlists() = db.playlists().observeAll()
    fun playlistItems(id: Long) = db.playlists().observeItems(id)
    fun queuedEpisodeIds(): Flow<Set<Long>> = db.queue().observeEpisodeIds().map { it.toSet() }
    fun upcomingQueue(): Flow<List<EpisodeWithPodcast>> = db.queue().observeUpcoming()
    fun settings(): Flow<SettingsEntity> = db.settings().observe().map { it ?: SettingsEntity() }
    fun downloaded() = db.episodes().observeDownloaded()

    suspend fun settingsOnce(): SettingsEntity {
        val existing = db.settings().get()
        if (existing != null) return existing
        val created = SettingsEntity()
        db.settings().upsert(created)
        return created
    }

    suspend fun updateSettings(block: (SettingsEntity) -> SettingsEntity) {
        db.settings().upsert(block(settingsOnce()))
    }

    suspend fun search(query: String) = withContext(Dispatchers.IO) { ItunesSearch.search(query) }

    suspend fun topPodcasts(genreId: String?) = withContext(Dispatchers.IO) {
        topCharts.load(genreId, System.currentTimeMillis())
    }

    suspend fun lookupPodcastFeed(appleId: String) = withContext(Dispatchers.IO) {
        ItunesSearch.lookupFeedUrl(appleId)
    }

    suspend fun exportOpml(): String = withContext(Dispatchers.IO) {
        Opml.export(db.podcasts().all())
    }

    suspend fun importSubscriptions(opmlXml: String, replace: Boolean = false): SubscriptionImportResult =
        withContext(Dispatchers.IO) {
            val feeds = Opml.parse(opmlXml)
            if (feeds.isEmpty()) {
                throw IllegalArgumentException("No podcast feeds found in this file")
            }
            var removed = 0
            if (replace) {
                val incoming = feeds.map { Opml.normalizeFeedUrl(it.xmlUrl) }.toSet()
                db.podcasts().all()
                    .filter { Opml.normalizeFeedUrl(it.feedUrl) !in incoming }
                    .forEach { podcast ->
                        unsubscribe(podcast.id)
                        removed++
                    }
            }
            var added = 0
            var existing = 0
            var failed = 0
            val addedTitles = mutableListOf<String>()
            val failedTitles = mutableListOf<String>()
            for (feed in feeds) {
                if (podcastByFeed(feed.xmlUrl) != null) {
                    existing++
                    continue
                }
                try {
                    subscribeImported(feed)
                    added++
                    addedTitles += feed.title.ifBlank { feed.xmlUrl }
                } catch (e: Exception) {
                    failed++
                    failedTitles += feed.title.ifBlank { feed.xmlUrl }
                }
            }
            SubscriptionImportResult(
                added = added,
                existing = existing,
                failed = failed,
                removed = removed,
                addedTitles = addedTitles,
                failedTitles = failedTitles
            )
        }

    suspend fun subscribe(feedUrl: String): PodcastEntity = withContext(Dispatchers.IO) {
        val existing = podcastByFeed(feedUrl)
        if (existing != null) {
            refreshPodcast(existing.id)
            return@withContext db.podcasts().byId(existing.id)!!
        }
        val parsed = RssParser.parse(Http.get(feedUrl))
        val defaults = settingsOnce()
        val id = db.podcasts().insert(
            PodcastEntity(
                title = parsed.title,
                feedUrl = feedUrl,
                siteUrl = parsed.siteUrl,
                author = parsed.author,
                description = parsed.description,
                imageUrl = parsed.imageUrl,
                autoDownload = defaults.autoDownloadDefault,
                autoDelete = defaults.autoDeleteDefault,
                folderName = parsed.title
            )
        )
        upsertEpisodes(id, parsed, queueNew = false)
        if (defaults.autoDownloadDefault) {
            db.episodes().forPodcast(id).firstOrNull()?.let { enqueueEpisodeDownload(it.id) }
        }
        db.podcasts().byId(id)!!
    }

    private suspend fun podcastByFeed(feedUrl: String): PodcastEntity? {
        val trimmed = feedUrl.trim()
        db.podcasts().byFeed(trimmed)?.let { return it }
        db.podcasts().byFeed(Opml.canonicalizeFeedUrl(trimmed))?.let { return it }
        val normalized = Opml.normalizeFeedUrl(trimmed)
        return db.podcasts().all().find { Opml.normalizeFeedUrl(it.feedUrl) == normalized }
    }

    private suspend fun subscribeImported(feed: OpmlFeed): PodcastEntity {
        val defaults = settingsOnce()
        val url = Opml.canonicalizeFeedUrl(feed.xmlUrl)
        val parsed = try {
            RssParser.parse(Http.get(url))
        } catch (_: Exception) {
            null
        }
        val title = parsed?.title?.ifBlank { null } ?: feed.title.ifBlank { url }
        val folder = feed.folderName?.ifBlank { null } ?: parsed?.title ?: title
        val id = db.podcasts().insert(
            PodcastEntity(
                title = title,
                feedUrl = url,
                siteUrl = parsed?.siteUrl?.ifBlank { feed.htmlUrl } ?: feed.htmlUrl,
                author = parsed?.author.orEmpty(),
                description = parsed?.description.orEmpty(),
                imageUrl = parsed?.imageUrl.orEmpty(),
                autoDownload = feed.autoDownload ?: defaults.autoDownloadDefault,
                autoDelete = feed.autoDelete ?: defaults.autoDeleteDefault,
                folderName = folder,
                autoArchive = feed.autoArchive == true,
                skipIntroSec = EpisodeTrim.sanitize(feed.skipIntroSec ?: 0),
                skipOutroSec = EpisodeTrim.sanitize(feed.skipOutroSec ?: 0)
            )
        )
        if (parsed != null) {
            upsertEpisodes(id, parsed, queueNew = false)
            if (feed.autoDownload ?: defaults.autoDownloadDefault) {
                db.episodes().forPodcast(id).firstOrNull()?.let { enqueueEpisodeDownload(it.id) }
            }
        } else {
            runCatching { refreshPodcast(id) }
        }
        return db.podcasts().byId(id)!!
    }

    suspend fun refreshPodcast(podcastId: Long) = withContext(Dispatchers.IO) {
        val podcast = db.podcasts().byId(podcastId) ?: return@withContext
        val parsed = RssParser.parse(Http.get(podcast.feedUrl))
        db.podcasts().update(
            podcast.copy(
                title = parsed.title.ifBlank { podcast.title },
                author = parsed.author.ifBlank { podcast.author },
                description = parsed.description.ifBlank { podcast.description },
                imageUrl = parsed.imageUrl.ifBlank { podcast.imageUrl },
                siteUrl = parsed.siteUrl.ifBlank { podcast.siteUrl }
            )
        )
        val before = db.episodes().forPodcast(podcastId).map { it.guid }.toSet()
        upsertEpisodes(podcastId, parsed, queueNew = podcast.autoDownload)
        if (podcast.autoDownload) {
            db.episodes().forPodcast(podcastId)
                .filter { it.guid !in before && it.downloadStatus == EpisodeEntity.STATUS_QUEUED }
                .forEach { enqueueEpisodeDownload(it.id) }
        }
    }

    suspend fun refreshAll() = withContext(Dispatchers.IO) {
        db.podcasts().all().forEach { podcast ->
            runCatching { refreshPodcast(podcast.id) }
        }
        autoDeleteCompleted()
        EpisodeDownloadWork.sweep(app)
    }

    private suspend fun upsertEpisodes(
        podcastId: Long,
        parsed: com.openpod.app.data.rss.ParsedPodcast,
        queueNew: Boolean
    ) {
        val existing = db.episodes().forPodcast(podcastId).associateBy { it.guid }
        parsed.episodes.forEach { item ->
            val current = existing[item.guid]
            if (current == null) {
                db.episodes().insert(
                    EpisodeEntity(
                        podcastId = podcastId,
                        guid = item.guid,
                        title = item.title,
                        description = item.description,
                        audioUrl = item.audioUrl,
                        permalink = item.permalink,
                        mimeType = item.mimeType,
                        pubDate = item.pubDate,
                        durationMs = item.durationMs,
                        episodeNumber = item.episodeNumber,
                        seasonNumber = item.seasonNumber,
                        imageUrl = item.imageUrl,
                        transcriptUrl = item.transcriptUrl,
                        transcriptType = item.transcriptType,
                        chaptersUrl = item.chaptersUrl,
                        downloadStatus = if (queueNew) {
                            EpisodeEntity.STATUS_QUEUED
                        } else {
                            EpisodeEntity.STATUS_NONE
                        }
                    )
                )
            } else {
                val audioUrl = EpisodeFeedMerge.mergedAudioUrl(current.audioUrl, item.audioUrl)
                val permalink = item.permalink.ifBlank { current.permalink }
                if (audioUrl != current.audioUrl || permalink != current.permalink) {
                    db.episodes().update(current.copy(audioUrl = audioUrl, permalink = permalink))
                }
            }
        }
    }

    suspend fun setPodcastFlags(
        id: Long,
        autoDownload: Boolean? = null,
        autoDelete: Boolean? = null,
        skipIntroSec: Int? = null,
        skipOutroSec: Int? = null,
        autoArchive: Boolean? = null
    ) {
        val podcast = db.podcasts().byId(id) ?: return
        val enablingArchive = autoArchive == true && !podcast.autoArchive
        db.podcasts().update(
            podcast.copy(
                autoDownload = autoDownload ?: podcast.autoDownload,
                autoDelete = autoDelete ?: podcast.autoDelete,
                skipIntroSec = skipIntroSec?.let { EpisodeTrim.sanitize(it) } ?: podcast.skipIntroSec,
                skipOutroSec = skipOutroSec?.let { EpisodeTrim.sanitize(it) } ?: podcast.skipOutroSec,
                autoArchive = autoArchive ?: podcast.autoArchive
            )
        )
        if (enablingArchive) {
            setArchived(AutoArchive.backlogIds(db.episodes().forPodcast(id)), archived = true)
        }
    }

    suspend fun setPodcastPlaybackSpeed(id: Long, speed: Float) {
        val podcast = db.podcasts().byId(id) ?: return
        db.podcasts().update(podcast.copy(playbackSpeed = speed))
    }

    suspend fun setPodcastSkipSilence(id: Long, enabled: Boolean) {
        val podcast = db.podcasts().byId(id) ?: return
        db.podcasts().update(podcast.copy(skipSilence = enabled))
    }

    suspend fun setPodcastVolumeBoost(id: Long, value: Float) {
        val podcast = db.podcasts().byId(id) ?: return
        db.podcasts().update(podcast.copy(volumeBoost = value))
    }

    suspend fun unsubscribe(id: Long) {
        val podcast = db.podcasts().byId(id) ?: return
        db.episodes().forPodcast(id).forEach { downloader.deleteLocal(it.id) }
        db.podcasts().delete(podcast)
    }

    suspend fun reorderLibrary(orderedIds: List<Long>) = withContext(Dispatchers.IO) {
        db.withTransaction { reorderPodcastRows(db.podcasts(), orderedIds) }
    }

    /** Manual and bulk downloads use the same per-episode worker as auto-download. */
    fun enqueueDownload(episodeId: Long) {
        EpisodeDownloadWork.enqueue(app, episodeId)
    }

    private suspend fun enqueueEpisodeDownload(episodeId: Long) {
        val episode = db.episodes().byId(episodeId) ?: return
        if (episode.downloadStatus != EpisodeEntity.STATUS_DOWNLOADING) {
            db.episodes().setDownloadStatus(episodeId, EpisodeEntity.STATUS_QUEUED)
        }
        EpisodeDownloadWork.enqueue(app, episodeId)
    }
    suspend fun deleteDownload(episodeId: Long) = downloader.deleteLocal(episodeId)
    val downloadProgress = DownloadTracker.progress

    suspend fun scanPodcastDownloads(podcastId: Long): DownloadScanResult = withContext(Dispatchers.IO) {
        val podcast = db.podcasts().byId(podcastId)
            ?: throw IllegalStateException("Missing podcast")
        val settings = settingsOnce()
        val episodes = db.episodes().forPodcast(podcastId)
        val (result, links) = DownloadFolderScanner(app).scan(podcast, episodes, settings)
        links.forEach { link ->
            db.episodes().setDownloadResult(
                link.episodeId,
                link.uri,
                link.fileName,
                EpisodeEntity.STATUS_DONE
            )
        }
        result.copy(linked = links.size)
    }

    suspend fun scanAllDownloads(): DownloadScanResult = withContext(Dispatchers.IO) {
        val settings = settingsOnce()
        if (settings.downloadTreeUri.isBlank()) {
            return@withContext DownloadScanResult(linked = 0, folderUnset = true)
        }
        val podcasts = db.podcasts().all()
        if (podcasts.isEmpty()) {
            return@withContext DownloadScanResult(linked = 0)
        }
        var linked = 0
        var already = 0
        var sawFolder = false
        for (podcast in podcasts) {
            val result = scanPodcastDownloads(podcast.id)
            linked += result.linked
            already += result.alreadyLinked
            if (!result.folderMissing && !result.folderUnset) sawFolder = true
        }
        DownloadScanResult(
            linked = linked,
            alreadyLinked = already,
            folderMissing = !sawFolder
        )
    }

    suspend fun markProgress(episodeId: Long, positionMs: Long, durationMs: Long) {
        val episode = db.episodes().byId(episodeId) ?: return
        val podcast = db.podcasts().byId(episode.podcastId)
        val completed = EpisodeTrim.isCompleted(
            positionMs,
            durationMs,
            podcast?.skipOutroSec ?: 0,
            podcast?.skipIntroSec ?: 0
        )
        db.episodes().updateProgress(episodeId, positionMs, completed)
        if (completed && podcast?.autoDelete == true) {
            downloader.deleteLocal(episodeId)
        }
        if (
            AutoArchive.shouldArchiveOnProgress(
                autoArchive = podcast?.autoArchive == true,
                completed = completed,
                wasCompleted = episode.completed
            )
        ) {
            setArchived(listOf(episodeId), archived = true)
        }
    }

    suspend fun setLastEpisode(episodeId: Long) {
        updateSettings { it.copy(lastEpisodeId = episodeId) }
        if (episodeId > 0L) db.episodes().markPlayed(episodeId, System.currentTimeMillis())
    }

    /**
     * Re-read this episode's enclosure from the show feed. Signed podcast URLs
     * expire while the app is idle; a failed refresh keeps the stored URL so
     * playback can still try it (or a downloaded file).
     */
    suspend fun resolveAudioUrl(episode: EpisodeEntity): String = withContext(Dispatchers.IO) {
        val stored = episode.audioUrl.trim()
        val podcast = db.podcasts().byId(episode.podcastId) ?: return@withContext stored
        try {
            withTimeout(8_000) {
                val parsed = RssParser.parse(Http.get(podcast.feedUrl))
                val fresh = parsed.episodes
                    .firstOrNull { it.guid == episode.guid }
                    ?.audioUrl
                    .orEmpty()
                val merged = EpisodeFeedMerge.mergedAudioUrl(stored, fresh)
                if (merged.isNotBlank() && merged != stored) {
                    val current = db.episodes().byId(episode.id) ?: episode
                    db.episodes().update(current.copy(audioUrl = merged))
                }
                merged.ifBlank { stored }
            }
        } catch (e: TimeoutCancellationException) {
            stored
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            stored
        }
    }

    suspend fun autoDeleteCompleted() {
        db.podcasts().all().filter { it.autoDelete }.forEach { podcast ->
            db.episodes().forPodcast(podcast.id)
                .filter { it.completed && it.localUri.isNotBlank() }
                .forEach { downloader.deleteLocal(it.id) }
        }
    }

    suspend fun createPlaylist(
        name: String,
        isSmart: Boolean = false,
        playFilter: String = PlaylistEntity.PLAY_ALL,
        downloadFilter: String = PlaylistEntity.DOWNLOAD_ALL
    ): Long = db.playlists().insert(
        PlaylistEntity(
            name = name,
            isSmart = isSmart,
            playFilter = playFilter,
            downloadFilter = downloadFilter
        )
    )

    suspend fun renamePlaylist(id: Long, name: String) {
        val existing = db.playlists().byId(id) ?: return
        db.playlists().update(existing.copy(name = name))
    }

    suspend fun deletePlaylist(entity: PlaylistEntity) = db.playlists().delete(entity)

    suspend fun addToPlaylist(playlistId: Long, episodeId: Long) {
        val order = db.playlists().items(playlistId).size
        db.playlists().insertItem(PlaylistItemEntity(playlistId, episodeId, order))
    }

    suspend fun addManyToPlaylist(playlistId: Long, episodeIds: List<Long>) {
        episodeIds.forEach { addToPlaylist(playlistId, it) }
    }

    suspend fun removeFromPlaylist(playlistId: Long, episodeId: Long) =
        db.playlists().removeItem(playlistId, episodeId)

    suspend fun upcomingIds(): List<Long> = db.queue().all().map { it.episodeId }

    suspend fun persistQueue(ids: List<Long>) {
        val desired = ids.toSet()
        db.queue().all()
            .filter { it.episodeId !in desired }
            .forEach { db.queue().remove(it.episodeId) }
        if (ids.isNotEmpty()) {
            db.queue().upsertAll(ids.mapIndexed { index, id -> QueueItemEntity(id, index) })
        }
    }

    suspend fun queuePlayNext(episodeId: Long, nowPlayingId: Long) {
        persistQueue(PlaybackQueue.playNext(nowPlayingId, upcomingIds(), episodeId).upcoming)
    }

    suspend fun queueAdd(episodeId: Long, nowPlayingId: Long) {
        persistQueue(PlaybackQueue.add(nowPlayingId, upcomingIds(), episodeId).upcoming)
    }

    suspend fun queueMove(episodeId: Long, delta: Int) {
        persistQueue(PlaybackQueue.move(upcomingIds(), episodeId, delta).upcoming)
    }

    suspend fun removeFromQueue(episodeId: Long) {
        persistQueue(PlaybackQueue.remove(upcomingIds(), episodeId).upcoming)
    }

    suspend fun clearQueue() {
        db.queue().clear()
    }

    suspend fun popNextQueued(): EpisodeWithPodcast? {
        val (nextId, rest) = PlaybackQueue.advance(upcomingIds())
        if (nextId == 0L) return null
        persistQueue(rest.upcoming)
        val episode = db.episodes().byId(nextId) ?: return null
        val podcast = db.podcasts().byId(episode.podcastId)
        return EpisodeWithPodcast(
            episode,
            podcast?.title.orEmpty(),
            podcast?.imageUrl ?: episode.imageUrl
        )
    }

    suspend fun toggleFavorite(episodeId: Long) {
        db.episodes().toggleFavorite(episodeId)
    }

    suspend fun setArchived(ids: List<Long>, archived: Boolean) {
        if (ids.isEmpty()) return
        db.episodes().setArchived(ids, archived)
    }

    /** Archive every available episode of a show. The subscription stays in the library. */
    suspend fun archivePodcast(podcastId: Long): Int {
        val ids = AutoArchive.idsForPodcast(db.episodes().forPodcast(podcastId))
        setArchived(ids, archived = true)
        return ids.size
    }

    suspend fun downloadMany(ids: List<Long>): Int {
        val pending = ids.filter { id ->
            val episode = db.episodes().byId(id) ?: return@filter false
            episode.downloadStatus != EpisodeEntity.STATUS_DONE &&
                !downloader.localFileExists(episode)
        }
        pending.forEach { enqueueEpisodeDownload(it) }
        return pending.size
    }

    suspend fun deleteDownloads(ids: List<Long>) {
        ids.forEach { downloader.deleteLocal(it) }
    }

    suspend fun matchingEpisodes(playFilter: String, downloadFilter: String): List<EpisodeEntity> {
        return db.episodes().allActive().filter { episode ->
            val playOk = when (playFilter) {
                PlaylistEntity.PLAY_UNPLAYED -> !episode.completed && episode.positionMs <= 0
                PlaylistEntity.PLAY_IN_PROGRESS -> !episode.completed && episode.positionMs > 0
                PlaylistEntity.PLAY_PLAYED -> episode.completed
                else -> true
            }
            val downloadOk = when (downloadFilter) {
                PlaylistEntity.DOWNLOAD_DOWNLOADED -> episode.downloadStatus == EpisodeEntity.STATUS_DONE
                PlaylistEntity.DOWNLOAD_NOT_DOWNLOADED -> episode.downloadStatus != EpisodeEntity.STATUS_DONE
                else -> true
            }
            playOk && downloadOk
        }
    }

    suspend fun loadChapters(episode: EpisodeEntity): List<Chapter> = withContext(Dispatchers.IO) {
        if (episode.chaptersUrl.isNotBlank()) {
            try {
                val parsed = ChapterJson.parse(Http.get(episode.chaptersUrl), episode.durationMs)
                if (parsed.isNotEmpty()) return@withContext parsed
            } catch (_: Exception) {
            }
        }
        ChapterNav.parseOutlineChapters(episode.description)
    }

    suspend fun loadTranscript(episode: EpisodeEntity): List<TranscriptLine> = withContext(Dispatchers.IO) {
        if (episode.transcriptUrl.isBlank()) return@withContext emptyList()
        try {
            val body = Http.get(episode.transcriptUrl)
            val type = episode.transcriptType.lowercase()
            if (type.contains("json") || body.trim().startsWith("{")) {
                parseJsonTranscript(body)
            } else {
                body.lines()
                    .filter { it.isNotBlank() && !it.startsWith("WEBVTT") && !it.matches(Regex("\\d+")) }
                    .filter { !it.contains("-->") }
                    .map { TranscriptLine(null, it.trim()) }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseJsonTranscript(body: String): List<TranscriptLine> {
        val root = JSONObject(body)
        val segments = root.optJSONArray("segments") ?: root.optJSONArray("transcripts")
        if (segments != null) {
            return (0 until segments.length()).mapNotNull { i ->
                val obj = segments.optJSONObject(i) ?: return@mapNotNull null
                val text = obj.optString("body").ifBlank { obj.optString("text") }
                if (text.isBlank()) return@mapNotNull null
                val start = obj.optDouble("startTime", obj.optDouble("start", -1.0))
                TranscriptLine(if (start >= 0) (start * 1000).toLong() else null, text)
            }
        }
        return listOf(TranscriptLine(null, body))
    }

    fun persistTreeUri(uri: Uri) {
        app.contentResolver.takePersistableUriPermission(
            uri,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
    }
}
