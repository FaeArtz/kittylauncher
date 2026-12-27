package art.faeartz.kittylauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class CalcTest {
    private fun a(q: String, l: Locale = Locale.US) = Calc.answer(q, l)

    @Test fun rechnen() {
        assertEquals("84", a("12*7"))
        assertEquals("84", a("12 x 7 ="))
        assertEquals("14", a("2+3*4"))
        assertEquals("20", a("(2+3)*4"))
        assertEquals("-4", a("-2^2"))
        assertEquals("512", a("2^3^2"))
        assertEquals("0.3", a("0,1+0,2"))
        assertEquals("0,3", a("0.1+0.2", Locale.GERMANY))
        assertEquals("3.33333333333", a("10/3"))
        assertEquals("1500000", a("1.000.000 + 500.000,00"))
    }

    @Test fun prozent() {
        assertEquals("95.2", a("80 + 19%"))
        assertEquals("64", a("80 - 20%"))
        assertEquals("12", a("15% von 80"))
        assertEquals("12", a("15% of 80"))
        assertEquals("8", a("80*10%"))
    }

    @Test fun einheiten() {
        assertEquals("3.106856 mi", a("5 km in mi"))
        assertEquals("3.106856 mi", a("5km to miles"))
        assertEquals("12.7 cm", a("5 in in cm"))
        assertEquals("37.77778 °C", a("100 f in c"))
        assertEquals("-40 °F", a("-40 c in f"))
        assertEquals("273.15 K", a("0 °c in k"))
        assertEquals("90 min", a("1,5 h in min"))
        assertEquals("100 km/h", a("62.13711922 mph in km/h"))
        assertEquals("6 km", a("2*3000 m in km"))
        assertEquals("0.9313226 GiB", a("1 gb in gib"))
    }

    @Test fun keineRechnung() {
        for (q in listOf("2048", "firefox", "5 km in kg", "3 ideen für heute", "1/0", "2026-12-27", "27.12.2026", "7-", "x", "5 km", "1 2", "a1", "mp3 player", "+49 123"))
            assertEquals(q, null, a(q))
    }
}
