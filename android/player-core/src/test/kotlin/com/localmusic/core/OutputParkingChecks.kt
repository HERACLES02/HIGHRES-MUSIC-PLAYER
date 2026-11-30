package com.localmusic.core

fun outputParkingChecks() {
    var count = 0
    fun verify(ok: Boolean, msg: String) { count++; check(ok) { "Output parking: $msg" } }

    val owner = Any(); val other = Any()
    val parked = ParkedOutput(config = "96k float", deviceId = 7, owner = owner, parkedAtMs = 1_000L)
    fun open(p: ParkedOutput<String>? = parked, config: String = "96k float", deviceId: Int? = 7, alive: Boolean = true,
             nowMs: Long = 1_200L, by: Any = owner) = OutputParking.onOpen(p, by, config, deviceId, alive, nowMs)

    verify(OutputParking.shouldPark(usbActive = true, deviceConnected = true, trackInitialized = true), "a live USB-active output is parked")
    verify(!OutputParking.shouldPark(usbActive = false, deviceConnected = true, trackInitialized = true), "mixer outputs are released as Media3 does")
    verify(!OutputParking.shouldPark(usbActive = true, deviceConnected = false, trackInitialized = true), "an unplugged DAC's output is not parked")
    verify(!OutputParking.shouldPark(usbActive = true, deviceConnected = true, trackInitialized = false), "a dead track is not parked")

    verify(open(p = null) == OutputParking.Open.OPEN, "nothing parked: open as today")
    verify(open() == OutputParking.Open.REUSE, "same config, same DAC, same owner, live, recent: reuse (a seek)")
    verify(open(config = "48k float") == OutputParking.Open.DROP_THEN_OPEN, "different config: release the parked track first")
    verify(open(deviceId = null) == OutputParking.Open.DROP_THEN_OPEN, "route no longer USB-active: release first")
    verify(open(deviceId = 8) == OutputParking.Open.DROP_THEN_OPEN, "a different USB DAC: release first")
    verify(open(alive = false) == OutputParking.Open.DROP_THEN_OPEN, "a parked track that died is not reused")
    verify(open(by = other) == OutputParking.Open.DROP_THEN_OPEN, "another deck (crossfade) never gets this deck's track, and it is freed first")
    verify(open(nowMs = 1_000L + OutputParking.HOLD_MS) == OutputParking.Open.DROP_THEN_OPEN, "a track parked for the whole hold time is not reused")
    verify(open(nowMs = 1_000L + OutputParking.HOLD_MS - 1) == OutputParking.Open.REUSE, "just inside the hold time it is reused")
    verify(OutputParking.HOLD_MS in 1_000L..2_000L, "the DAC is held for 1-2 s at most")
    verify(!OutputParking.expired(parked, 1_000L + OutputParking.HOLD_MS - 1) && OutputParking.expired(parked, 1_000L + OutputParking.HOLD_MS),
        "expiry matches the reuse window")
    println("Output parking checks passed: $count assertions.")
}
