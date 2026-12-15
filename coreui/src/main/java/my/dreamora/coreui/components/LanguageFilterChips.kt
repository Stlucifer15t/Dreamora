package my.dreamora.coreui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import my.dreamora.coreui.theme.DreamoraRadius
import my.dreamora.coreui.theme.DreamoraSpacing
import my.dreamora.strings.R

data class ChipOption(
    val id: String,
    val label: String,
    val count: Int = 0,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LanguageFilterChips(
    selected: Set<String>,
    all: List<ChipOption>,
    onToggle: (String) -> Unit,
    onClearAll: () -> Unit,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!visible) return

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DreamoraSpacing.screenH, vertical = DreamoraSpacing.xs),
        shape = DreamoraRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
    ) {
        FlowRow(
            modifier = Modifier.padding(DreamoraSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.sm),
        ) {
            val allSelected = selected.isEmpty()

            DreamoraFilterChip(
                label = stringResource(R.string.filter_all),
                selected = allSelected,
                onClick = onClearAll,
            )

            all.forEach { option ->
                DreamoraFilterChip(
                    label = option.label,
                    selected = option.id in selected,
                    onClick = { onToggle(option.id) },
                )
            }
        }
    }
}