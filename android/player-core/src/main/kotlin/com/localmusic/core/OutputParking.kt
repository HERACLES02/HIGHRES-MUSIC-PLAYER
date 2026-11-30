package com.localmusic.core

/** A USB-active output Media3 released, kept paused and flushed so the next open can take it back. */
data class ParkedOutput<C>(val config: C, val deviceId: Int, val owner: Any, val parkedAtMs: Long)

/**
 * Media3 releases the output at every seek. On the Android 11 direct USB route the old track still holds the single
 * direct output while the new one opens ("Direct PCM already in use"), so the DAC output restarts twice and clicks.
 * Parking keeps the USB track for a short time so the seek's reopen can reuse it; anything else frees it first.
 */
object OutputParking {
    /** A parked track not reused within this time is released, so the DAC is never held while nothing plays. */
    const val HOLD_MS = 1_500L

    enum class Open { OPEN, REUSE, DROP_THEN_OPEN }

    fun shouldPark(usbActive: Boolean, deviceConnected: Boolean, trackInitialized: Boolean) =
        usbActive && deviceConnected && trackInitialized

    fun expired(parked: ParkedOutput<*>, nowMs: Long) = nowMs - parked.parkedAtMs >= HOLD_MS

    /** [usbDeviceId] is the USB DAC the new output is routed to, or null when the route is not USB-active. */
    fun <C> onOpen(parked: ParkedOutput<C>?, owner: Any, config: C, usbDeviceId: Int?, trackInitialized: Boolean, nowMs: Long): Open = when {
        parked == null -> Open.OPEN
        parked.owner === owner && parked.config == config && usbDeviceId == parked.deviceId && trackInitialized &&
            !expired(parked, nowMs) -> Open.REUSE
        else -> Open.DROP_THEN_OPEN
    }
}
