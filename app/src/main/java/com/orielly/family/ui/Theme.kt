package com.orielly.family.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.orielly.family.data.Family

val PersonBlue = Color(0xFF2F6FDF)
val PersonCoral = Color(0xFFE4572E)
val PersonGreen = Color(0xFF13877A)
val PersonGold = Color(0xFFC98A0B)
val BothColor = Color(0xFF7A4FD0)
private val palette = listOf(PersonBlue, PersonCoral, PersonGreen, PersonGold)

private val Light = lightColorScheme(
    primary = PersonBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6FB),
    onPrimaryContainer = Color(0xFF0D2A66),
    secondary = PersonCoral,
    background = Color(0xFFFBF8F6),
    surface = Color(0xFFFBF8F6),
    surfaceVariant = Color(0xFFEFEAE6),
    onSurfaceVariant = Color(0xFF4D4744),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8DB0F5),
    onPrimary = Color(0xFF0D2A66),
    primaryContainer = Color(0xFF1F3E80),
    onPrimaryContainer = Color(0xFFDCE6FB),
    secondary = Color(0xFFFF9B7C),
    background = Color(0xFF15161A),
    surface = Color(0xFF15161A),
    surfaceVariant = Color(0xFF2A2B30),
    onSurfaceVariant = Color(0xFFC9C4C0),
)

@Composable
fun FamilyTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}

/** Who's who, with a stable colour per person (same on both phones). */
class People(val family: Family?, val me: String) {
    val ids: List<String> = family?.members?.ifEmpty { null } ?: listOf(me)
    val partner: String? = ids.firstOrNull { it != me }

    fun name(uid: String?): String {
        if (uid == "both") return "Both of us"
        val n = family?.names?.get(uid)
        if (!n.isNullOrBlank()) return n
        return if (uid == me) "Me" else "Partner"
    }

    fun color(uid: String?): Color {
        if (uid == "both") return BothColor
        val i = ids.indexOf(uid)
        return palette[(if (i < 0) 0 else i) % palette.size]
    }
}
