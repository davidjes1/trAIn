package com.davidjes.train.domain

import com.davidjes.train.domain.model.UserProfile
import com.davidjes.train.domain.model.WorkoutType
import com.davidjes.train.domain.training.LoadScale
import com.davidjes.train.domain.training.WorkoutBuilder
import com.davidjes.train.domain.training.WorkoutLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutBuilderTest {

    private val profile = UserProfile() // male, RHR 55, maxHR 190, default zones

    @Test
    fun everyPlannableTypeExpandsToAValidStructure() {
        WorkoutType.entries.filter { it != WorkoutType.REST }.forEach { type ->
            val preset = WorkoutLibrary.preset(type)
            val s = WorkoutBuilder.build(type, preset.durationMin, preset.expectedFatigue, profile)

            assertFalse("$type produced an empty structure", s.isEmpty)
            assertTrue("$type has no blocks", s.blocks.isNotEmpty())
            assertTrue("$type predicted load should be > 0", s.predictedTrimp > 0.0)
            assertTrue("$type summary should be set", s.summary.isNotBlank())
            // Total duration should land within ~3 min of the requested duration.
            assertTrue(
                "$type total ${s.totalDurationMin}m far from requested ${preset.durationMin}m",
                kotlin.math.abs(s.totalDurationMin - preset.durationMin) <= 3,
            )
            // Every step carries a concrete HR target.
            s.flatten().forEach { step ->
                assertTrue("$type step '${step.label}' has no HR target", step.target.hrLow > 0)
                assertTrue("$type step duration must be > 0", step.durationSec > 0)
            }
        }
    }

    @Test
    fun restProducesEmptyStructure() {
        val s = WorkoutBuilder.build(WorkoutType.REST, 0, 0.0, profile)
        assertTrue(s.isEmpty)
    }

    @Test
    fun steadyRunConvergesOnPlannedLoad() {
        val fatigue = 45.0
        val s = WorkoutBuilder.build(WorkoutType.RUN_EASY, 35, fatigue, profile)
        val target = LoadScale.trimpFromFatigue(fatigue)
        val errPct = kotlin.math.abs(s.predictedTrimp - target) / target
        assertTrue("RUN_EASY load ${s.predictedTrimp} should track target $target (err ${errPct})", errPct < 0.10)
    }

    @Test
    fun intervalSessionConvergesOnPlannedLoad() {
        // Fatigue chosen above the duration-aware floor so the planned load binds.
        val fatigue = 110.0
        val s = WorkoutBuilder.build(WorkoutType.RUN_INTERVALS, 50, fatigue, profile)
        val target = LoadScale.trimpFromFatigue(fatigue)
        val errPct = kotlin.math.abs(s.predictedTrimp - target) / target
        assertTrue("RUN_INTERVALS load ${s.predictedTrimp} should track target $target (err ${errPct})", errPct < 0.15)

        // It really is an interval session: a repeated main set exists.
        assertTrue("expected a repeated main set", s.blocks.any { it.name == "Main set" && it.repeat >= 1 })
    }

    @Test
    fun higherPlannedLoadProducesMoreWork() {
        // Both above the steady floor for 45 min so the planned load drives the result.
        val easy = WorkoutBuilder.build(WorkoutType.RUN_EASY, 45, 60.0, profile)
        val hard = WorkoutBuilder.build(WorkoutType.RUN_EASY, 45, 75.0, profile)
        assertTrue(
            "more expected fatigue should raise predicted load (${easy.predictedTrimp} vs ${hard.predictedTrimp})",
            hard.predictedTrimp > easy.predictedTrimp,
        )
    }

    @Test
    fun intervalLoadScalesWithExpectedFatigue() {
        // Both above the floor (~146 TRIMP at 50 min) so the planned load varies the result.
        val low = WorkoutBuilder.build(WorkoutType.RUN_INTERVALS, 50, 105.0, profile)
        val high = WorkoutBuilder.build(WorkoutType.RUN_INTERVALS, 50, 140.0, profile)
        assertTrue(
            "harder interval plan should carry more load (${low.predictedTrimp} vs ${high.predictedTrimp})",
            high.predictedTrimp > low.predictedTrimp,
        )
    }

    @Test
    fun durationAwareFloorLiftsUnderSpecifiedIntervalSession() {
        // A 50-min VO2 plan tagged with a low expected fatigue should NOT collapse
        // to a couple of reps + a big easy tail: the duration-aware floor lifts the
        // effective load so the session gets real reps.
        val planned = LoadScale.trimpFromFatigue(50.0) // 75
        val s = WorkoutBuilder.build(WorkoutType.RUN_INTERVALS, 50, 50.0, profile)
        assertTrue(
            "floor should lift load well above the under-specified plan (${s.predictedTrimp} vs planned $planned)",
            s.predictedTrimp > planned * 1.3,
        )
        val mainReps = s.blocks.first { it.name == "Main set" }.repeat
        assertTrue("expected several work reps after flooring, got $mainReps", mainReps >= 4)
    }

    @Test
    fun easyDayIsNotOverHardenedByFloor() {
        // At the preset duration the floor must not turn an easy run into a hard one.
        val s = WorkoutBuilder.build(WorkoutType.RUN_EASY, 35, 45.0, profile)
        val target = LoadScale.trimpFromFatigue(45.0)
        val errPct = kotlin.math.abs(s.predictedTrimp - target) / target
        assertTrue("easy run load ${s.predictedTrimp} should stay near planned $target", errPct < 0.12)
    }

    @Test
    fun structureIsBookendedByWarmupAndCooldown() {
        val s = WorkoutBuilder.build(WorkoutType.RUN_THRESHOLD, 45, 70.0, profile)
        assertEquals("Warm-up", s.blocks.first().name)
        assertEquals("Cool-down", s.blocks.last().name)
    }

    @Test
    fun blockDurationEqualsSumOfStepsTimesRepeat() {
        val s = WorkoutBuilder.build(WorkoutType.RIDE_THRESHOLD, 60, 72.0, profile)
        s.blocks.forEach { b ->
            val expected = b.repeat * b.steps.sumOf { it.durationSec }
            assertEquals("block ${b.name} duration", expected, b.durationSec)
        }
        assertEquals("total = sum of blocks", s.blocks.sumOf { it.durationSec }, s.totalDurationSec)
    }

    @Test
    fun representativeTypeMapsKnownSports() {
        assertEquals(WorkoutType.RUN_EASY, WorkoutBuilder.representativeType(com.davidjes.train.domain.model.Sport.RUN))
        assertEquals(WorkoutType.RIDE_Z2, WorkoutBuilder.representativeType(com.davidjes.train.domain.model.Sport.RIDE))
        assertEquals(null, WorkoutBuilder.representativeType(com.davidjes.train.domain.model.Sport.WALK))
    }
}
