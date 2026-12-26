package ai.valen.openskydive.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object SkydiveColors {
    val BgCanvas = Color(0xFFF4F6FA)
    val SurfaceCard = Color(0xFFFFFFFF)
    val SurfaceSubtle = Color(0xFFEEF2F7)
    val BorderHairline = Color(0xFFDFE4EB)
    val InkPrimary = Color(0xFF172234)
    val InkSecondary = Color(0xFF52637A)
    val InkMuted = Color(0xFF7B899E)
    val AccentCobalt = Color(0xFF205DE8)
    val AccentCobaltSoft = Color(0xFFEBF2FF)
    val StatusOk = Color(0xFF15803D)
    val StatusOkSoft = Color(0xFFDCFCE7)
    val StatusWarn = Color(0xFFB45309)
    val StatusWarnSoft = Color(0xFFFEF3C7)
    val StatusDanger = Color(0xFFDC2626)
    val StatusDangerSoft = Color(0xFFFEE2E2)
}

private val LightPalette = lightColorScheme(
    primary = SkydiveColors.AccentCobalt,
    onPrimary = Color.White,
    secondary = SkydiveColors.InkSecondary,
    onSecondary = Color.White,
    background = SkydiveColors.BgCanvas,
    onBackground = SkydiveColors.InkPrimary,
    surface = SkydiveColors.SurfaceCard,
    onSurface = SkydiveColors.InkPrimary,
    surfaceVariant = SkydiveColors.SurfaceSubtle,
    onSurfaceVariant = SkydiveColors.InkSecondary,
    outline = SkydiveColors.BorderHairline,
    error = SkydiveColors.StatusDanger,
    onError = Color.White
)

private val SkydiveTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun OpenSkydiveTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightPalette,
        typography = SkydiveTypography,
        content = content
    )
}
