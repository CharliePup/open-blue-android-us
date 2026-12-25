package io.github.alamo3.openblue.api

/**
 * The last few calls to Kia: what was asked and how Kia answered. Field names and error messages
 * only, with anything that looks like an address or a long number hidden, so the owner can send it
 * to whoever is helping without giving away their account, car or location.
 */
object KiaLog {
    private const val KEEP = 30
    private val lines = ArrayDeque<String>()

    @Synchronized
    fun add(line: String) {
        lines.addLast(scrub(line).take(400))
        while (lines.size > KEEP) lines.removeFirst()
    }

    @Synchronized
    fun report(version: String): String =
        "Kia report, app $version\n" + lines.joinToString("\n").ifEmpty { "Nothing has been sent to Kia yet." }

    fun scrub(s: String): String = s
        .replace(Regex("[\\w.+-]+@[\\w.-]+"), "(email)")
        .replace(Regex("\\b[A-HJ-NPR-Z0-9]{17}\\b"), "(vin)")
        .replace(Regex("\\d{5,}"), "(number)")
}
