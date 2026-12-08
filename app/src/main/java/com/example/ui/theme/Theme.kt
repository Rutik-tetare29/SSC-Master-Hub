package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val DarkColorScheme = darkColorScheme(
  primary = HubDarkPrimary,
  onPrimary = HubDarkOnPrimary,
  primaryContainer = HubDarkMintContainer,
  onPrimaryContainer = HubDarkOnMintContainer,
  secondary = HubDarkSecondary,
  onSecondary = HubDarkOnPrimary,
  tertiary = HubDarkAmberAccent,
  background = HubDarkBackground,
  onBackground = HubDarkText,
  surface = HubDarkSurface,
  onSurface = HubDarkText,
  surfaceVariant = HubDarkSurfaceVariant,
  onSurfaceVariant = HubDarkMuted,
  outline = HubDarkBorder,
  error = HubDarkError,
)

private val LightColorScheme = lightColorScheme(
  primary = HubForestPrimary,
  onPrimary = HubOnPrimary,
  primaryContainer = HubMintContainer,
  onPrimaryContainer = HubOnMintContainer,
  secondary = HubSageSecondary,
  onSecondary = HubOnPrimary,
  tertiary = HubAmberAccent,
  background = HubLightBackground,
  onBackground = HubLightText,
  surface = HubLightSurface,
  onSurface = HubLightText,
  surfaceVariant = HubLightSurfaceVariant,
  onSurfaceVariant = HubLightMuted,
  outline = HubLightBorder,
  error = HubLightError,
)

@Composable
fun MyApplicationTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  content: @Composable () -> Unit,
) {
  val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
  MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}
