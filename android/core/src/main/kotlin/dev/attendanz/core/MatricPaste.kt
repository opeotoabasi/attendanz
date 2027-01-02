package dev.attendanz.core

/** One student on a course, as far as matching pasted matric numbers needs (ADR 0037). */
data class MatricEntry(val id: String, val matricNo: String?)

/** [ids] are the students found, in the order they were pasted; [unmatched] are the tokens that were not. */
data class MatricMatch(val ids: List<String>, val unmatched: List<String>)

/**
 * Turns pasted text ("EEG/2025/047, 048 49\n50") into the students it names. A rep pastes the
 * numbers from a paper register or a WhatsApp list, so anything is accepted between them:
 * spaces, commas, semicolons, new lines.
 *
 * A token is a student when it is:
 * - a whole matric number, in any case and with "/", "-" or "_" between the parts
 *   ("eeg-2025-047"), or
 * - just the last part ("047", "47", "3"), which counts only when exactly one student on the
 *   course has that last part. Two with the same last part (a carry-over from another year)
 *   are left unmatched, because guessing would mark the wrong person present.
 *
 * List numbering such as "1." or "2)" is skipped. Nothing here decides who is marked: the rep
 * sees every match on screen and can untick it before saving.
 */
object MatricPaste {
    private val split = Regex("""[\s,;]+""")
    private val listNumber = Regex("""^\d{1,3}[.)]$""")
    private val whole = Regex("""^([A-Z]{3})[/\-_]?(\d{4})[/\-_]?(\d{1,4})$""")
    private val shortNumber = Regex("""^\d{1,4}$""")

    /** "EEG/2025/047" -> "EEG/2025/47"; the last part loses its leading zeros. Null if not one. */
    internal fun canonical(text: String): String? {
        val m = whole.matchEntire(text.trim().uppercase()) ?: return null
        val (dept, year, number) = m.destructured
        return "$dept/$year/${number.trimStart('0').ifEmpty { "0" }}"
    }

    private fun last(text: String): String? = canonical(text)?.substringAfterLast('/')

    fun match(text: String, students: List<MatricEntry>): MatricMatch {
        val byWhole = students.mapNotNull { s -> s.matricNo?.let { canonical(it) }?.let { it to s.id } }.toMap()
        val byLast = students
            .mapNotNull { s -> s.matricNo?.let { last(it) }?.let { it to s.id } }
            .groupBy({ it.first }, { it.second })
        val ids = LinkedHashSet<String>()
        val unmatched = LinkedHashSet<String>()
        for (raw in text.split(split)) {
            val token = raw.trim().trim('.', ':', '(', ')', '[', ']', '"', '\'')
            if (token.isEmpty() || listNumber.matches(raw.trim())) continue
            val found = canonical(token)?.let { byWhole[it] }
                ?: if (shortNumber.matches(token)) {
                    byLast[token.trimStart('0').ifEmpty { "0" }]?.singleOrNull()
                } else {
                    null
                }
            if (found != null) ids.add(found) else unmatched.add(token)
        }
        return MatricMatch(ids.toList(), unmatched.toList())
    }
}
