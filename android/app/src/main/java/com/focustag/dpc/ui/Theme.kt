package com.focustag.dpc.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Teal = Color(0xFF0F766E)
val Amber = Color(0xFFB45309)
val Danger = Color(0xFFB91C1C)
val Ok = Color(0xFF15803D)
val Muted = Color(0xFF64748B)

@Composable
fun FocusTagTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Teal,
            secondary = Color(0xFF334155),
            background = Color(0xFFF8FAFC),
            surface = Color.White,
        ),
        content = content,
    )
}
