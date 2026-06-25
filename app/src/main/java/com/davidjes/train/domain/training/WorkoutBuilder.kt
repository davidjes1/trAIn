package com.davidjes.train.domain.training

import com.davidjes.train.domain.model.IntensityTarget
import com.davidjes.train.domain.model.PlannedWorkout
import com.davidjes.train.domain.model.Sport
import com.davidjes.train.domain.model.StepIntensity
import com.davidjes.train.domain.model.UserProfile
import com.davidjes.train.domain.model.WorkoutBlock
import com.davidjes.train.domain.model.WorkoutStep
import com.davidjes.train.domain.model.WorkoutStructure
import com.davidjes.train.domain.model.WorkoutType
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Expands a high-level [PlannedWorkout] (type + duration + expected load) into a
 * concrete [WorkoutStructure] of blocks and steps.
 *
 * The structure is solved — not hand-written — so it genuinely *satisfies* the
 * plan: every workout type has a blueprint (warm-up / main set / cool-down), and
 * the main set's intensity (steady) or number of intervals (interval sessions)
 * is fitted so the structure's predicted Banister TRIMP converges on the planned
 * load (`expectedFatigue × LoadScale.TRIMP_PER_FATIGUE`). The result is fully
 * deterministic, offline and unit-testable; AI only narrates it.
 */
object WorkoutBuilder {

    private const val BAND = 0.025 // ± reserve-fraction width of a presented target band

    private enum class Kind { STEADY, INTERVALS, STRIDES, CIRCUIT, MULTISPORT, MOBILITY, REST }

    private data class Blueprint(
        val kind: Kind,
        val work: StepIntensity,
        val recovery: StepIntensity = StepIntensity.RECOVERY,
        val workSec: Int = 0,
        val recoverySec: Int = 0,
        val warmupFrac: Double = 0.18,
        val cooldownFrac: Double = 0.12,
        /**
         * Minimum *session-average* HR-reserve fraction this workout type should
         * sustain. Drives the duration-aware load floor: a session of this type
         * and length carries at least `duration × TRIMP(minAvgFrac)`, regardless
         * of an under-specified planned load. Keep low for easy/recovery types
         * (so they aren't over-hardened) and higher for quality work (so long
         * interval sessions get real reps instead of a big easy tail).
         */
        val minAvgFrac: Double = 0.60,
    )

    private val blueprints: Map<WorkoutType, Blueprint> = mapOf(
        WorkoutType.RUN_EASY to Blueprint(Kind.STEADY, StepIntensity.EASY, minAvgFrac = 0.60),
        WorkoutType.RUN_STRIDES to Blueprint(Kind.STRIDES, StepIntensity.EASY, StepIntensity.RECOVERY, workSec = 20, recoverySec = 60, minAvgFrac = 0.61),
        WorkoutType.RUN_THRESHOLD to Blueprint(Kind.INTERVALS, StepIntensity.THRESHOLD, StepIntensity.EASY, workSec = 480, recoverySec = 120, minAvgFrac = 0.72),
        WorkoutType.RUN_INTERVALS to Blueprint(Kind.INTERVALS, StepIntensity.VO2, StepIntensity.RECOVERY, workSec = 180, recoverySec = 120, minAvgFrac = 0.72),
        WorkoutType.RIDE_Z2 to Blueprint(Kind.STEADY, StepIntensity.EASY, minAvgFrac = 0.60),
        WorkoutType.RIDE_ENDURANCE to Blueprint(Kind.STEADY, StepIntensity.EASY, warmupFrac = 0.12, cooldownFrac = 0.08, minAvgFrac = 0.61),
        WorkoutType.RIDE_THRESHOLD to Blueprint(Kind.INTERVALS, StepIntensity.THRESHOLD, StepIntensity.EASY, workSec = 600, recoverySec = 300, minAvgFrac = 0.72),
        WorkoutType.BRICK to Blueprint(Kind.MULTISPORT, StepIntensity.STEADY, warmupFrac = 0.10, cooldownFrac = 0.10, minAvgFrac = 0.68),
        WorkoutType.STRENGTH to Blueprint(Kind.CIRCUIT, StepIntensity.STRENGTH, StepIntensity.RECOVERY, workSec = 240, recoverySec = 90, minAvgFrac = 0.45),
        WorkoutType.MOBILITY to Blueprint(Kind.MOBILITY, StepIntensity.MOBILITY, warmupFrac = 0.0, cooldownFrac = 0.0, minAvgFrac = 0.50),
        WorkoutType.SWIM to Blueprint(Kind.INTERVALS, StepIntensity.STEADY, StepIntensity.RECOVERY, workSec = 120, recoverySec = 30, minAvgFrac = 0.64),
        WorkoutType.REST to Blueprint(Kind.REST, StepIntensity.REST, warmupFrac = 0.0, cooldownFrac = 0.0, minAvgFrac = 0.0),
    )

    fun build(planned: PlannedWorkout, profile: UserProfile): WorkoutStructure =
        build(planned.type, planned.durationMin, planned.expectedFatigue, profile)

    fun build(
        type: WorkoutType,
        durationMin: Int,
        expectedFatigue: Double,
        profile: UserProfile,
    ): WorkoutStructure {
        val bp = blueprints[type] ?: blueprints.getValue(WorkoutType.RUN_EASY)
        if (durationMin <= 0 || bp.kind == Kind.REST) return WorkoutStructure.EMPTY

        // Duration-aware load floor: a session of this type and length can't carry
        // less than its minimum session-average intensity would produce. When the
        // planned load is under-specified for the duration, the floor wins — so a
        // long interval session gets real reps instead of a few reps + easy filler.
        val plannedTarget = LoadScale.trimpFromFatigue(expectedFatigue)
        val floor = minTrimp(profile, durationMin.toDouble(), bp.minAvgFrac)
        val target = maxOf(plannedTarget, floor)

        val warmupMin = allot(durationMin, bp.warmupFrac, lo = 5, hi = 15, cap = durationMin / 3)
        val cooldownMin = allot(durationMin, bp.cooldownFrac, lo = 3, hi = 10, cap = durationMin / 4)
        val mainMin = (durationMin - warmupMin - cooldownMin).coerceAtLeast(1)

        return when (bp.kind) {
            Kind.STEADY -> steady(profile, bp, target, warmupMin, mainMin, cooldownMin)
            Kind.INTERVALS -> intervals(profile, bp, target, warmupMin, mainMin, cooldownMin)
            Kind.STRIDES -> strides(profile, bp, target, warmupMin, mainMin, cooldownMin)
            Kind.CIRCUIT -> circuit(profile, bp, warmupMin, mainMin, cooldownMin)
            Kind.MULTISPORT -> brick(profile, target, warmupMin, mainMin, cooldownMin)
            Kind.MOBILITY -> mobility(profile, durationMin)
            Kind.REST -> WorkoutStructure.EMPTY
        }
    }

    /** Best-effort [WorkoutType] for a recorded session's sport (null = no template). */
    fun representativeType(sport: Sport): WorkoutType? = when (sport) {
        Sport.RUN -> WorkoutType.RUN_EASY
        Sport.RIDE -> WorkoutType.RIDE_Z2
        Sport.STRENGTH -> WorkoutType.STRENGTH
        Sport.SWIM -> WorkoutType.SWIM
        Sport.MOBILITY -> WorkoutType.MOBILITY
        Sport.BRICK -> WorkoutType.BRICK
        else -> null
    }

    // ---- builders -----------------------------------------------------------

    private fun steady(
        profile: UserProfile,
        bp: Blueprint,
        target: Double,
        warmupMin: Int,
        mainMin: Int,
        cooldownMin: Int,
    ): WorkoutStructure {
        val base = warmupTrimp(profile, warmupMin) + cooldownTrimp(profile, cooldownMin)
        val zone = bp.work.defaultZone
        val (lo, hi) = zoneBand(profile, zone)
        // Solve the steady fraction within the zone band so total TRIMP == target.
        val frac = solveFrac(lo, hi) { f -> base + minTrimp(profile, mainMin.toDouble(), f) >= target }
        val blocks = listOfNotNull(
            warmupBlock(profile, warmupMin),
            WorkoutBlock(
                name = "Main set",
                steps = listOf(step(profile, mainLabel(bp.work), bp.work, mainMin * 60, frac, zone, mainCue(bp.work))),
            ),
            cooldownBlock(profile, cooldownMin),
        )
        return finish(profile, blocks, summarySteady(warmupMin, mainMin, cooldownMin, zone))
    }

    private fun intervals(
        profile: UserProfile,
        bp: Blueprint,
        target: Double,
        warmupMin: Int,
        mainMin: Int,
        cooldownMin: Int,
    ): WorkoutStructure {
        val workZone = bp.work.defaultZone
        val recZone = bp.recovery.defaultZone
        val workMin = bp.workSec / 60.0
        val recMin = bp.recoverySec / 60.0
        val cycleSec = bp.workSec + bp.recoverySec
        val mainSec = mainMin * 60
        val maxReps = maxOf(1, mainSec / cycleSec)

        val workFracMid = zoneMid(profile, workZone)
        val recFrac = zoneMid(profile, recZone)
        val base = warmupTrimp(profile, warmupMin)

        // Closed-form: choose the number of work reps that lands the load on target,
        // treating each minute at work vs recovery as a fixed TRIMP contribution.
        val workUnit = minTrimp(profile, 1.0, workFracMid)
        val recUnit = minTrimp(profile, 1.0, recFrac)
        val denom = (workUnit - recUnit).takeIf { abs(it) > 1e-6 } ?: workUnit.coerceAtLeast(1e-6)
        val cdTrimp = cooldownTrimp(profile, cooldownMin)
        val hardMin = ((target - base - cdTrimp - mainMin * recUnit) / denom).coerceIn(0.0, mainMin.toDouble())
        val reps = (hardMin / workMin).roundToInt().coerceIn(1, maxReps)

        // Slack the reps don't consume becomes easy filler (≥60s) or is folded into the cool-down.
        val leftoverSec = (mainSec - reps * cycleSec).coerceAtLeast(0)
        val tailSec = if (leftoverSec >= 60) leftoverSec else 0
        val cooldownSec = cooldownMin * 60 + (leftoverSec - tailSec)

        // Everything except the work steps is fixed; fine-tune work intensity within
        // its band to close any residual against target.
        val fixed = base +
            minTrimp(profile, cooldownSec / 60.0, zoneMid(profile, 1)) +
            reps * minTrimp(profile, recMin, recFrac) +
            minTrimp(profile, tailSec / 60.0, recFrac)
        val (lo, hi) = zoneBand(profile, workZone)
        val workFrac = solveFrac(lo, hi) { f -> fixed + reps * minTrimp(profile, workMin, f) >= target }

        val mainBlock = WorkoutBlock(
            name = "Main set",
            repeat = reps,
            steps = listOf(
                step(profile, "Work", bp.work, bp.workSec, workFrac, workZone, workCue(bp.work)),
                step(profile, "Recovery", bp.recovery, bp.recoverySec, recFrac, recZone, "Easy — let HR fall before the next rep"),
            ),
        )
        val tail = if (tailSec > 0) {
            WorkoutBlock("Easy", listOf(step(profile, "Easy", StepIntensity.EASY, tailSec, recFrac, recZone, "Spin / jog easy")))
        } else null

        val blocks = listOfNotNull(
            warmupBlock(profile, warmupMin),
            mainBlock,
            tail,
            WorkoutBlock("Cool-down", listOf(step(profile, "Cool-down", StepIntensity.COOLDOWN, cooldownSec, zoneMid(profile, 1), 1, "Easy, flush the legs"))).takeIf { cooldownSec > 0 },
        )
        return finish(
            profile,
            blocks,
            summaryIntervals(warmupMin, reps, bp.workSec, workZone, bp.recoverySec, recZone, cooldownMin),
        )
    }

    private fun strides(
        profile: UserProfile,
        bp: Blueprint,
        target: Double,
        warmupMin: Int,
        mainMin: Int,
        cooldownMin: Int,
    ): WorkoutStructure {
        // 6 short Z5 accelerations live inside an easy aerobic main; the easy
        // portion is solved to carry the load.
        val strideReps = 6
        val strideCycleSec = bp.workSec + bp.recoverySec
        val stridesSec = (strideReps * strideCycleSec).coerceAtMost(mainMin * 60 - 60).coerceAtLeast(0)
        val easySec = (mainMin * 60 - stridesSec).coerceAtLeast(60)
        val easyZone = bp.work.defaultZone
        val (lo, hi) = zoneBand(profile, easyZone)

        val strideTrimp = strideReps * (minTrimp(profile, bp.workSec / 60.0, zoneMid(profile, 5)) +
            minTrimp(profile, bp.recoverySec / 60.0, zoneMid(profile, 1)))
        val base = warmupTrimp(profile, warmupMin) + cooldownTrimp(profile, cooldownMin) + strideTrimp
        val easyFrac = solveFrac(lo, hi) { f -> base + minTrimp(profile, easySec / 60.0, f) >= target }

        val blocks = listOfNotNull(
            warmupBlock(profile, warmupMin),
            WorkoutBlock("Easy", listOf(step(profile, "Easy", StepIntensity.EASY, easySec, easyFrac, easyZone, "Relaxed aerobic running"))),
            WorkoutBlock(
                name = "Strides",
                repeat = strideReps,
                steps = listOf(
                    step(profile, "Stride", StepIntensity.VO2, bp.workSec, zoneMid(profile, 5), 5, "Fast but smooth — build to near-max, no straining"),
                    step(profile, "Walk back", StepIntensity.RECOVERY, bp.recoverySec, zoneMid(profile, 1), 1, "Full recovery"),
                ),
            ),
            cooldownBlock(profile, cooldownMin),
        )
        return finish(profile, blocks, "${warmupMin}m WU · ${easySec / 60}m easy · ${strideReps}×${bp.workSec}s strides · ${cooldownMin}m CD")
    }

    private fun circuit(
        profile: UserProfile,
        bp: Blueprint,
        warmupMin: Int,
        mainMin: Int,
        cooldownMin: Int,
    ): WorkoutStructure {
        // Strength load is not HR-driven; build sensible rounds and report the
        // (low) predicted aerobic TRIMP without solving to a target.
        val cycleSec = bp.workSec + bp.recoverySec
        val rounds = maxOf(2, (mainMin * 60) / cycleSec)
        val perRoundSec = (mainMin * 60) / rounds
        val workSec = (perRoundSec * 2) / 3
        val restSec = (perRoundSec - workSec).coerceAtLeast(30)
        val blocks = listOfNotNull(
            warmupBlock(profile, warmupMin).takeIf { warmupMin > 0 },
            WorkoutBlock(
                name = "Circuit",
                repeat = rounds,
                steps = listOf(
                    step(profile, "Work", StepIntensity.STRENGTH, workSec, zoneMid(profile, 2), 2, "Controlled tempo, full range of motion"),
                    step(profile, "Rest", StepIntensity.RECOVERY, restSec, zoneMid(profile, 1), 1, "Reset between exercises"),
                ),
            ),
            cooldownBlock(profile, cooldownMin).takeIf { cooldownMin > 0 },
        )
        return finish(profile, blocks, "$rounds rounds · ${workSec}s work / ${restSec}s rest")
    }

    private fun brick(
        profile: UserProfile,
        target: Double,
        warmupMin: Int,
        mainMin: Int,
        cooldownMin: Int,
    ): WorkoutStructure {
        val bikeMin = (mainMin * 0.6).roundToInt().coerceAtLeast(1)
        val runMin = (mainMin - bikeMin).coerceAtLeast(1)
        val bikeZone = StepIntensity.STEADY.defaultZone // Z3
        val runZone = StepIntensity.THRESHOLD.defaultZone // Z4
        val bikeFrac = zoneMid(profile, bikeZone)
        val base = warmupTrimp(profile, warmupMin) + cooldownTrimp(profile, cooldownMin) +
            minTrimp(profile, bikeMin.toDouble(), bikeFrac)
        val (lo, hi) = zoneBand(profile, runZone)
        val runFrac = solveFrac(lo, hi) { f -> base + minTrimp(profile, runMin.toDouble(), f) >= target }

        val blocks = listOfNotNull(
            warmupBlock(profile, warmupMin),
            WorkoutBlock("Bike", listOf(step(profile, "Bike", StepIntensity.STEADY, bikeMin * 60, bikeFrac, bikeZone, "Steady aerobic — save the legs"))),
            WorkoutBlock("Run", listOf(step(profile, "Run", StepIntensity.THRESHOLD, runMin * 60, runFrac, runZone, "Off the bike — settle into race effort quickly"))),
            cooldownBlock(profile, cooldownMin),
        )
        return finish(profile, blocks, "${warmupMin}m WU · ${bikeMin}m bike Z$bikeZone · ${runMin}m run Z$runZone · ${cooldownMin}m CD")
    }

    private fun mobility(profile: UserProfile, durationMin: Int): WorkoutStructure {
        val blocks = listOf(
            WorkoutBlock(
                name = "Mobility",
                steps = listOf(step(profile, "Mobility / yoga", StepIntensity.MOBILITY, durationMin * 60, zoneMid(profile, 1), 1, "Slow, breathing-led; keep HR low")),
            ),
        )
        return finish(profile, blocks, "${durationMin}m mobility · Z1")
    }

    // ---- shared pieces ------------------------------------------------------

    private fun warmupBlock(profile: UserProfile, min: Int): WorkoutBlock? =
        if (min <= 0) null else WorkoutBlock(
            "Warm-up",
            listOf(step(profile, "Warm-up", StepIntensity.WARMUP, min * 60, zoneMid(profile, 2), 2, "Ease in, gradually lift to Z2")),
        )

    private fun cooldownBlock(profile: UserProfile, min: Int): WorkoutBlock? =
        if (min <= 0) null else WorkoutBlock(
            "Cool-down",
            listOf(step(profile, "Cool-down", StepIntensity.COOLDOWN, min * 60, zoneMid(profile, 1), 1, "Easy, flush the legs")),
        )

    private fun warmupTrimp(profile: UserProfile, min: Int) =
        if (min <= 0) 0.0 else minTrimp(profile, min.toDouble(), zoneMid(profile, 2))

    private fun cooldownTrimp(profile: UserProfile, min: Int) =
        if (min <= 0) 0.0 else minTrimp(profile, min.toDouble(), zoneMid(profile, 1))

    private fun finish(profile: UserProfile, blocks: List<WorkoutBlock>, summary: String): WorkoutStructure {
        val totalSec = blocks.sumOf { it.durationSec }
        val trimp = structureTrimp(profile, blocks)
        return WorkoutStructure(blocks, totalSec, trimp, summary)
    }

    /**
     * Build a step whose presented target is a tight HR band centred on the
     * solved [frac]. The band is clamped only to [0,1] (not to the zone edge) so
     * its midpoint stays exactly at [frac] — that keeps [structureTrimp] equal to
     * the load the solver converged on. [zone] is the intended zone label.
     */
    private fun step(
        profile: UserProfile,
        label: String,
        intensity: StepIntensity,
        durationSec: Int,
        frac: Double,
        zone: Int,
        cue: String?,
    ): WorkoutStep {
        val lo = (frac - BAND).coerceIn(0.0, 1.0)
        val hi = (frac + BAND).coerceIn(0.0, 1.0)
        return WorkoutStep(
            label = label,
            intensity = intensity,
            durationSec = durationSec,
            target = IntensityTarget(zone, zone, hrForFrac(profile, lo), hrForFrac(profile, hi)),
            cue = cue,
        )
    }

    /** TRIMP of the whole structure, computed from each step's target-midpoint HR. */
    private fun structureTrimp(profile: UserProfile, blocks: List<WorkoutBlock>): Double =
        blocks.sumOf { b ->
            b.repeat * b.steps.sumOf { s ->
                val midHr = (s.target.hrLow + s.target.hrHigh) / 2
                TrimpCalculator.trimp(s.durationSec / 60.0, midHr, profile.sex, profile.restingHr, profile.maxHr)
            }
        }

    /** TRIMP for [minutes] held at reserve fraction [frac]. */
    private fun minTrimp(profile: UserProfile, minutes: Double, frac: Double): Double =
        TrimpCalculator.trimp(minutes, hrForFrac(profile, frac), profile.sex, profile.restingHr, profile.maxHr)

    /** Bisection for the smallest frac in [lo,hi] at which [reached] flips true (monotone). */
    private inline fun solveFrac(lo: Double, hi: Double, reached: (Double) -> Boolean): Double {
        if (reached(lo)) return lo            // even the easiest end already meets/exceeds target
        if (!reached(hi)) return hi           // can't reach within band → cap at the hard end
        var a = lo
        var b = hi
        repeat(36) {
            val m = (a + b) / 2
            if (reached(m)) b = m else a = m
        }
        return (a + b) / 2
    }

    private fun allot(totalMin: Int, frac: Double, lo: Int, hi: Int, cap: Int): Int {
        if (frac <= 0.0) return 0
        return (totalMin * frac).roundToInt().coerceIn(lo, hi).coerceAtMost(cap.coerceAtLeast(0))
    }

    private fun zoneBand(profile: UserProfile, zone: Int): Pair<Double, Double> {
        val idx = (zone - 1).coerceIn(0, 4)
        val z = profile.zones.getOrElse(idx) { UserProfile.DEFAULT_ZONES[idx] }
        return z.minFrac to z.maxFrac
    }

    private fun zoneMid(profile: UserProfile, zone: Int): Double {
        val (a, b) = zoneBand(profile, zone)
        return (a + b) / 2
    }

    private fun hrForFrac(profile: UserProfile, frac: Double): Int =
        (profile.restingHr + frac.coerceIn(0.0, 1.0) * (profile.maxHr - profile.restingHr)).roundToInt()

    // ---- labels / cues / summaries -----------------------------------------

    private fun mainLabel(work: StepIntensity) = when (work) {
        StepIntensity.EASY -> "Easy"
        StepIntensity.STEADY -> "Steady"
        StepIntensity.TEMPO -> "Tempo"
        StepIntensity.THRESHOLD -> "Threshold"
        else -> work.display
    }

    private fun mainCue(work: StepIntensity) = when (work) {
        StepIntensity.EASY -> "Conversational — nose-breathing pace"
        StepIntensity.STEADY -> "Steady aerobic, controlled"
        StepIntensity.TEMPO, StepIntensity.THRESHOLD -> "Comfortably hard, controlled breathing"
        else -> null
    }

    private fun workCue(work: StepIntensity) = when (work) {
        StepIntensity.VO2 -> "Hard but controlled — last rep should match the first"
        StepIntensity.THRESHOLD -> "At threshold — sustainable but with intent"
        StepIntensity.ANAEROBIC -> "Near-max — commit, then recover fully"
        else -> "Hold the target band"
    }

    private fun summarySteady(wu: Int, main: Int, cd: Int, zone: Int): String =
        "${wu}m WU · ${main}m Z$zone · ${cd}m CD"

    private fun summaryIntervals(wu: Int, reps: Int, workSec: Int, workZone: Int, recSec: Int, recZone: Int, cd: Int): String {
        fun seg(sec: Int) = if (sec % 60 == 0) "${sec / 60}m" else "${sec}s"
        return "${wu}m WU · ${reps}×${seg(workSec)} Z$workZone / ${seg(recSec)} Z$recZone · ${cd}m CD"
    }
}
