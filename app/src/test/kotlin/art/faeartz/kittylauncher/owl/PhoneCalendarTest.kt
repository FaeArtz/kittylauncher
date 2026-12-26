package art.faeartz.kittylauncher.owl

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class PhoneCalendarTest {
    @Test fun ganztaegigBleibtAnSeinemTag() {
        val day = LocalDate.of(2026, 12, 31)
        val utc = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        for (z in listOf("Europe/Berlin", "America/New_York", "Pacific/Auckland").map(ZoneId::of)) {
            assertEquals("$z", day.atStartOfDay(z).toEpochSecond().toDouble(), PhoneCalendar.local(utc, true, z), 0.0)
            assertEquals(utc / 1000.0, PhoneCalendar.local(utc, false, z), 0.0)
        }
    }
}
