@file:OptIn(ExperimentalMaterial3Api::class)

package com.mygallery.feature.ui.library

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mygallery.core.domain.RecentSearch
import com.mygallery.core.domain.SearchFilter
import com.mygallery.core.domain.SearchRequest
import com.mygallery.core.domain.SearchSuggestion

@Composable
internal fun SearchFilterChips(
    selected: SearchFilter,
    onSelect: (SearchFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SearchFilter.entries.forEach { filter ->
            FilterChip(
                selected = selected == filter,
                onClick = { onSelect(filter) },
                label = { Text(filter.label) },
            )
        }
    }
}

@Composable
internal fun RecentSearchPanel(
    recentSearches: List<RecentSearch>,
    suggestions: List<SearchSuggestion>,
    onSearch: (SearchRequest) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier.fillMaxSize()) {
        item {
            Text(
                "Recent searches",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
            )
        }
        if (recentSearches.isEmpty()) {
            item { Text("No recent searches yet.", style = MaterialTheme.typography.bodySmall) }
        } else {
            items(recentSearches, key = { it.id }) { recent ->
                val label = searchRequestLabel(recent.request)
                val display = if (label == recent.request.filter.label) {
                    label
                } else {
                    "$label · ${recent.request.filter.label}"
                }
                TextButton(
                    onClick = { onSearch(recent.request) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(display, maxLines = 1)
                }
            }
        }
        item {
            Text(
                "Suggested categories",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
            )
        }
        if (suggestions.isEmpty()) {
            item {
                Text(
                    "Index a photo on-device to get label and OCR suggestions.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(
                        suggestions,
                        key = { "${it.request.filter.id}:${it.request.query}" },
                    ) { suggestion ->
                        FilterChip(
                            selected = false,
                            onClick = { onSearch(suggestion.request) },
                            label = { Text(suggestion.label) },
                        )
                    }
                }
            }
        }
    }
}

internal fun searchRequestLabel(request: SearchRequest): String {
    val criteria = buildList {
        if (request.query.isNotBlank()) add(request.query)
        if (request.date.isNotBlank()) add(request.date)
        if (request.month.isNotBlank()) add(request.month)
    }
    return if (criteria.isEmpty()) request.filter.label else criteria.joinToString(" · ")
}
