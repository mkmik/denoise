package pub.mkm.denoise

import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The words that name a day in the filter: "@today", "@yesterday" and "@2026-12-11". They keep
 * the Spaces you worked in that day. The rules are dense's (Visits.swift).
 */
object Days {
    /** A day starts at 04:00, so work late at night counts toward the day it began. */
    fun of(now: LocalDateTime): LocalDate = now.minusHours(4).toLocalDate()

    /** The day [word] names, or null if it names none. */
    fun named(word: String, today: LocalDate): LocalDate? = when (word.lowercase()) {
        "@today" -> today
        "@yesterday" -> today.minusDays(1)
        else -> try {
            if (DATE.matches(word)) LocalDate.parse(word.drop(1)) else null
        } catch (e: DateTimeException) {
            null
        }
    }

    /** The days [filter] names. */
    fun all(filter: String, today: LocalDate): Set<LocalDate> = filter.split(SPACE).mapNotNull { named(it, today) }.toSet()

    /** Which word of [filter] a picked day replaces: the first that names a day, or a lone "@". */
    fun word(filter: String, today: LocalDate): Int? =
        filter.split(" ").indexOfFirst { it == "@" || named(it, today) != null }.takeIf { it >= 0 }

    /** [filter], asking for [day] instead of the first day it named. */
    fun pick(filter: String, day: LocalDate, today: LocalDate): String {
        val name = when (day) {
            today -> "@today"
            today.minusDays(1) -> "@yesterday"
            else -> "@$day"
        }
        val i = word(filter, today) ?: return "${filter.trimEnd()} $name".trimStart()
        return filter.split(" ").toMutableList().also { it[i] = name }.joinToString(" ")
    }

    /** Reads what `defaults read` prints for one day: the seconds each Space was in front. */
    fun visits(printed: String): Map<String, Int> =
        VISIT.findAll(printed).associate { it.groupValues[1] to it.groupValues[2].toInt() }

    /** A Space counts as visited from this many seconds on, so passing through it doesn't count. */
    const val MINIMUM = 10

    private val DATE = Regex("@\\d{4}-\\d{2}-\\d{2}")
    private val VISIT = Regex("\"?([^\\s\"=]+)\"? = (\\d{1,9});")
}

val SPACE = Regex("\\s+")

/** Whether a pasted [query] finds [link]: the same link, or a page under it, such as a PR's "/files". */
fun matchesLink(query: String, link: String): Boolean {
    val base = link.removeSuffix("/")
    val rest = query.trim().let { if (base.isNotEmpty() && it.startsWith(base)) it.drop(base.length) else return false }
    return rest.isEmpty() || rest[0] in "/?#"
}

/**
 * The rows a filter keeps, with dense's rules (Space.filter in its SpaceStore.swift): "#tag" for a
 * tag, of the Space or one above it; a link; a day ([Days]), whose Spaces [visited] gives; and
 * anything else for the title. The Spaces above a kept row stay, to show where it is.
 */
fun filterRows(rows: List<World.Row>, query: String, today: LocalDate, visited: (LocalDate) -> Set<String>): List<World.Row> {
    val words = query.split(SPACE).filter { it.isNotEmpty() }
    val tags = words.filter { it.length > 1 && it[0] == '#' }.map { it.drop(1) }.toSet()
    val links = words.filter { "://" in it }
    val days = Days.all(query, today)
    val visits = days.flatMap(visited).toSet()
    val text = words.filter { it[0] != '#' && "://" !in it && Days.named(it, today) == null }.joinToString(" ")

    val kept = mutableSetOf<String>()
    // The rows above the current one, each with whether it has one of the tags.
    val above = ArrayDeque<Pair<World.Row, Boolean>>()
    for (row in rows) {
        while (above.isNotEmpty() && above.last().first.depth >= row.depth) above.removeLast()
        val tagged = row.space.tags.any { it in tags } || above.lastOrNull()?.second == true
        above += row to tagged
        val keep = (tags.isEmpty() || tagged) &&
            (links.isEmpty() || links.any { q -> row.space.links.any { matchesLink(q, it) } }) &&
            (days.isEmpty() || row.space.id in visits) &&
            row.title.contains(text, ignoreCase = true)
        if (keep) above.mapTo(kept) { it.first.key }
    }
    return rows.filter { it.key in kept }
}

/** Whether [query] finds [text]: as it is, as words in any order, or as the first letters of its words. */
private fun finds(query: String, text: String): Boolean {
    if (text.contains(query, ignoreCase = true)) return true
    val terms = query.split(SPACE)
    if (terms.size > 1 && terms.all { text.contains(it, ignoreCase = true) }) return true
    var i = 0
    for (word in text.split(SPACE)) if (i < query.length && word.startsWith(query[i], ignoreCase = true)) i++
    return i == query.length
}

/** A Space on one of the connections. [place] names it among all of them ([Seen.place]), and [above] says what it is under. */
data class Spot<T>(val on: T, val space: Space, val place: String, val above: String)

/** All Spaces in [world], in the tree's order. [id] is the connection's, and [label] its name, if there are others. */
fun <T> spots(on: T, id: String, label: String?, world: World): List<Spot<T>> =
    (listOf(null) + world.hosts.keys).flatMap { host -> world.rows(host) { true } }.filterNot { it.gathered }.map { it.space }.map { space ->
        val above = listOf(label.orEmpty(), if (space.ns in world.hosts) space.ns else "", world.path(space))
        Spot(on, space, "$id ${space.id}", above.filter { it.isNotEmpty() }.joinToString(" / "))
    }

/**
 * What the quick switch offers of [all] for [query], the best first, as in dense's Open Space
 * (⌘K): by link, title, what is above, then tags. Among equals, the last opened come first
 * ([recent] has their places, newest first), then the tree's order.
 */
fun <T> switchTo(all: List<Spot<T>>, query: String, recent: List<String>): List<Spot<T>> {
    val q = query.trim()
    val order = recent.withIndex().associate { (i, place) -> place to i }
    val sorted = all.sortedBy { order[it.place] ?: Int.MAX_VALUE }
    if (q.isEmpty()) return sorted
    return sorted.map { spot ->
        val space = spot.space
        val fields = listOf(space.label, spot.above, space.tags.joinToString(" ") { "#$it" })
        val score = when {
            space.links.any { matchesLink(q, it) } -> 4
            finds(q, fields[0]) -> 3
            finds(q, fields[1]) -> 2
            finds(q, fields[2]) || q.split(SPACE).all { word -> fields.any { it.contains(word, ignoreCase = true) } } -> 1
            else -> 0
        }
        spot to score
    }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
}
