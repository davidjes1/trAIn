package com.davidjes.train.ui.workout

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.davidjes.train.data.prefs.ProfileRepository
import com.davidjes.train.data.repository.PlanRepository
import com.davidjes.train.data.repository.WorkoutRepository
import com.davidjes.train.domain.model.Workout
import com.davidjes.train.domain.model.WorkoutStructure
import com.davidjes.train.domain.training.LoadScale
import com.davidjes.train.domain.training.WorkoutBuilder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class WorkoutUiState(
    val loading: Boolean = true,
    val workout: Workout? = null,
    val hrSeries: List<Float> = emptyList(),
    val zoneDurations: List<String> = emptyList(),
    /** Block/interval structure for this session (from the linked plan, or a template). */
    val structure: WorkoutStructure? = null,
    /** True when [structure] came from the planned workout this session completed. */
    val structureFromPlan: Boolean = false,
)

@HiltViewModel
class WorkoutViewModel @Inject constructor(
    private val workoutRepository: WorkoutRepository,
    private val planRepository: PlanRepository,
    private val profileRepository: ProfileRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(WorkoutUiState())
    val state = _state.asStateFlow()

    fun load(id: String) {
        if (_state.value.workout?.id == id) return
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val workout = workoutRepository.workout(id)
            val hr = workout?.let { workoutRepository.hrSeries(it.start, it.end) } ?: emptyList()
            val structurePair = workout?.let { buildStructure(it) }
            _state.update {
                it.copy(
                    loading = false,
                    workout = workout,
                    hrSeries = hr,
                    zoneDurations = workout?.zones?.asList()?.map { sec -> formatDuration(sec) } ?: emptyList(),
                    structure = structurePair?.first,
                    structureFromPlan = structurePair?.second ?: false,
                )
            }
        }
    }

    /**
     * Resolve a block structure for a recorded session: prefer the planned
     * workout it completed (exact prescription), otherwise fall back to a
     * representative template for its sport, duration and load.
     */
    private suspend fun buildStructure(workout: Workout): Pair<WorkoutStructure, Boolean>? {
        val profile = profileRepository.profile.first()
        val linked = planRepository
            .plannedBetween(workout.date.minusDays(2), workout.date.plusDays(2))
            .first()
            .firstOrNull { it.completedWorkoutId == workout.id }
        if (linked != null) {
            return WorkoutBuilder.build(linked, profile) to true
        }
        val type = WorkoutBuilder.representativeType(workout.sport) ?: return null
        val minutes = (workout.durationSeconds / 60).toInt().coerceAtLeast(1)
        val fatigue = LoadScale.fatigueFromTrimp(workout.trainingLoad)
        val structure = WorkoutBuilder.build(type, minutes, fatigue, profile)
        return if (structure.isEmpty) null else structure to false
    }

    private fun formatDuration(seconds: Long): String {
        val m = seconds / 60
        return if (m >= 60) "${m / 60}h${(m % 60).toString().padStart(2, '0')}" else "${m}m"
    }
}
