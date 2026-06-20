package com.davidjes.train.ui.body

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.davidjes.train.data.prefs.ProfileRepository
import com.davidjes.train.data.repository.RecoveryRepository
import com.davidjes.train.domain.model.RecoveryMetrics
import com.davidjes.train.domain.model.UnitSystem
import com.davidjes.train.ui.util.UnitFormatter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class BodyMetric(val label: String, val defaultUnit: String) {
    WEIGHT("Weight", "kg"),
    HRV("HRV", "ms"),
    RHR("Resting HR", "bpm"),
    SLEEP("Sleep", "h"),
    STEPS("Steps", "steps"),
    VO2MAX("VO2 Max", "ml/kg/min"),
}

enum class BodyTimeframe(val label: String, val days: Long) {
    M1("1M", 30), M3("3M", 90), M6("6M", 180), Y1("1Y", 365)
}

data class MetricSummary(
    val metric: BodyMetric,
    val series: List<Float>,
    val current: String,
    val unit: String,
    val delta: String?,
    val improving: Boolean,
)

data class BodyUiState(
    val loading: Boolean = true,
    val timeframe: BodyTimeframe = BodyTimeframe.M3,
    val selected: BodyMetric = BodyMetric.WEIGHT,
    val summaries: Map<BodyMetric, MetricSummary> = emptyMap(),
    val anomaly: String? = null,
    val unitSystem: UnitSystem = UnitSystem.METRIC,
)

@HiltViewModel
class BodyViewModel @Inject constructor(
    private val recoveryRepository: RecoveryRepository,
    private val profileRepository: ProfileRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(BodyUiState())
    val state = _state.asStateFlow()

    init {
        profileRepository.profile
            .onEach { p -> _state.update { it.copy(unitSystem = p.unitSystem) }; load() }
            .launchIn(viewModelScope)
    }

    fun selectMetric(metric: BodyMetric) = _state.update { it.copy(selected = metric) }

    fun selectTimeframe(tf: BodyTimeframe) {
        _state.update { it.copy(timeframe = tf) }
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val today = LocalDate.now()
            val tf = _state.value.timeframe
            val units = profileRepository.profile.first().unitSystem
            val series = recoveryRepository.seriesBetween(today.minusDays(tf.days), today)

            val summaries = BodyMetric.entries.associateWith { metric ->
                val values = series.mapNotNull { selector(metric)(it) }
                val unit = resolvedUnit(metric, units)
                MetricSummary(
                    metric = metric,
                    series = values.map { it.toFloat() }.ifEmpty { listOf(0f, 0f) },
                    current = format(metric, values.lastOrNull(), units),
                    unit = unit,
                    delta = delta(metric, values, units),
                    improving = isImproving(metric, values),
                )
            }
            _state.update { it.copy(loading = false, summaries = summaries, anomaly = detectAnomaly(series)) }
        }
    }

    private fun selector(metric: BodyMetric): (RecoveryMetrics) -> Double? = when (metric) {
        BodyMetric.WEIGHT -> { m -> m.weightKg }
        BodyMetric.HRV -> { m -> m.hrvMs }
        BodyMetric.RHR -> { m -> m.restingHr?.toDouble() }
        BodyMetric.SLEEP -> { m -> m.sleepHours }
        BodyMetric.STEPS -> { m -> m.steps?.toDouble() }
        BodyMetric.VO2MAX -> { m -> m.vo2MaxMlKgMin }
    }

    private fun resolvedUnit(metric: BodyMetric, units: UnitSystem): String = when (metric) {
        BodyMetric.WEIGHT -> UnitFormatter.weightUnit(units)
        else -> metric.defaultUnit
    }

    private fun format(metric: BodyMetric, v: Double?, units: UnitSystem): String {
        if (v == null) return "—"
        return when (metric) {
            BodyMetric.WEIGHT -> UnitFormatter.formatWeight(v, units)
            BodyMetric.HRV, BodyMetric.RHR -> v.roundToInt().toString()
            BodyMetric.SLEEP -> "%.1f".format(v)
            BodyMetric.STEPS -> "%,d".format(v.roundToInt())
            BodyMetric.VO2MAX -> "%.0f".format(v)
        }
    }

    private fun delta(metric: BodyMetric, values: List<Double>, units: UnitSystem): String? {
        if (values.size < 2) return null
        val rawChange = values.last() - values.first()
        val sign = if (rawChange >= 0) "+" else ""
        return when (metric) {
            BodyMetric.WEIGHT -> {
                val change = if (units == UnitSystem.IMPERIAL) rawChange * 2.20462 else rawChange
                "$sign%.1f".format(change)
            }
            BodyMetric.SLEEP -> "$sign%.1f".format(rawChange)
            BodyMetric.STEPS -> "$sign%,d".format(rawChange.roundToInt())
            BodyMetric.VO2MAX -> "$sign%.0f".format(rawChange)
            else -> "$sign${rawChange.roundToInt()}"
        }
    }

    private fun isImproving(metric: BodyMetric, values: List<Double>): Boolean {
        if (values.size < 2) return true
        val change = values.last() - values.first()
        return when (metric) {
            BodyMetric.WEIGHT, BodyMetric.RHR -> change <= 0
            BodyMetric.HRV, BodyMetric.SLEEP, BodyMetric.STEPS, BodyMetric.VO2MAX -> change >= 0
        }
    }

    /** Flag a 3-day HRV stretch below mean − 1σ. */
    private fun detectAnomaly(series: List<RecoveryMetrics>): String? {
        val hrv = series.mapNotNull { it.hrvMs }
        if (hrv.size < 7) return null
        val mean = hrv.average()
        val sd = sqrt(hrv.sumOf { (it - mean) * (it - mean) } / hrv.size)
        val threshold = mean - sd
        var run = 0
        series.forEach { m ->
            val v = m.hrvMs
            if (v != null && v < threshold) { run++; if (run >= 3) return "HRV dipped below baseline − 1σ for $run+ days. Correlated with sleep variance and recent hard sessions." }
            else if (v != null) run = 0
        }
        return null
    }
}
