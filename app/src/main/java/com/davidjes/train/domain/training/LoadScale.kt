package com.davidjes.train.domain.training

/**
 * Single source of truth for the rough mapping between Banister TRIMP and the
 * 0..100 "fatigue / load" figure shown across the UI and stored on planned
 * workouts. A maximal day (TRIMP ~150) maps to ~100.
 *
 * Keeping it here means the plan generator, the structured-workout builder and
 * the workout repository all agree on what "load 70" means in TRIMP terms.
 */
object LoadScale {
    const val TRIMP_PER_FATIGUE = 1.5

    /** 0..100 fatigue for a raw TRIMP value. */
    fun fatigueFromTrimp(trimp: Double): Double = (trimp / TRIMP_PER_FATIGUE).coerceIn(0.0, 100.0)

    /** Raw TRIMP target for a 0..100 fatigue figure. */
    fun trimpFromFatigue(fatigue: Double): Double = (fatigue * TRIMP_PER_FATIGUE).coerceAtLeast(0.0)
}
