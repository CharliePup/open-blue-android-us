package io.github.alamo3.openblue.data

import android.content.Context
import io.github.alamo3.openblue.api.EvTrip
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Drives seen so far, kept on the phone. */
class TripStore(context: Context, private val vehicleId: String) {
    private val file = File(context.filesDir, "trips-${vehicleId.filter { it.isLetterOrDigit() }}.json")
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): List<EvTrip> =
        runCatching { json.decodeFromString(ListSerializer(EvTrip.serializer()), file.readText()) }.getOrDefault(emptyList())

    fun save(trips: List<EvTrip>) {
        runCatching { file.writeText(json.encodeToString(ListSerializer(EvTrip.serializer()), trips)) }
    }
}
