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
