package app.myrss

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

const val WarmLightBackground = "#FFF8F1"
const val WarmDarkBackground = "#1F1712"

fun warmColorScheme(dark: Boolean) = if(dark) darkColorScheme(
    primary=Color(0xFFF3B18B),onPrimary=Color(0xFF4D260F),
    primaryContainer=Color(0xFF6E3A1F),onPrimaryContainer=Color(0xFFFFDBC7),
    secondary=Color(0xFFE5BFA5),onSecondary=Color(0xFF422B1C),
    secondaryContainer=Color(0xFF5B4030),onSecondaryContainer=Color(0xFFFFDBC7),
    tertiary=Color(0xFFD4C580),onTertiary=Color(0xFF393007),
    tertiaryContainer=Color(0xFF51471B),onTertiaryContainer=Color(0xFFF1E3A0),
    background=Color(0xFF1F1712),onBackground=Color(0xFFF1DFD1),
    surface=Color(0xFF1F1712),onSurface=Color(0xFFF1DFD1),
    surfaceVariant=Color(0xFF514339),onSurfaceVariant=Color(0xFFD9C3B3),
    surfaceContainerLowest=Color(0xFF19110D),surfaceContainerLow=Color(0xFF271E18),
    surfaceContainer=Color(0xFF2D231D),surfaceContainerHigh=Color(0xFF382D26),surfaceContainerHighest=Color(0xFF44372E),
    outline=Color(0xFFA68E7C),outlineVariant=Color(0xFF514339),
    inverseSurface=Color(0xFFF1DFD1),inverseOnSurface=Color(0xFF382D26),inversePrimary=Color(0xFF8B4A2B),
) else lightColorScheme(
    primary=Color(0xFF8B4A2B),onPrimary=Color.White,
    primaryContainer=Color(0xFFFFDBCC),onPrimaryContainer=Color(0xFF351000),
    secondary=Color(0xFF7B5A46),onSecondary=Color.White,
    secondaryContainer=Color(0xFFF4DFD0),onSecondaryContainer=Color(0xFF2C170A),
    tertiary=Color(0xFF6C622E),onTertiary=Color.White,
    tertiaryContainer=Color(0xFFF5E7AB),onTertiaryContainer=Color(0xFF231B00),
    background=Color(0xFFFFF8F1),onBackground=Color(0xFF2F241E),
    surface=Color(0xFFFFF8F1),onSurface=Color(0xFF2F241E),
    surfaceVariant=Color(0xFFEEE1D6),onSurfaceVariant=Color(0xFF5B493E),
    surfaceContainerLowest=Color.White,surfaceContainerLow=Color(0xFFFFF2E7),
    surfaceContainer=Color(0xFFF8EBDD),surfaceContainerHigh=Color(0xFFF0E1D2),surfaceContainerHighest=Color(0xFFEBDCCF),
    outline=Color(0xFF927D70),outlineVariant=Color(0xFFDCCABD),
    inverseSurface=Color(0xFF3B2F27),inverseOnSurface=Color(0xFFFFF0E3),inversePrimary=Color(0xFFFFB68F),
)
