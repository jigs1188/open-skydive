package ai.valen.openskydive.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.valen.openskydive.ui.theme.SkydiveColors

private enum class PosterTheme(val label: String, val top: Color, val bottom: Color, val ink: Color) {
    SEA("Sky", Color(0xFFDBEAFE), Color(0xFF93C5FD), Color(0xFF0F172A)),
    DUSK("Dusk", Color(0xFFFDE68A), Color(0xFFFDBA74), Color(0xFF451A03)),
    FOREST("Forest", Color(0xFFD1FAE5), Color(0xFF6EE7B7), Color(0xFF064E3B))
}

@Composable
fun PracticeCanvasCard() {
    var theme by remember { mutableStateOf(PosterTheme.SEA) }
    var title by remember { mutableStateOf("Above it all") }
    var favorite by remember { mutableStateOf(false) }
    var command by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("Offline practice canvas: no API key or permissions needed.") }

    fun applyLocalCommand(raw: String) {
        val lower = raw.trim().lowercase()
        if (lower.isEmpty()) return
        val changes = mutableListOf<String>()
        when {
            "dusk" in lower || "sunset" in lower || "yellow" in lower -> {
                theme = PosterTheme.DUSK
                changes.add("palette -> Dusk")
            }
            "forest" in lower || "green" in lower -> {
                theme = PosterTheme.FOREST
                changes.add("palette -> Forest")
            }
            "sky" in lower || "sea" in lower || "blue" in lower -> {
                theme = PosterTheme.SEA
                changes.add("palette -> Sky")
            }
        }
        val titleMatch = Regex("title\\s+(?:to\\s+)?\"?([\\w\\s'-]{1,28})\"?", RegexOption.IGNORE_CASE).find(raw)
        if (titleMatch != null) {
            title = titleMatch.groupValues[1].trim()
            changes.add("title -> \"$title\"")
        }
        when {
            "unfavorite" in lower || "unstar" in lower -> {
                favorite = false
                changes.add("favorite -> off")
            }
            "favorite" in lower || "star" in lower -> {
                favorite = true
                changes.add("favorite -> on")
            }
            "reset" in lower -> {
                theme = PosterTheme.SEA
                title = "Above it all"
                favorite = false
                changes.add("reset poster")
            }
        }
        feedback = if (changes.isEmpty()) {
            "Try: \"Change to dusk, set title Alpine Dawn, and favorite\""
        } else {
            "Applied: ${changes.joinToString(" · ")}"
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SkydiveColors.SurfaceCard,
        border = BorderStroke(1.dp, SkydiveColors.BorderHairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Offline Practice Canvas", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Test local commands before enabling screen control.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SkydiveColors.InkSecondary
                    )
                }
                IconButton(onClick = { favorite = !favorite }) {
                    Icon(
                        imageVector = if (favorite) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                        contentDescription = "Favorite",
                        tint = if (favorite) SkydiveColors.StatusWarn else SkydiveColors.InkMuted
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Brush.verticalGradient(listOf(theme.top, theme.bottom)))
                    .border(1.dp, SkydiveColors.BorderHairline, RoundedCornerShape(12.dp))
                    .padding(16.dp)
            ) {
                Column(modifier = Modifier.align(Alignment.TopStart)) {
                    Text(
                        "THE ALPINE JOURNAL · N° 01",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = theme.ink.copy(alpha = 0.72f)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        title,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = theme.ink
                    )
                }
                Text(
                    if (favorite) "Saved" else "46°31′ N · 12°03′ E",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = theme.ink.copy(alpha = 0.8f),
                    modifier = Modifier.align(Alignment.BottomStart)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PosterTheme.entries.forEach { item ->
                    FilterChip(
                        selected = theme == item,
                        onClick = { theme = item },
                        label = { Text(item.label) }
                    )
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = {
                    theme = PosterTheme.SEA
                    title = "Above it all"
                    favorite = false
                    feedback = "Poster reset."
                }) {
                    Text("Reset")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = command,
                    onValueChange = { command = it },
                    placeholder = { Text("Try: Make it dusk and favorite") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        applyLocalCommand(command)
                        command = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SkydiveColors.AccentCobalt)
                ) {
                    Text("Run")
                }
            }

            Text(
                feedback,
                style = MaterialTheme.typography.labelMedium,
                color = SkydiveColors.InkSecondary
            )
        }
    }
}
