package com.davidjes.train.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.davidjes.train.domain.model.WorkoutBlock
import com.davidjes.train.domain.model.WorkoutStep
import com.davidjes.train.domain.model.WorkoutStructure
import com.davidjes.train.ui.theme.MonoNumber
import com.davidjes.train.ui.theme.Spacing
import com.davidjes.train.ui.theme.trainColors

/**
 * Segmented bar of a [WorkoutStructure]: each step is a slice weighted by its
 * duration and coloured by its target zone. Replaces the old fixed-width
 * "zone structure" placeholder with the real, generated breakdown.
 */
@Composable
fun WorkoutStructureBar(
    structure: WorkoutStructure,
    modifier: Modifier = Modifier,
    barHeight: Dp = 26.dp,
) {
    val zones = MaterialTheme.trainColors.zones
    val steps = structure.flatten()
    val total = steps.sumOf { it.durationSec }.coerceAtLeast(1)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeight)
            .clip(RoundedCornerShape(6.dp)),
        horizontalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        steps.forEach { s ->
            val w = (s.durationSec.toFloat() / total).coerceAtLeast(0.004f)
            Box(
                Modifier
                    .weight(w)
                    .fillMaxHeight()
                    .background(zones.getOrElse(s.target.zoneLow - 1) { zones.last() }),
            )
        }
    }
}

/**
 * Full block-by-block breakdown: each block (with its ×repeat) and the steps
 * inside it, showing intensity, duration, target zone + HR band, and the cue.
 */
@Composable
fun WorkoutStructureDetail(
    structure: WorkoutStructure,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        structure.blocks.forEach { block ->
            BlockView(block)
        }
    }
}

@Composable
private fun BlockView(block: WorkoutBlock) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                buildString {
                    if (block.repeat > 1) append("${block.repeat}× ")
                    append(block.name)
                },
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                durationLabel(block.durationSec),
                style = MonoNumber,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        block.steps.forEach { StepRow(it) }
    }
}

@Composable
private fun StepRow(step: WorkoutStep) {
    val zones = MaterialTheme.trainColors.zones
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = Spacing.sm),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Box(
            Modifier
                .padding(top = 5.dp)
                .size(8.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(zones.getOrElse(step.target.zoneLow - 1) { zones.last() }),
        )
        Column(Modifier.weight(1f)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(step.label, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${durationLabel(step.durationSec)} · ${step.target.zoneLabel}",
                    style = MonoNumber,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                buildString {
                    append(step.target.hrLabel)
                    step.cue?.let { append(" — "); append(it) }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun durationLabel(seconds: Int): String {
    val m = seconds / 60
    val s = seconds % 60
    return when {
        m >= 60 -> "${m / 60}h${(m % 60).toString().padStart(2, '0')}"
        m > 0 && s == 0 -> "${m}m"
        m > 0 -> "${m}m${s.toString().padStart(2, '0')}"
        else -> "${s}s"
    }
}
