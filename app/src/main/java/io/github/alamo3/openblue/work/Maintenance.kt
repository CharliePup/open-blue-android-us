package io.github.alamo3.openblue.work

import kotlinx.serialization.Serializable
import java.time.LocalDate

/**
 * The maintenance schedule of the 2026 IONIQ 5 owner's manual (US), in miles and months,
 * whichever comes first. [firstMiles]/[firstMonths] apply until the job has been logged.
 */
enum class Job(
    val title: String,
    val detail: String,
    val miles: Int,
    val months: Int?,
    val firstMiles: Int = miles,
    val firstMonths: Int? = months,
    val severeOnly: Boolean = false,
    /** Extra line in the severe view: the manual says "more often" without a number. */
    val severeNote: Boolean = false,
) {
    ROTATE("Rotate tires", "With a tire pressure and tread wear inspection", 8_000, 12),
    INSPECT(
        "Scheduled inspection",
        "Cooling system, 12 V battery, brake lines and hoses, brake fluid, discs and pads, brake pedal, steering gear and boots, A/C compressor and refrigerant",
        8_000, 12, severeNote = true,
    ),
    EV_CARE(
        "EV special care",
        "High-voltage battery insulation and voltage checks, coolant amount, pumps and valves, fault code scan, damage check under the battery and HV cables",
        8_000, 12,
    ),
    DRIVE_SHAFTS("Inspect drive shafts and boots", "Cracks, wear or damage", 16_000, 24, severeNote = true),
    CABIN_FILTER("Replace cabin air filter", "Climate control air filter · Hyundai 97133-XA000", 16_000, 24, severeNote = true),
    REDUCER_INSPECT("Inspect reducer fluid", "Gear reducer oil", 32_000, 48),
    BRAKE_FLUID("Replace brake fluid", "DOT 4 LV", 48_000, 48),
    COOLANT("Replace coolant", "Have a Hyundai dealer do this one", 24_000, 24, firstMiles = 120_000, firstMonths = 120),
    REDUCER_REPLACE("Replace reducer fluid", "Severe use only: rough, salty or dusty roads, towing or commercial use", 80_000, null, severeOnly = true),
}

@Serializable
data class ServiceRecord(
    val id: String,
    /** Day the work was done, as [LocalDate.toEpochDay]. */
    val day: Long,
    val miles: Int,
    /** [Job] names; may be empty for other work (a repair, new tires). */
    val jobs: List<String> = emptyList(),
    val cost: Double? = null,
    val shop: String = "",
    val notes: String = "",
    /** File names of the attached invoices, in the records' folder. */
    val files: List<String> = emptyList(),
)

@Serializable
data class ServiceData(
    /** Day the car was delivered; the time intervals count from it. */
    val delivered: Long? = null,
    val severe: Boolean = false,
    val records: List<ServiceRecord> = emptyList(),
    /** Reminders already sent, so each is sent once. */
    val notified: List<String> = emptyList(),
)

enum class DueState { OVERDUE, SOON, LATER }

data class Due(val job: Job, val miles: Int, val date: LocalDate?, val state: DueState, val last: ServiceRecord?)

/** What the schedule's chart lists at one mileage. */
data class Milestone(val miles: Int, val months: Int, val date: LocalDate?, val jobs: List<Job>)

object Maintenance {
    const val SOON_MILES = 500
    const val SOON_DAYS = 30L
    private const val STEP = 8_000

    fun jobs(severe: Boolean) = Job.entries.filter { severe || !it.severeOnly }

    /** When each job is next due, most urgent first. [odometer] in miles. */
    fun due(data: ServiceData, odometer: Int?, today: LocalDate): List<Due> = jobs(data.severe).map { job ->
        val last = data.records.filter { job.name in it.jobs }.maxWithOrNull(compareBy({ it.day }, { it.miles }))
        val miles = if (last != null) last.miles + job.miles else job.firstMiles
        val months = if (last != null) job.months else job.firstMonths
        val from = last?.day ?: data.delivered
        val date = if (months != null && from != null) LocalDate.ofEpochDay(from).plusMonths(months.toLong()) else null
        val state = when {
            (odometer != null && odometer >= miles) || (date != null && !today.isBefore(date)) -> DueState.OVERDUE
            (odometer != null && miles - odometer <= SOON_MILES) || (date != null && !today.plusDays(SOON_DAYS).isBefore(date)) -> DueState.SOON
            else -> DueState.LATER
        }
        Due(job, miles, date, state, last)
    }.sortedWith(compareBy<Due> { it.state }.thenBy { it.miles })

    /** The chart's next [count] columns after [odometer]. */
    fun milestones(data: ServiceData, odometer: Int?, count: Int): List<Milestone> {
        val first = (odometer ?: 0) / STEP + 1
        return (first until first + count).map { n ->
            val miles = n * STEP
            val months = n * 12
            val jobs = jobs(data.severe).filter { job ->
                when (job) {
                    Job.COOLANT -> miles >= job.firstMiles && (miles - job.firstMiles) % job.miles == 0
                    else -> miles % job.miles == 0
                }
            }
            Milestone(miles, months, data.delivered?.let { LocalDate.ofEpochDay(it).plusMonths(months.toLong()) }, jobs)
        }
    }

    /** Reminders not sent yet: a key for each, and the line to show. */
    fun reminders(data: ServiceData, due: List<Due>): List<Pair<String, String>> =
        due.filter { it.state != DueState.LATER }.map {
            "${it.job.name}/${it.miles}/${it.state}" to
                "${it.job.title}: " + if (it.state == DueState.OVERDUE) "due now" else "coming up at %,d mi".format(it.miles)
        }.filter { it.first !in data.notified }
}
