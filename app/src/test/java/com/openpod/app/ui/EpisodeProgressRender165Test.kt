package com.openpod.app.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.openpod.app.data.db.EpisodeEntity
import com.openpod.app.data.db.SettingsEntity
import com.openpod.app.playback.PlayerUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Locale

/** Proof render of the 1.65 episode-list progress ring with The Rest Is History sample data. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xxhdpi")
class EpisodeProgressRender165Test {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val outDir = File("/workspace/openpod-shots")

    @Test
    fun renderDarkTeal() = render(SettingsEntity.THEME_DARK, SettingsEntity.ACCENT_TEAL, "progress-1.65.png")

    @Test
    fun renderLightCoral() = render(SettingsEntity.THEME_LIGHT, SettingsEntity.ACCENT_CORAL, "progress-1.65-light-coral.png")

    private fun render(themeMode: String, accent: String, name: String) {
        val min = 60_000L
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        fun ep(id: Long, title: String, day: String, n: Int, dur: Long, pos: Long = 0L, done: Boolean = false,
               dl: Boolean = false, fav: Boolean = false, playedAt: Long = 0L) = EpisodeEntity(
            id = id, podcastId = 1L, guid = "trih-$n", title = title, audioUrl = "https://example.com/$n.mp3",
            pubDate = date.parse(day)!!.time, durationMs = dur * min, episodeNumber = n, positionMs = pos,
            completed = done, favorite = fav, lastPlayedAt = playedAt,
            downloadStatus = if (dl) EpisodeEntity.STATUS_DONE else EpisodeEntity.STATUS_NONE,
            localUri = if (dl) "content://trih/$n" else ""
        )
        val episodes = listOf(
            ep(12, "The Fall of Constantinople: The Last Siege (Part 1)", "2026-11-26", 612, 68),
            ep(11, "Napoleon in Egypt: Disaster on the Nile", "2026-11-23", 611, 61, dl = true),
            ep(10, "The Titanic: Iceberg, Right Ahead! (Part 2)", "2026-11-19", 610, 74,
                pos = 38 * min + 30_000L, dl = true, playedAt = 2_000L),
            ep(9, "The Titanic: The Unsinkable Ship (Part 1)", "2026-11-16", 609, 70, done = true, dl = true, fav = true, playedAt = 1_500L),
            ep(8, "Rasputin: Murder at the Moika Palace", "2026-11-12", 608, 66, done = true, playedAt = 1_000L),
            ep(7, "Rasputin: The Mad Monk and the Tsarina", "2026-11-09", 607, 63, pos = 7 * min + 30_000L, playedAt = 500L),
            ep(6, "The Great Fire of London", "2026-11-05", 606, 58)
        )
        val lastId = EpisodeProgress.lastPlayedId(episodes, playerEpisodeId = 0L, appLastEpisodeId = 10L)
        rule.setContent {
            OpenPodTheme(themeMode = themeMode, darkBackground = SettingsEntity.BACKGROUND_SOFT, accentId = accent) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize()) {
                    Text("The Rest Is History", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
                    episodes.forEach { e ->
                        EpisodeRow(
                            episode = e, isLastPlayed = e.id == lastId, selecting = false, checked = false,
                            progress = null, player = PlayerUiState(), queued = false,
                            onOpen = {}, onPlay = {}, onPlayNext = {}, onAddToQueue = {}, onDownload = {},
                            onDeleteDownload = {}, onShare = {}, onToggleFavorite = {}, onArchive = {},
                            onToggle = {}, onLongPress = {}
                        )
                    }
                }
                }
            }
        }
        rule.waitForIdle()
        outDir.mkdirs()
        val content = rule.activity.findViewById<ViewGroup>(android.R.id.content)
        soft(content)
        val bitmap = Bitmap.createBitmap(content.width.coerceAtLeast(1), content.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        content.draw(AndroidCanvas(bitmap))
        FileOutputStream(File(outDir, name)).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("wrote ${File(outDir, name)} ${bitmap.width}x${bitmap.height}")
    }

    private fun soft(view: View) {
        view.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        if (view is ViewGroup) for (i in 0 until view.childCount) soft(view.getChildAt(i))
    }
}
