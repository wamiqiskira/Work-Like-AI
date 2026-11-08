package org.hyperstarit.keepitapp.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.hyperstarit.keepitapp.R

@OptIn(ExperimentalTextApi::class)
private fun family(resource: Int) = FontFamily(
    Font(resource, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(resource, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(resource, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(resource, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

val BodyFont = family(R.font.manrope)
val HeadingFont = family(R.font.sora)
private fun body(size: Int, height: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = BodyFont, fontSize = size.sp, lineHeight = height.sp, fontWeight = weight,
)
private fun heading(size: Int, height: Int) = TextStyle(
    fontFamily = HeadingFont, fontSize = size.sp, lineHeight = height.sp,
    fontWeight = FontWeight.SemiBold, letterSpacing = (-0.6).sp,
)

/** Bundled OFL fonts work offline and scale with Android accessibility settings. */
val Typography = Typography(
    displayLarge = heading(48, 56), displayMedium = heading(40, 48), displaySmall = heading(34, 42),
    headlineLarge = heading(30, 38), headlineMedium = heading(26, 34), headlineSmall = heading(23, 31),
    titleLarge = heading(20, 28), titleMedium = body(16, 24, FontWeight.SemiBold), titleSmall = body(14, 21, FontWeight.SemiBold),
    bodyLarge = body(16, 25), bodyMedium = body(14, 22), bodySmall = body(12, 19),
    labelLarge = body(14, 20, FontWeight.SemiBold), labelMedium = body(12, 18, FontWeight.SemiBold), labelSmall = body(11, 16, FontWeight.SemiBold),
)
