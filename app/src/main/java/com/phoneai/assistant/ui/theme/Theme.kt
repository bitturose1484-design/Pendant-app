package com.phoneai.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Blue = Color(0xFF1565C0)
private val OnBlue = Color(0xFFFFFFFF)
private val Surface = Color(0xFFF7F9FC)
private val OnSurface = Color(0xFF102027)

private val scheme = lightColorScheme(
    primary = Blue,
    onPrimary = OnBlue,
    secondary = Color(0xFF0D47A1),
    background = Surface,
    surface = Color.White,
    onBackground = OnSurface,
    onSurface = OnSurface,
)

@Composable
fun PhoneAiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
