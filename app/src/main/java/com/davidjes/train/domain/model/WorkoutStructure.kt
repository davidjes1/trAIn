package com.davidjes.train.domain.model

/**
 * Structured, executable detail for a workout — the concrete block / interval
 * breakdown that "satisfies" a high-level [PlannedWorkout].
 *
 * Generated deterministically by [com.davidjes.train.domain.training.WorkoutBuilder]
 * so it is reproducible, unit-testable and offline-safe; an AI layer only ever
 * *narrates* this structure, it never produces the numbers.
 */

/** Physiological intent of a single step. [defaultZone] (1..5) anchors its HR band. */
enum class StepIntensity(val display: String, val defaultZone: Int) {
    WARMUP("Warm-up", 2),
    RECOVERY("Recovery", 1),
    EASY("Easy", 2),
    STEADY("Steady", 3),
    TEMPO("Tempo", 3),
    THRESHOLD("Threshold", 4),
    VO2("VO2 max", 5),
    ANAEROBIC("Anaerobic", 5),
    STRENGTH("Strength", 2),
    MOBILITY("Mobility", 1),
    COOLDOWN("Cool-down", 1),
    REST("Rest", 1),
}

/**
 * Target band for a step: a zone range (1..5) plus the concrete HR bounds (bpm)
 * derived from the athlete's profile at build time, so the UI renders without
 * needing the profile again.
 */
data class IntensityTarget(
    val zoneLow: Int,    // 1..5
    val zoneHigh: Int,   // 1..5 (== zoneLow for a single zone)
    val hrLow: Int,      // bpm
    val hrHigh: Int,     // bpm
) {
    val zoneLabel: String get() = if (zoneLow == zoneHigh) "Z$zoneLow" else "Z$zoneLow–Z$zoneHigh"
    val hrLabel: String get() = if (hrLow == hrHigh) "$hrLow bpm" else "$hrLow–$hrHigh bpm"
}

/** One contiguous effort within a block. */
data class WorkoutStep(
    val label: String,
    val intensity: StepIntensity,
    val durationSec: Int,
    val target: IntensityTarget,
    val cue: String? = null,
)

/** A named group of steps, optionally repeated (e.g. "Main set" ×5). */
data class WorkoutBlock(
    val name: String,
    val steps: List<WorkoutStep>,
    val repeat: Int = 1,
) {
    val durationSec: Int get() = repeat * steps.sumOf { it.durationSec }

    /** Steps expanded with repeats applied, in execution order. */
    fun flatten(): List<WorkoutStep> = buildList {
        for (i in 0 until repeat) addAll(steps)
    }
}

/**
 * Full structured prescription. [predictedTrimp] is the Banister load this
 * structure should produce; the builder converges it toward the planned
 * workout's target so the detail genuinely satisfies the plan.
 */
data class WorkoutStructure(
    val blocks: List<WorkoutBlock>,
    val totalDurationSec: Int,
    val predictedTrimp: Double,
    val summary: String,
) {
    val isEmpty: Boolean get() = blocks.isEmpty()
    val totalDurationMin: Int get() = (totalDurationSec + 30) / 60

    /** Every step in execution order, repeats expanded. */
    fun flatten(): List<WorkoutStep> = blocks.flatMap { it.flatten() }

    companion object {
        val EMPTY = WorkoutStructure(emptyList(), 0, 0.0, "Rest")
    }
}
