package com.moneflect.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.moneflect.app.data.local.entity.BalanceConfidenceLevel
import com.moneflect.app.domain.model.BalanceConfidence
import com.moneflect.app.ui.theme.MoneflectThemeTokens

enum class BadgeTone {
    POSITIVE,
    INFO,
    WARNING,
    DANGER,
    NEUTRAL,
}

@Composable
fun ConfidenceBadge(
    confidence: BalanceConfidence,
    modifier: Modifier = Modifier,
) {
    val (label, tone) = when (confidence) {
        BalanceConfidence.CONFIRMED -> "Confirmed" to BadgeTone.POSITIVE
        BalanceConfidence.STATEMENT_BASED -> "From statement" to BadgeTone.INFO
        BalanceConfidence.ESTIMATED -> "Estimated" to BadgeTone.WARNING
    }
    StatusBadge(
        label = label,
        tone = tone,
        showDot = true,
        modifier = modifier,
    )
}

@Composable
fun ConfidenceBadge(
    confidenceCode: String,
    modifier: Modifier = Modifier,
) {
    val parsed = when (confidenceCode.uppercase()) {
        BalanceConfidenceLevel.CONFIRMED -> BalanceConfidence.CONFIRMED
        BalanceConfidenceLevel.STATEMENT_BASED -> BalanceConfidence.STATEMENT_BASED
        else -> BalanceConfidence.ESTIMATED
    }
    ConfidenceBadge(confidence = parsed, modifier = modifier)
}

@Composable
fun StatusBadge(
    label: String,
    tone: BadgeTone,
    modifier: Modifier = Modifier,
    showDot: Boolean = false,
) {
    val colorScheme = MaterialTheme.colorScheme
    val extended = MoneflectThemeTokens.extendedColors

    val (containerColor, contentColor, borderColor) = when (tone) {
        BadgeTone.POSITIVE -> Triple(
            colorScheme.primaryContainer.copy(alpha = 0.75f),
            colorScheme.onPrimaryContainer,
            colorScheme.primary.copy(alpha = 0.25f),
        )
        BadgeTone.INFO -> Triple(
            colorScheme.secondaryContainer.copy(alpha = 0.8f),
            colorScheme.onSecondaryContainer,
            colorScheme.secondary.copy(alpha = 0.35f),
        )
        BadgeTone.WARNING -> Triple(
            extended.warning.copy(alpha = 0.14f),
            extended.warning,
            extended.warning.copy(alpha = 0.3f),
        )
        BadgeTone.DANGER -> Triple(
            colorScheme.errorContainer.copy(alpha = 0.85f),
            colorScheme.onErrorContainer,
            colorScheme.error.copy(alpha = 0.3f),
        )
        BadgeTone.NEUTRAL -> Triple(
            colorScheme.surfaceVariant,
            extended.mutedText,
            extended.divider,
        )
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(containerColor)
            .border(width = 1.dp, color = borderColor, shape = RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (showDot) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(contentColor),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
        )
    }
}
