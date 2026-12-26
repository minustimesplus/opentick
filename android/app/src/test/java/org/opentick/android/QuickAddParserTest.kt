package org.opentick.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.opentick.android.ui.tasks.DatePatch
import org.opentick.android.util.QuickAddParser
import org.opentick.android.util.atTimeMillis
import org.opentick.android.util.typedDates
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class QuickAddParserTest {
    private val now = LocalDateTime.of(2026, 11, 11, 9, 0) // a Wednesday

    @Test
    fun plainTitle() {
        val p = QuickAddParser.parse("Buy milk", now)
        assertEquals("Buy milk", p.title)
        assertNull(p.date)
        assertNull(p.priority)
    }

    @Test
    fun dateTimePriorityTagsList() {
        val p = QuickAddParser.parse("Call mom tomorrow 5pm #family #phone !high ~Personal", now)
        assertEquals("Call mom", p.title)
        assertEquals(now.toLocalDate().plusDays(1), p.date)
        assertEquals(LocalTime.of(17, 0), p.time)
        assertEquals(3, p.priority)
        assertEquals(listOf("family", "phone"), p.labels)
        assertEquals("Personal", p.list)
    }

    @Test
    fun weekdayAndTwentyFourHour() {
        val p = QuickAddParser.parse("Standup monday at 09:30", now)
        assertEquals("Standup", p.title)
        assertEquals(LocalDate.of(2026, 11, 16), p.date)
        assertEquals(LocalTime.of(9, 30), p.time)
    }

    @Test
    fun inDaysAndShortPriority() {
        val p = QuickAddParser.parse("Renew passport in 3 days !m", now)
        assertEquals("Renew passport", p.title)
        assertEquals(now.toLocalDate().plusDays(3), p.date)
        assertEquals(2, p.priority)
    }

    @Test
    fun hashInsideWordIsKept() {
        val p = QuickAddParser.parse("Fix C# build", now)
        assertEquals("Fix C# build", p.title)
        assertEquals(emptyList<String>(), p.labels)
    }

    // The cases of web/src/lib/parse.test.ts, on a Friday.
    private val friday = LocalDateTime.of(2026, 11, 20, 9, 0)

    @Test
    fun assigneesAndStars() {
        val p = QuickAddParser.parse("Review draft @alice", friday)
        assertEquals("Review draft" to listOf("alice"), p.title to p.assignees)
        val call = QuickAddParser.parse("Call @3pm", friday)
        assertEquals(LocalTime.of(15, 0) to emptyList<String>(), call.time to call.assignees)
        val rent = QuickAddParser.parse("Pay rent *tomorrow", friday)
        assertEquals("Pay rent" to 21, rent.title to rent.date?.dayOfMonth)
    }

    private fun read(text: String): Triple<String, String?, String?> {
        val p = QuickAddParser.parse(text, friday)
        return Triple(p.title, p.typedDates(null, false).repeat?.rule, p.date?.let { "${it.monthValue}-${it.dayOfMonth}" })
    }

    @Test
    fun repeats() {
        for ((text, rule, day) in listOf(
            Triple("every monday", "FREQ=WEEKLY;BYDAY=MO", "11-23"),
            Triple("tous les lundis", "FREQ=WEEKLY;BYDAY=MO", "11-23"),
            Triple("every day", "FREQ=DAILY", "11-20"),
            Triple("chaque jour", "FREQ=DAILY", "11-20"),
            Triple("every 2 weeks", "FREQ=WEEKLY;INTERVAL=2", "11-20"),
            Triple("toutes les deux semaines", "FREQ=WEEKLY;INTERVAL=2", "11-20"),
            Triple("every other tuesday", "FREQ=WEEKLY;INTERVAL=2;BYDAY=TU", "11-24"),
            Triple("every mon, wed and fri", "FREQ=WEEKLY;BYDAY=MO,WE,FR", "11-20"),
            Triple("every 2 weeks on monday and thursday", "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH", "11-23"),
            Triple("every weekday", "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR", "11-20"),
            Triple("every weekend", "FREQ=WEEKLY;BYDAY=SA,SU", "11-21"),
            Triple("every 15th", "FREQ=MONTHLY", "12-15"),
            Triple("every month on the 1st", "FREQ=MONTHLY", "12-1"),
            Triple("tous les 15 du mois", "FREQ=MONTHLY", "12-15"),
            Triple("tous les 15 jours", "FREQ=DAILY;INTERVAL=15", "11-20"),
            Triple("tous les ans", "FREQ=YEARLY", "11-20"),
            Triple("every monday tomorrow", "FREQ=WEEKLY;BYDAY=MO", "11-23"),
        )) assertEquals(text, Triple("Water plants", rule, day), read("Water plants $text"))
        assertEquals(Triple("Standup", "FREQ=WEEKLY;BYDAY=FR", "11-27"), read("Standup every friday at 8am"))
        assertEquals(Triple("Standup", "FREQ=WEEKLY;BYDAY=FR", "11-20"), read("Standup every friday at 10am"))
        for (text in listOf("Thank everyone", "Check every time", "Read every monthly report")) assertEquals(Triple(text, null, null), read(text))
    }

    @Test
    fun repeatsKeepADateChosenElsewhere() {
        val chosen = atTimeMillis(LocalDate.of(2026, 11, 25), LocalTime.of(14, 0))
        val daily = QuickAddParser.parse("Run every day", friday).typedDates(chosen, false)
        assertEquals(chosen to "FREQ=DAILY", daily.dates.due to daily.repeat?.rule)
        val monday = atTimeMillis(LocalDate.of(2026, 11, 30), LocalTime.of(14, 0))
        assertEquals(monday, QuickAddParser.parse("Run every monday", friday).typedDates(chosen, false).dates.due)
        assertEquals("A typed date replaces the list's own", 21, QuickAddParser.parse("Run tomorrow", friday).typedDates(chosen, false).dates.due?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).dayOfMonth })
        assertEquals("but not one picked by hand", chosen, QuickAddParser.parse("Run tomorrow", friday).typedDates(chosen, true).dates.due)
    }

    private fun whenIs(text: String) = QuickAddParser.parse("Meet $text", friday).also { assertEquals(text, "Meet", it.title) }

    @Test
    fun ranges() {
        for (text in listOf("tomorrow 14:00-16:00", "tomorrow 2pm-4pm", "tomorrow 2-4pm", "tomorrow from 2pm to 4pm", "demain de 14h à 16h")) {
            val p = whenIs(text)
            assertEquals(text, LocalTime.of(14, 0) to LocalTime.of(16, 0), p.time to p.endTime)
        }
        val d = LocalDate.of(2026, 11, 21)
        val start = atTimeMillis(d, LocalTime.of(14, 0))
        assertEquals(DatePatch(start, start, atTimeMillis(d, LocalTime.of(16, 0))), whenIs("tomorrow 14:00-16:00").typedDates(null, false).dates)
        assertNull("Numbers alone are no time", QuickAddParser.parse("Read pages 10-20", friday).time)
    }

    @Test
    fun datesInEnglishAndFrench() {
        for ((text, date) in listOf(
            "26/12" to "2026-12-26", "26/10" to "2027-10-26", "3/2/28" to "2028-02-03", "26 oct" to "2027-10-26", "dec 5th" to "2026-12-05", "5 décembre 2027" to "2027-12-05",
            "1er janvier" to "2027-01-01", "après-demain" to "2026-11-22", "dans 2 semaines" to "2026-12-04", "lundi prochain" to "2026-11-23", "vendredi" to "2026-11-27",
            "la semaine prochaine" to "2026-11-23", "fri" to "2026-11-27", "next mon" to "2026-11-23", "mon 5pm" to "2026-11-23", "29/2" to "2028-02-29",
        )) assertEquals(text, LocalDate.parse(date), whenIs(text).date)
        assertEquals(LocalTime.of(15, 30), whenIs("demain 15h30").time)
        assertEquals(LocalTime.of(20, 0) to friday.toLocalDate(), whenIs("ce soir").let { it.time to it.date })
        assertEquals("Appeler mon frère", QuickAddParser.parse("Appeler mon frère", friday).title)
        assertNull(QuickAddParser.parse("Ratio 45/13", friday).date)
        assertEquals("Passed today", 21, whenIs("at 8am").date?.dayOfMonth)
    }

    @Test
    fun listsOfSeveralWords() {
        val p = QuickAddParser.parse("Paint ~home renovation !haute", friday, listOf("Home", "Home Renovation"))
        assertEquals(Triple("Paint", "home renovation", 3), Triple(p.title, p.list, p.priority))
        assertNotNull(QuickAddParser.parse("Paint ~Garden", friday, listOf("Home")).list)
    }
}
