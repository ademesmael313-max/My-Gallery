package com.mygallery.core.domain

/** Field restrictions applied to the local Room search query. */
enum class SearchFilter(val id: String, val label: String) {
    ALL("all", "All"),
    CAPTION("caption", "Captions"),
    FILE_NAME("file", "File names"),
    LABELS("labels", "Labels"),
    OCR("ocr", "OCR text"),
    FAVORITES("favorites", "Favorites");

    companion object {
        fun fromId(id: String): SearchFilter = entries.firstOrNull { it.id == id } ?: ALL
    }
}

data class SearchRequest(
    val query: String = "",
    val date: String = "",
    val month: String = "",
    val filter: SearchFilter = SearchFilter.ALL,
) {
    fun normalized(): SearchRequest = copy(
        query = query.trim(),
        date = date.trim(),
        month = month.trim(),
    )
}

data class RecentSearch(
    val id: Long,
    val request: SearchRequest,
    val createdAt: Long,
)

data class SearchSuggestion(
    val label: String,
    val request: SearchRequest,
)

/**
 * Builds useful category shortcuts from visible, already indexed photos. Labels and OCR words are
 * ranked by frequency; the standard field filters remain available even before ML indexing ends.
 */
fun suggestedSearches(items: List<MediaItem>, limit: Int = 6): List<SearchSuggestion> {
    require(limit >= 0)
    val visible = items.filter {
        !it.isLocked && it.trashedAt == 0L && it.kind == MediaKind.PHOTO
    }
    if (limit == 0 || visible.isEmpty()) return emptyList()

    val labelCounts = mutableMapOf<String, Int>()
    val ocrCounts = mutableMapOf<String, Int>()
    val confidenceSuffix = Regex("\\s+\\d+(?:[.,]\\d+)?$")
    val words = Regex("[\\p{L}\\p{N}_]+")
    val stopWords = setOf("the", "and", "with", "from", "this", "that", "photo", "image")

    val indexed = visible.filter { it.smartLabels.isNotEmpty() || it.smartText.isNotEmpty() }
    for (item in indexed) {
        item.smartLabels.forEach { rawLabel ->
            val label = rawLabel.replace(confidenceSuffix, "").trim().lowercase()
            if (label.isNotBlank()) labelCounts[label] = (labelCounts[label] ?: 0) + 1
        }
        words.findAll(item.smartText).forEach { match ->
            val word = match.value.lowercase()
            if (word.length >= 3 && word.any { it.isLetter() } && word !in stopWords) {
                ocrCounts[word] = (ocrCounts[word] ?: 0) + 1
            }
        }
    }

    val labels = labelCounts.entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .take(2)
        .map { it.key to SearchFilter.LABELS }
    val ocr = ocrCounts.entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .take(2)
        .map { it.key to SearchFilter.OCR }
    // Alternate label and OCR candidates so a busy label list cannot hide text categories.
    val rankedCandidates = mutableListOf<Pair<String, SearchFilter>>()
    for (index in 0 until maxOf(labels.size, ocr.size)) {
        labels.getOrNull(index)?.let { rankedCandidates.add(it) }
        ocr.getOrNull(index)?.let { rankedCandidates.add(it) }
    }

    val result = mutableListOf<SearchSuggestion>()
    val seen = mutableSetOf<String>()
    fun add(label: String, request: SearchRequest) {
        val key = if (request.query.isBlank()) request.filter.id else request.query.lowercase()
        if (key in seen || result.size >= limit) return
        seen += key
        result += SearchSuggestion(label, request)
    }

    rankedCandidates.take((limit - 3).coerceAtLeast(0)).forEach { (query, filter) ->
        add(query.replaceFirstChar { it.titlecase() }, SearchRequest(query = query, filter = filter))
    }
    add("Captions", SearchRequest(filter = SearchFilter.CAPTION))
    add("File names", SearchRequest(filter = SearchFilter.FILE_NAME))
    add("Favorites", SearchRequest(filter = SearchFilter.FAVORITES))
    return result
}
