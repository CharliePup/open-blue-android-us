package io.github.alamo3.openblue.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val LIFT = Color(0xFF3DDC84)
private val NEVER = Color(0xFFFF6B6B)

private val STEPS = listOf(
    "Park on flat, hard ground. Shift to P, set the parking brake and turn the car off (not Utility mode).",
    "Chock the wheel diagonally opposite the corner you're lifting.",
    "Loosen the lug nuts a little while the wheel is still on the ground.",
    "Find the two notches in the sill seam. Put a slotted rubber pad between them so the jack doesn't crush the seam.",
    "Use a floor jack rated for at least 2 tons and lift slowly, watching that nothing touches the battery cover.",
    "Put a jack stand under solid structure before any part of you goes under the car. Never rely on the jack.",
    "Refit, lower, then tighten the lug nuts in a star pattern to 79–94 lb·ft.",
)

/** Top view of the car showing the four lift points and the battery that must never carry weight. */
@Composable
private fun LiftDiagram() {
    val measure = rememberTextMeasurer()
    val outline = MaterialTheme.colorScheme.onSurfaceVariant
    val body = MaterialTheme.colorScheme.surfaceContainer
    val text = MaterialTheme.colorScheme.onSurface
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(0.8f).semantics {
            contentDescription = "Lift points are on both sills, just behind the front wheels and just ahead of the rear wheels. " +
                "Never lift on the battery between them."
        },
    ) {
        val w = size.width
        val h = size.height
        fun box(x: Float, y: Float, bw: Float, bh: Float, color: Color, r: Float = 0.03f, stroke: Boolean = false) {
            val at = Offset(x * w, y * h)
            val s = Size(bw * w, bh * h)
            val c = CornerRadius(r * w)
            if (stroke) drawRoundRect(color, at, s, c, style = Stroke(2.dp.toPx())) else drawRoundRect(color, at, s, c)
        }
        fun label(t: String, x: Float, y: Float, width: Float, color: Color, bold: Boolean = false) {
            val l = measure.measure(
                t,
                TextStyle(color = color, fontSize = 13.sp, textAlign = TextAlign.Center, fontWeight = if (bold) FontWeight.Bold else null),
                constraints = Constraints.fixedWidth((width * w).toInt()),
            )
            drawText(l, topLeft = Offset(x * w, y * h - l.size.height / 2f))
        }
        label("FRONT", 0.3f, 0.03f, 0.4f, text, bold = true)
        box(0.24f, 0.07f, 0.52f, 0.88f, body, r = 0.12f)
        box(0.24f, 0.07f, 0.52f, 0.88f, outline, r = 0.12f, stroke = true)
        for (x in listOf(0.17f, 0.74f)) for (y in listOf(0.15f, 0.71f)) box(x, y, 0.09f, 0.16f, outline)
        box(0.33f, 0.32f, 0.34f, 0.38f, NEVER.copy(alpha = 0.25f))
        box(0.33f, 0.32f, 0.34f, 0.38f, NEVER, stroke = true)
        label("Battery\nNEVER lift here", 0.33f, 0.51f, 0.34f, text, bold = true)
        for (x in listOf(0.245f, 0.705f)) for (y in listOf(0.325f, 0.615f)) box(x, y, 0.05f, 0.08f, LIFT, r = 0.012f)
        for (y in listOf(0.365f, 0.655f)) {
            label("Lift\nhere", 0.0f, y, 0.2f, LIFT, bold = true)
            label("Lift\nhere", 0.8f, y, 0.2f, LIFT, bold = true)
        }
    }
}

@Composable
fun JackingScreen(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Jacking up the car", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(
                "Your owner's manual has no jacking instructions, and the car has no spare or jack. This diagram and these steps " +
                    "are ours, from general and owner-reported practice. If in doubt, have a tire shop do it.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LiftDiagram()
            STEPS.forEachIndexed { i, s ->
                Text("${i + 1}. $s", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 4.dp))
            }
            Text(
                "On a two-post lift, use the same four points and don't run the car or hold any wheel still (the manual warns this can damage AWD).",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}
