package io.github.alamo3.openblue.ui

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** A wheel: thick tire, rim and five spokes. */
val TireIcon: ImageVector by lazy {
    val ink = SolidColor(Color.Black)
    fun circle(r: Float) = addPathNodes("M12,${12 - r}a$r,$r 0 1,1 0,${2 * r}a$r,$r 0 1,1 0,${-2 * r}z")
    ImageVector.Builder("Tire", 24.dp, 24.dp, 24f, 24f)
        .addPath(circle(9f), stroke = ink, strokeLineWidth = 3.4f)
        .addPath(circle(4.6f), stroke = ink, strokeLineWidth = 1.4f)
        .addPath(addPathNodes("M12,12L12,7.4M12,12L16.4,10.6M12,12L14.7,15.7M12,12L9.3,15.7M12,12L7.6,10.6"), stroke = ink, strokeLineWidth = 1.4f, strokeLineCap = StrokeCap.Round)
        .addPath(circle(1.4f), fill = ink)
        .build()
}
