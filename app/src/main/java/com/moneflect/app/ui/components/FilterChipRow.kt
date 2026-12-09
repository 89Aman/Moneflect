package com.moneflect.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneflect.app.ui.theme.MoneflectThemeTokens

data class FilterChipOption<T>(
    val value: T,
    val label: String,
)

@Composable
fun <T> FilterChipRow(
    options: List<FilterChipOption<T>>,
    selectedValue: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 0.dp),
) {
    val colorScheme = MaterialTheme.colorScheme
    val extended = MoneflectThemeTokens.extendedColors

    LazyRow(
        modifier = modifier,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(options, key = { index, option -> "${index}_${option.label}" }) { _, option ->
            val selected = option.value == selectedValue
            FilterChip(
                selected = selected,
                onClick = { onSelect(option.value) },
                label = {
                    Text(
                        text = option.label,
                        style = MaterialTheme.typography.labelLarge,
                    )
                },
                shape = RoundedCornerShape(999.dp),
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = colorScheme.surface,
                    labelColor = extended.mutedText,
                    selectedContainerColor = colorScheme.primary,
                    selectedLabelColor = colorScheme.onPrimary,
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = selected,
                    borderColor = extended.divider,
                    selectedBorderColor = colorScheme.primary,
                ),
            )
        }
    }
}
