package com.davidjes.train.ui.util

import androidx.compose.runtime.compositionLocalOf
import com.davidjes.train.domain.model.UnitSystem

val LocalUnitSystem = compositionLocalOf { UnitSystem.METRIC }
