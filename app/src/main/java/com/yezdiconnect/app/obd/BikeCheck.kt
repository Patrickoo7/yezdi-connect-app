package com.yezdiconnect.app.obd

enum class Level { Low, Normal, High, TooHigh }

/** A scale for one reading: its ends, and the part of it that is normal. */
data class Scale(val from: Double, val to: Double, val normalFrom: Double, val normalTo: Double) {
    /** Where [value] sits between the ends: 0 to 1. */
    fun at(value: Double): Float = ((value - from) / (to - from)).coerceIn(0.0, 1.0).toFloat()
}

/** What the check-up says at the top while an adapter is connected. */
sealed interface Verdict {
    data object EngineTooHot : Verdict
    data class Faults(val count: Int) : Verdict
    data object EngineHot : Verdict
    data class Battery(val level: Level, val running: Boolean) : Verdict
    data class Watching(val count: Int) : Verdict
    data object NoAnswer : Verdict
    data object Checking : Verdict
    data class CheckFailed(val message: String) : Verdict
    data object NotChecked : Verdict
    data object Fine : Verdict
}

/** Judges what the bike reports: what is normal, what to tell the rider first, and which view to show. */
object BikeCheck {
    // From one published review; the owner will compare it with the bike's own tachometer.
    const val RED_ZONE_RPM = 8_000.0
    const val MAX_RPM = 9_000.0

    // General figures for a 12 V battery and a liquid-cooled engine, not Yezdi's own.
    val engineScale = Scale(20.0, 130.0, normalFrom = 60.0, normalTo = 110.0)
    private const val TOO_HOT_C = 118.0
    private val batteryOff = Scale(11.0, 15.0, normalFrom = 12.0, normalTo = 15.0)
    private val batteryRunning = Scale(12.0, 16.0, normalFrom = 13.0, normalTo = 15.0)

    fun batteryScale(running: Boolean): Scale = if (running) batteryRunning else batteryOff

    /** [Level.Low] is only a cold engine. */
    fun engine(celsius: Double): Level = when {
        celsius < engineScale.normalFrom -> Level.Low
        celsius < engineScale.normalTo -> Level.Normal
        celsius < TOO_HOT_C -> Level.High
        else -> Level.TooHigh
    }

    fun battery(volts: Double, running: Boolean): Level {
        val scale = batteryScale(running)
        return when {
            volts < scale.normalFrom -> Level.Low
            volts > scale.normalTo -> Level.High
            else -> Level.Normal
        }
    }

    fun isRunning(live: ObdLive?): Boolean = fresh(live, ObdPid.RPM).isAboveZero()

    /** What is wrong with the voltage right now; null when nothing is, or when it is unknown. */
    fun batteryProblem(live: ObdLive?): Verdict.Battery? {
        val running = isRunning(live)
        return live?.volts?.let { battery(it, running) }?.takeIf { it != Level.Normal }?.let { Verdict.Battery(it, running) }
    }

    /**
     * The most urgent thing to say. [Verdict.Fine] needs codes that were really read and are empty.
     * No [live] at all is only for a saved check: then the codes alone decide.
     */
    fun verdict(live: ObdLive?, codes: FaultCodes): Verdict = verdict(live, codes, batteryProblem(live))

    private fun verdict(live: ObdLive?, codes: FaultCodes, battery: Verdict.Battery?): Verdict {
        val engine = fresh(live, ObdPid.COOLANT_TEMP)?.let(::engine)
        val (pending, stored) = (codes as? FaultCodes.Read)?.codes.orEmpty().partition { it.pending }
        return when {
            engine == Level.TooHigh -> Verdict.EngineTooHot
            stored.isNotEmpty() -> Verdict.Faults(stored.size)
            engine == Level.High -> Verdict.EngineHot
            battery != null -> battery
            pending.isNotEmpty() -> Verdict.Watching(pending.size)
            live?.stale == true -> Verdict.NoAnswer
            else -> when (codes) {
                FaultCodes.Reading -> Verdict.Checking
                is FaultCodes.Failed -> Verdict.CheckFailed(codes.message)
                FaultCodes.NotRead -> Verdict.NotChecked
                is FaultCodes.Read -> Verdict.Fine
            }
        }
    }

    /** Null when there is nothing to say. Fault codes wait until the ride is over, and a battery problem until it [batteryLasts]. */
    fun ridingWarning(live: ObdLive?, batteryLasts: Boolean): Verdict? =
        verdict(live, FaultCodes.Read(emptyList(), at = 0), batteryProblem(live).takeIf { batteryLasts }).takeIf { it != Verdict.Fine }

    fun isRiding(live: ObdLive?, recording: Boolean): Boolean =
        recording || isRunning(live) || fresh(live, ObdPid.SPEED).isAboveZero()

    /** The adapter's speed while it is fresh, otherwise the phone's. */
    fun speed(live: ObdLive?, gpsKmh: Double?): Double? = fresh(live, ObdPid.SPEED) ?: gpsKmh

    /** A value the bike gave just now; null when it is unknown or old. */
    fun fresh(live: ObdLive?, pid: ObdPid): Double? = live?.takeIf { !it.stale }?.values?.get(pid)

    private fun Double?.isAboveZero() = this != null && this > 0
}
