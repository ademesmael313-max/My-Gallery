package com.mygallery.data.local

import androidx.room.TypeConverter
import com.mygallery.domain.DownloadState
import com.mygallery.domain.MediaKind

class MediaTypeConverters {
    @TypeConverter
    fun mediaKindFromString(value: String): MediaKind = MediaKind.valueOf(value)

    @TypeConverter
    fun mediaKindToString(value: MediaKind): String = value.name

    @TypeConverter
    fun downloadStateFromString(value: String): DownloadState = DownloadState.valueOf(value)

    @TypeConverter
    fun downloadStateToString(value: DownloadState): String = value.name
}
