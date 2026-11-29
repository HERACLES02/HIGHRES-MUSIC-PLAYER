package com.localmusic.core

fun playCountChecks() {
    var count = 0
    fun verify(ok: Boolean, msg: String) { count++; check(ok) { "Play count: $msg" } }
    val clock = longArrayOf(1_000)
    /** Plays from [fromMs] to [toMs] in the service's 250 ms playing ticks; returns how many plays counted. */
    fun PlayCounter.play(fromMs: Long, toMs: Long): Int {
        var plays = 0
        var position = fromMs
        while (position < toMs) {
            position = minOf(position + 250, toMs); clock[0] += 250
            if (observe(position, clock[0], true)) plays++
        }
        return plays
    }
    fun PlayCounter.jump(toMs: Long, playing: Boolean = true) = observe(toMs, clock[0] + 250, playing).also { clock[0] += 250 }
    fun counter(durationMs: Long?, fromMs: Long = 0) = PlayCounter().apply { begin(durationMs, fromMs, clock[0]) }

    verify(PlayCounter.thresholdMs(200_000) == 100_000L, "a 3:20 song counts at half its length")
    verify(PlayCounter.thresholdMs(600_000) == 240_000L, "a 10-minute song counts at 4 minutes")
    verify(PlayCounter.thresholdMs(null) == 240_000L && PlayCounter.thresholdMs(0) == 240_000L, "unknown length counts at 4 minutes")

    var c = counter(200_000)
    verify(c.play(0, 99_750) == 0, "just before half does not count")
    verify(c.play(99_750, 100_000) == 1, "reaching half counts once")
    verify(c.play(100_000, 200_000) == 0, "playing on to the end does not count again")

    verify(counter(200_000).play(0, 10_000) == 0, "a skip after 10 seconds does not count")
    verify(counter(600_000).play(0, 240_000) == 1, "a long song counts after 4 minutes")
    verify(counter(null).play(0, 239_750) == 0 && counter(null).play(0, 240_000) == 1, "unknown length counts after 4 minutes, not before")

    c = counter(200_000)
    c.play(0, 5_000)
    verify(!c.jump(150_000), "seeking forward past half does not count")
    verify(c.play(150_000, 200_000) == 0, "after a forward seek only listened time counts (about 55 s of 100 s)")

    c = counter(200_000)
    c.play(0, 60_000); c.jump(110_000)
    verify(c.play(110_000, 149_750) == 1, "listened time before and after a seek adds up to the mark")

    c = counter(200_000)
    verify(c.play(0, 100_000) == 1, "first pass counts")
    c.jump(0)
    verify(c.play(0, 200_000) == 0, "seeking back does not count the song twice within one playback")

    c = counter(200_000)
    c.play(0, 10_000)
    repeat(300) { clock[0] += 1_000; c.observe(10_000, clock[0], false) }
    verify(c.play(10_000, 20_000) == 0, "paused time is not listened time")
    c.jump(150_000, playing = false)
    verify(c.play(150_000, 200_000) == 0, "a seek while paused earns nothing")

    c = counter(200_000)
    c.play(0, 10_000)
    clock[0] += 600_000
    verify(!c.observe(190_000, clock[0], true), "a late observation after a long gap cannot count a jump as listening")

    var loops = 0
    c = PlayCounter()
    repeat(2) { c.begin(30_000, 0, clock[0]); loops += c.play(0, 30_000) }
    verify(loops == 2, "repeat-one twice through a short song counts twice")

    c = counter(200_000, fromMs = 120_000)
    verify(c.play(120_000, 200_000) == 0, "a resumed playback counts only what it plays (80 s of 100 s)")

    c = PlayCounter()
    verify(!c.observe(500_000, clock[0] + 250, true), "nothing counts before a playback begins")

    println("Play count checks passed: $count assertions.")
}
