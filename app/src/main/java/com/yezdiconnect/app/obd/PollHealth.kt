package com.yezdiconnect.app.obd

/**
 * Decides, while polling, when problems mean "give up" and when the bike has simply gone quiet.
 * - A few slow replies in a row are tolerated (K-line bikes are sometimes slow); after
 *   [maxConsecutiveTimeouts] in a row, the connection is treated as lost.
 * - When whole polling cycles get no answers (e.g. ignition switched off while the adapter stays
 *   powered), the data is "stale" after [staleAfterEmptyCycles] such cycles.
 */
class PollHealth(private val maxConsecutiveTimeouts: Int = 3, private val staleAfterEmptyCycles: Int = 3) {
    var consecutiveTimeouts = 0
        private set
    private var emptyCycles = 0

    /** Call when a request timed out. Returns true when it's time to give up. */
    fun onTimeout(): Boolean {
        consecutiveTimeouts++
        return consecutiveTimeouts >= maxConsecutiveTimeouts
    }

    /** Call when the adapter replied (even with "NO DATA"). */
    fun onAnswer() {
        consecutiveTimeouts = 0
    }

    /** Call after each polling cycle with the number of values that came back. */
    fun onCycle(answers: Int, expectAnswers: Boolean) {
        emptyCycles = if (!expectAnswers || answers > 0) 0 else emptyCycles + 1
    }

    val stale: Boolean get() = emptyCycles >= staleAfterEmptyCycles
}
