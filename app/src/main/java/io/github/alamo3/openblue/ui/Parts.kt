package io.github.alamo3.openblue.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Sizes and part numbers for the things that get replaced on a 2026 IONIQ 5 Limited (20" wheels).
 * These are our additions, not part of Hyundai's manual. [from] says where each came from.
 */
data class Consumable(val title: String, val facts: List<String>, val from: String, val sections: List<String>)

private const val MANUAL = "Owner's manual"
private const val LISTINGS = "Parts listings; confirm with your VIN before buying"

object Parts {
    val all = listOf(
        Consumable("Cabin air filter", listOf("Hyundai 97133-XA000 (2025–2026)", "Some listings show the older 97133-N9100"), LISTINGS, listOf("Cabin Air Filter")),
        Consumable(
            "Windshield wipers",
            listOf("Driver 26 in · Hyundai 98350-S1000", "Passenger 18 in · Hyundai 98360-Q5000", "Rear: ask a dealer by VIN"),
            LISTINGS, listOf("Wiper Blades"),
        ),
        Consumable("12 V battery", listOf("AGM, 60 Ah, 550 CCA", "Size H5 / Group 47 (from a battery maker's listing)"), MANUAL, listOf("Battery (12 V)")),
        Consumable("Smart key battery", listOf("CR2450"), MANUAL, listOf("Accessing your vehicle")),
        Consumable(
            "Tires",
            listOf(
                "255/45R20 on 8.5J × 20 wheels", "36 psi front and rear (cold)", "Lug nuts 79–94 lb·ft",
                "Original tire per retailers: Michelin Primacy Tour A/S, 105V",
            ),
            MANUAL, listOf("Tires And Wheels"),
        ),
        Consumable("Brake fluid", listOf("DOT 4 LV (SAE J1704, FMVSS 116)"), MANUAL, listOf("Brake Fluid")),
        Consumable("Reducer fluid", listOf("HK ATF 65 SP4M-1", "Front 3.4 qt (AWD) · rear 3.6 qt"), MANUAL, listOf("Reducer Fluid")),
        Consumable(
            "Coolant",
            listOf(
                "Phosphate-based ethylene glycol for aluminum radiators, mixed with water",
                "Motor: 4.5 qt AWD, 4.2 qt RWD", "High-voltage battery: 12.0–12.8 qt",
            ),
            MANUAL, listOf("Coolant"),
        ),
        Consumable("A/C refrigerant", listOf("R-1234yf, 32 oz with heat pump, 25 oz without"), MANUAL, listOf("Air Conditioning System")),
        Consumable(
            "Light bulbs",
            listOf(
                "Interior lamps are all sealed LEDs: there is no bulb size to buy, a dealer replaces them",
                "Map, room, vanity, glove box, mood and cargo lamps",
                "Outside is LED too, except on lamp types that use bulbs: PY21W turn signals, P21W reverse (both 21 W)",
            ),
            MANUAL, listOf("Light Bulbs", "Interior Light Replacement", "Bulb Wattage"),
        ),
        Consumable(
            "Fuses",
            listOf(
                "Small fuses: Micro blade (Hyundai 18790-052xx), from parts listings",
                "Cabin panel (driver's side): 7.5 to 30 A. USB charger 15 A, washer 15 A, door locks 20 A, seat heaters and windows 25 A",
                "Motor compartment: horn 15 A, rear wiper 15 A, power outlets 20 A, front wiper 25 A. Larger cartridge and multi fuses too",
                "Spares and a puller are in the fuse panels. Check the panel cover label, and never fit a higher rating",
            ),
            "Owner's manual, except the fuse style", listOf("Fuses", "Fuse/Relay Panel Description"),
        ),
        Consumable("Brake pads and rotors", listOf("No number confirmed for 2026: order by VIN"), LISTINGS, emptyList()),
    )

    fun forSection(title: String) = all.filter { p -> p.sections.any { it.equals(title, ignoreCase = true) } }
}

private val LEADERS = Regex("""\s*\.{4,}[.\s]*(\d+)""")

/** The manual's picture index runs dots out to the page number, which wraps badly on a phone. */
fun withoutLeaders(text: String) = LEADERS.replace(text) { " · p. ${it.groupValues[1]}" }

@Composable
fun ConsumableCard(part: Consumable, added: Boolean = false) {
    Surface(
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        SelectionContainer {
            Column(Modifier.padding(14.dp)) {
                Text(if (added) "Parts for your car · ${part.title}" else part.title, style = MaterialTheme.typography.titleMedium)
                part.facts.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
                Text(
                    (if (added) "Added, not from Hyundai's text. Source: " else "Source: ") + part.from,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun PartsScreen(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Parts and sizes", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("For a 2026 IONIQ 5 Limited.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Parts.all.forEach { ConsumableCard(it) }
        }
    }
}
