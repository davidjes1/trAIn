package com.davidjes.train.domain.ai

import com.davidjes.train.domain.model.Readiness
import com.davidjes.train.domain.model.WorkoutStructure
import com.davidjes.train.domain.model.WorkoutType
import kotlin.math.roundToInt

/**
 * Deterministic, clinical-voice narration for a generated [WorkoutStructure].
 * This is the always-available fallback that [GeminiService.narrateWorkout]
 * returns by default; an on-device Gemini Nano binding can override that method
 * to rephrase the same facts more conversationally.
 *
 * It explains *why* and *how*, grounded in the structure the deterministic
 * builder produced — it never invents the numbers.
 */
object WorkoutNarrator {

    fun describe(structure: WorkoutStructure, type: WorkoutType, context: AiContext?): String {
        if (structure.isEmpty) return "Rest day — no structured session. Light movement is fine if you feel good."

        val intent = intentFor(type)
        val load = structure.predictedTrimp.roundToInt()
        val tailor = tailoring(context)
        return buildString {
            append(intent)
            append(" ")
            append(structure.summary)
            append(". Targets ~")
            append(load)
            append(" load")
            if (tailor != null) {
                append("; ")
                append(tailor)
            } else {
                append(".")
            }
        }
    }

    private fun intentFor(type: WorkoutType): String = when (type) {
        WorkoutType.RUN_EASY -> "Easy aerobic run to build base and aid recovery."
        WorkoutType.RUN_STRIDES -> "Easy run with strides to keep the legs sharp without adding fatigue."
        WorkoutType.RUN_THRESHOLD -> "Threshold work to lift your sustainable pace and clear lactate."
        WorkoutType.RUN_INTERVALS -> "VO2 intervals to develop aerobic power; the hard reps drive the adaptation."
        WorkoutType.RIDE_Z2 -> "Zone 2 ride — pure aerobic volume, low stress."
        WorkoutType.RIDE_ENDURANCE -> "Endurance ride to extend aerobic durability."
        WorkoutType.RIDE_THRESHOLD -> "Bike threshold intervals to raise FTP-zone capacity."
        WorkoutType.BRICK -> "Race-simulation brick — practice running off the bike at effort."
        WorkoutType.STRENGTH -> "Strength circuit for durability and injury resistance; keep form clean over load."
        WorkoutType.MOBILITY -> "Mobility / recovery session to restore range and downshift the nervous system."
        WorkoutType.SWIM -> "Aerobic swim set focused on form under mild fatigue."
        WorkoutType.REST -> "Rest day."
    }

    /** A short tailoring clause from today's readiness / form, if available. */
    private fun tailoring(c: AiContext?): String? {
        c ?: return null
        val tsb = c.load?.tsb?.roundToInt()
        return when {
            c.readiness?.level == Readiness.Level.RECOVER ->
                "readiness is low${c.readiness.drivers.firstOrNull()?.let { " ($it)" } ?: ""}, so favor the easy end of each band."
            c.readiness?.level == Readiness.Level.VERY_READY && (tsb == null || tsb >= 0) ->
                "you're fresh — execute it fully."
            tsb != null && tsb <= -15 ->
                "you're carrying fatigue (TSB $tsb), so hold the lower end and stop a rep early if form fades."
            else -> "keep the targets honest and finish controlled."
        }
    }
}
