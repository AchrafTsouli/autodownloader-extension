package com.animeorbit.app.cast

/** What a TV is asked to play: the relay addresses plus what to show on screen. */
data class CastItem(val title: String, val subtitle: String, val poster: String, val media: RelayMedia)

enum class RemoteState { LOADING, BUFFERING, PLAYING, PAUSED, ENDED, STOPPED, ERROR }

data class RemoteStatus(val state: RemoteState, val positionMs: Long, val durationMs: Long, val error: String? = null)

/** A TV the app is connected to, Google Cast or DLNA; the casting controller only talks to this. */
interface CastTarget {
    val name: String
    val kind: CastKind

    suspend fun load(item: CastItem, startMs: Long)
    suspend fun play()
    suspend fun pause()
    suspend fun seek(positionMs: Long)
    /** Stops playback on the TV (the connection may stay open for the next episode). */
    suspend fun stop()
    suspend fun status(): RemoteStatus
    /** 0..100, or null when the TV does not say. */
    suspend fun volume(): Int?
    suspend fun setVolume(percent: Int)
    /** Ends the connection; the target is not used afterwards. */
    suspend fun disconnect()
}

enum class CastKind { GOOGLE_CAST, DLNA }

/** A TV found on the network, before connecting. */
data class CastDevice(val id: String, val name: String, val detail: String, val kind: CastKind, val connect: suspend () -> CastTarget)
