package com.mygallery.feature.ui.discovery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mygallery.core.domain.YearRiverBucket
import com.mygallery.core.domain.yearRiverThickness
import com.mygallery.feature.R
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A zoomed-out, lazy timeline. Segment thickness is sqrt-scaled photo volume. */
@Composable
fun YearRiver(
    buckets: List<YearRiverBucket>,
    onSelect: (YearRiverBucket) -> Unit,
    modifier: Modifier = Modifier,
) {
    val maxCount = buckets.maxOfOrNull { it.count } ?: 0
    LazyRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(buckets, key = { it.yearMonth.toString() }) { bucket ->
            val thickness = yearRiverThickness(bucket.count, maxCount)
            val monthLabel = DateTimeFormatter.ofPattern("MMM", Locale.getDefault())
                .format(bucket.yearMonth)
            val description = stringResource(
                R.string.year_river_month_description,
                bucket.yearMonth.toString(),
                bucket.count,
            )
            Column(
                modifier = Modifier
                    .width(64.dp)
                    .clickable { onSelect(bucket) }
                    .semantics {
                        contentDescription = description
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .height(96.dp)
                        .padding(bottom = 4.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Box(
                        modifier = Modifier
                            .width(8.dp + 32.dp * thickness)
                            .height(88.dp)
                            .background(
                                MaterialTheme.colorScheme.primary,
                                RoundedCornerShape(12.dp),
                            ),
                    )
                }
                Text(
                    text = monthLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = bucket.yearMonth.year.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = bucket.count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
