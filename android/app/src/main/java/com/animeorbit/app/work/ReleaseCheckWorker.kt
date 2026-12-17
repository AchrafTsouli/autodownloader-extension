package com.animeorbit.app.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.animeorbit.app.MainActivity
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.R
import com.animeorbit.app.data.PendingDownload
import com.animeorbit.app.download.AutoDownloads
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit

/**
 * Finds new episodes of followed anime. Every run reads the first two pages
 * of the site's newest-episodes list (two requests for all anime); each
 * anime's own page is still read every 12 hours as a backstop.
 */
class ReleaseCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as OrbitApp
        val library = app.library
        val settings = library.value.settings
        if (!settings.notifications && !settings.autoDownload && !inputData.getBoolean(KEY_MANUAL, false)) return Result.success()

        // The site's newest episodes, 12 a page; two pages cover far more than 15 minutes of uploads.
        // (Until Dec 2026 this read the episode sitemap; the site now refuses it with HTTP 403.)
        val latest = mutableListOf<com.animeorbit.app.site.EpisodeCard>()
        runCatching {
            val first = app.pages.newEpisodes(1)
            latest += first.episodes
            if (first.hasOlder) latest += app.pages.newEpisodes(2).episodes
        }
        // The list has no upload times, so an episode is stamped when a check first sees it: within
        // 15 minutes of its upload. The first read only sets the baseline, without times.
        val stamped = library.value.releases
        if (latest.any { it.ref.key in stamped }) {
            val now = System.currentTimeMillis()
            latest.filter { it.ref.key !in stamped }.takeIf { it.isNotEmpty() }?.let { fresh -> library.addReleases(fresh.associate { it.ref.key to now }) }
        } else if (latest.isNotEmpty()) {
            library.addReleases(latest.associate { it.ref.key to 0L })
        }
        val fromList = latest.groupBy { it.slug }.mapValues { (_, list) -> list.map { it.number } }

        val due = library.value.follows.values.filter { !it.isMovie && it.status !in setOf("Completed", "Dropped") }
        val now = System.currentTimeMillis()
        var pageReads = 0
        for (anime in due) {
            val stale = anime.knownEpisodes.isEmpty() || now - anime.lastCheckedAt > 12 * 3_600_000L
            var episodes = fromList[anime.slug].orEmpty()
            if (stale) {
                if (pageReads++ > 0) delay(2_500) // be gentle with the site
                runCatching { app.pages.episodeList(anime.slug) }.getOrNull()?.let { episodes = (episodes + it).distinct() }
            }
            if (episodes.isEmpty()) continue
            val known = library.value.follows[anime.slug]?.knownEpisodes.orEmpty()
            val added = episodes.filter { it !in known }.sorted()
            library.editFollow(anime.slug) {
                it.copy(knownEpisodes = (it.knownEpisodes + episodes).distinct().sorted(),
                    lastCheckedAt = if (stale) now else it.lastCheckedAt,
                    lastNewEpisodeAt = if (added.isNotEmpty() && known.isNotEmpty()) now else it.lastNewEpisodeAt)
            }
            // The first check only records the baseline.
            if (added.isEmpty() || known.isEmpty()) continue
            if (anime.notify && settings.notifications) notify(anime.slug, anime.title, added)
            if (settings.autoDownload && anime.status in setOf("Watching", "Rewatching")) {
                AutoDownloads.queue(app, added.map { PendingDownload(anime.slug, it, anime.title, anime.poster) })
            }
        }
        if (settings.autoDownload) AutoDownloads.runHeadless(app)
        com.animeorbit.app.widget.OrbitWidget.refresh(app)
        return Result.success()
    }

    private fun notify(slug: String, title: String, episodes: List<Int>) {
        val context = applicationContext
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_ANIME, slug)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(context, slug.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = if (episodes.size == 1) "الحلقة ${episodes.first()} متاحة الآن" else "حلقات جديدة: ${episodes.joinToString("، ")}"
        val notification = NotificationCompat.Builder(context, CHANNEL_RELEASES)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(context).notify(slug.hashCode(), notification)
    }

    companion object {
        const val CHANNEL_RELEASES = "new-episodes"
        private const val KEY_MANUAL = "manual"
        private const val UNIQUE = "release-check"

        fun createChannel(context: Context) {
            val channel = NotificationChannel(CHANNEL_RELEASES, "New episodes", NotificationManager.IMPORTANCE_DEFAULT)
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        /** Every 15 minutes (Android's minimum): one small request covers all followed anime. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ReleaseCheckWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<ReleaseCheckWorker>()
                .setInputData(androidx.work.workDataOf(KEY_MANUAL to true))
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}
