package com.animeorbit.app.data

/** Pure mutations so queue/automation rules can be verified without an Android device. */
fun LibraryData.withSettings(next: Settings): LibraryData = copy(
    settings = next,
    pendingAuto = if (next.autoDownload) pendingAuto else emptyList(),
    queue = if (next.autoDownload) queue else queue.filterNot { it.automatic }
)

fun LibraryData.appendQueue(incoming: List<QueuedEpisode>): LibraryData {
    val taken = (downloads.filter { it.state !in setOf("failed", "missing") }.map { it.key } +
        queue.map { "${it.slug}/${it.number}" }).toMutableSet()
    return copy(queue = queue + incoming.filter { taken.add("${it.slug}/${it.number}") })
}

/** Rewrites stored addresses (posters) from the [old] site address to the current one. */
fun LibraryData.withSiteMigrated(old: String): LibraryData {
    fun move(url: String) = com.animeorbit.app.site.Site.migrate(url, old)
    return copy(
        follows = follows.mapValues { (_, item) -> item.copy(poster = move(item.poster)) },
        progress = progress.mapValues { (_, entry) -> entry.copy(poster = move(entry.poster)) },
        downloads = downloads.map { it.copy(poster = move(it.poster)) },
        queue = queue.map { it.copy(poster = move(it.poster)) },
        pendingAuto = pendingAuto.map { it.copy(poster = move(it.poster)) }
    )
}
