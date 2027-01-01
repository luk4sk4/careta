package app.careta.core

import java.time.LocalDate

/**
 * Written all over a copy that is meant for one use, such as a photo of an ID card: who gets it, what for and when. Whoever
 * finds that copy later can't pass it off as made for something else. [why] may be blank.
 */
data class Stamp(val who: String, val why: String, val day: LocalDate) {
    val text: String get() {
        val to = who.tidy(); val reason = why.tidy(); val on = day.format(spoken("d MMMM yyyy"))
        return if (reason.isEmpty()) tr("Copy only for {0}, {1}", to, on) else tr("Copy only for {0}, {1}, {2}", to, reason, on)
    }

    companion object {
        /** Longer than this, the writing would have to be too small to read. */
        const val LONGEST = 40
        private fun String.tidy() = trim().replace(Regex("\\s+"), " ").take(LONGEST)

        /** Null while it doesn't say who the copy is for: a mark without that protects nobody. */
        fun of(who: String, why: String, day: LocalDate) = if (who.isBlank()) null else Stamp(who.tidy(), why.tidy(), day)
    }
}
