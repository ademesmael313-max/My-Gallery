package com.mygallery.core.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

val ExtraSmallShape = RoundedCornerShape(4.dp)
val SmallShape = RoundedCornerShape(8.dp)
val MediumShape = RoundedCornerShape(16.dp)
val LargeShape = RoundedCornerShape(24.dp)
val ExtraLargeShape = RoundedCornerShape(32.dp)

val GalleryShapes: Shapes = Shapes(
    extraSmall = ExtraSmallShape,
    small = SmallShape,
    medium = MediumShape,
    large = LargeShape,
    extraLarge = ExtraLargeShape,
)
