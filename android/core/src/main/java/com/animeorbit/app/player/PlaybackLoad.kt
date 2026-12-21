package com.animeorbit.app.player

/** Downloads yield network parallelism while a native player is on screen. */
object PlaybackLoad {
    private val players = java.util.concurrent.atomic.AtomicInteger()
    val active get() = players.get() > 0
    fun enter() { players.incrementAndGet() }
    fun leave() { players.decrementAndGet() }
}
