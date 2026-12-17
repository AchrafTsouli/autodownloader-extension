package com.animeorbit.app.site

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Every anime and movie on the site, from its sitemaps, saved on the phone
 * and refreshed weekly, for suggestions while typing (no network needed).
 */
object Catalogue {
    private const val MAX_AGE = 7 * 24 * 3_600_000L
    @Volatile private var entries: List<CatalogueEntry> = emptyList()

    suspend fun load(context: Context, pages: WitAnimePages): List<CatalogueEntry> = withContext(Dispatchers.IO) {
        if (entries.isNotEmpty()) return@withContext entries
        val file = File(context.filesDir, "catalogue.txt")
        if (file.exists()) entries = file.readLines().mapNotNull { line ->
            val (kind, slug) = line.split(' ', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
            CatalogueEntry(slug, kind == "m")
        }
        if (entries.isEmpty() || System.currentTimeMillis() - file.lastModified() > MAX_AGE) {
            runCatching { pages.catalogue() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { fresh ->
                entries = fresh
                file.writeText(fresh.joinToString("\n") { (if (it.isMovie) "m " else "a ") + it.slug })
            } ?: run {
                // Since Dec 2026 the site refuses its sitemaps (HTTP 403): keep the saved copy and
                // ask again in a week rather than on every search. Search uses the site's suggestions meanwhile.
                if (file.exists()) file.setLastModified(System.currentTimeMillis())
            }
        }
        entries
    }

    /** Titles containing every typed word (in any order), shortest first. */
    fun suggest(query: String, limit: Int = 8): List<CatalogueEntry> {
        val words = query.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        return entries.asSequence()
            .filter { entry -> words.all { entry.slug.contains(it) } }
            .sortedWith(compareBy<CatalogueEntry>({ !it.slug.startsWith(words.first()) }, { it.slug.length }))
            .take(limit).toList()
    }
}
