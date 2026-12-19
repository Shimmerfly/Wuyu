package dev.ujhhgtg.wekit.ui.utils.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val wuyuShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun WuyuTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val seed = SeedResolver.customSeed(LocalContext.current, darkTheme)
    MaterialTheme(
        colorScheme = SeedResolver.materialScheme(seed, darkTheme),
        shapes = wuyuShapes,
        content = content,
    )
}
