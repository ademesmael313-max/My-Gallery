package com.mygallery.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.mygallery.core.domain.RecentSearch
import com.mygallery.core.domain.SearchFilter
import com.mygallery.core.domain.SearchRequest

@Entity(
    tableName = "search_history",
    indices = [Index(value = ["created_at"])],
)
data class SearchHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(defaultValue = "''") val query: String = "",
    @ColumnInfo(defaultValue = "''") val date: String = "",
    @ColumnInfo(defaultValue = "''") val month: String = "",
    @ColumnInfo(defaultValue = "'all'") val category: String = SearchFilter.ALL.id,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
)

fun SearchHistoryEntity.toRecentSearch(): RecentSearch = RecentSearch(
    id = id,
    request = SearchRequest(
        query = query,
        date = date,
        month = month,
        filter = SearchFilter.fromId(category),
    ),
    createdAt = createdAt,
)

fun RecentSearch.toSearchHistoryEntity(): SearchHistoryEntity = SearchHistoryEntity(
    id = id,
    query = request.query,
    date = request.date,
    month = request.month,
    category = request.filter.id,
    createdAt = createdAt,
)
