package com.davidjes.train.ui.util

import com.davidjes.train.domain.model.UnitSystem
import kotlin.math.roundToInt

object UnitFormatter {
    fun distanceUnit(units: UnitSystem): String = if (units == UnitSystem.IMPERIAL) "mi" else "km"
    fun weightUnit(units: UnitSystem): String = if (units == UnitSystem.IMPERIAL) "lbs" else "kg"
    fun paceUnit(units: UnitSystem): String = if (units == UnitSystem.IMPERIAL) "min/mi" else "min/km"

    fun formatDistance(meters: Double, units: UnitSystem): String =
        if (units == UnitSystem.IMPERIAL) "%.1f".format(meters / 1609.344)
        else "%.1f".format(meters / 1000.0)

    fun formatWeight(kg: Double, units: UnitSystem): String =
        if (units == UnitSystem.IMPERIAL) "%.1f".format(kg * 2.20462)
        else "%.1f".format(kg)

    /** Seconds per unit (km or mi) → "m:ss" pace string. */
    fun formatPace(mps: Double, units: UnitSystem): String {
        if (mps <= 0) return "—"
        val meterPerUnit = if (units == UnitSystem.IMPERIAL) 1609.344 else 1000.0
        val totalSec = (meterPerUnit / mps).roundToInt()
        return "%d:%02d".format(totalSec / 60, totalSec % 60)
    }
}
