package art.faeartz.kittylauncher.cats

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class CatsTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun t(day: Int, h: Int, m: Int = 0, month: Int = 12) = LocalDateTime.of(2026, month, day, h, m).atZone(zone).toInstant().toEpochMilli()
    private val times = Plan(Mode.TIMES, times = listOf(7 * 60, 18 * 60))
    private val lil = Cat("l", "Lillith", CatLook.PRESETS[0])
    private fun fed(at: Long, cat: Cat = lil) = CatsState(listOf(cat), listOf(Entry.new(Care.FOOD, cat.id, at)))

    @Test fun stundenPlan() {
        assertEquals(t(26, 16), CatLogic.due(Plan(Mode.HOURS, 8), t(26, 8), t(26, 9), zone))
        assertNull(CatLogic.due(Plan(Mode.HOURS, 8), null, t(26, 9), zone))
        assertNull(CatLogic.due(Plan(Mode.OFF), t(26, 8), t(26, 9), zone))
    }

    @Test fun festeZeiten() {
        // gestern Abend gefüttert, jetzt 8 Uhr: Frühstück offen
        assertEquals(t(26, 7), CatLogic.due(times, t(25, 18, 5), t(26, 8), zone))
        // etwas früher als 7 gefüttert zählt fürs Frühstück
        assertEquals(t(26, 18), CatLogic.due(times, t(26, 6, 30), t(26, 6, 40), zone))
        assertEquals(t(26, 18), CatLogic.due(times, t(26, 6, 30), t(26, 8), zone))
        // nachts um 1 ist kein Frühstück
        assertEquals(t(26, 7), CatLogic.due(times, t(26, 1), t(26, 8), zone))
        // Abendessen früh gegeben: morgen weiter
        assertEquals(t(27, 7), CatLogic.due(times, t(26, 17), t(26, 17, 5), zone))
        // verpasstes verfällt mit der nächsten Zeit
        assertEquals(t(26, 18), CatLogic.due(times, t(24, 18), t(26, 19), zone))
        // noch nie: die nächste Zeit, nicht sofort überfällig
        assertEquals(t(26, 18), CatLogic.due(times.copy(since = t(26, 7, 30)), null, t(26, 8), zone))
    }

    /** Neue Katze ohne Eintrag: im Moment des Weckers muss die Zeit fällig sein, nicht schon die nächste. */
    @Test fun festeZeitenOhneErstenEintrag() {
        val plan = times.copy(since = t(26, 17, 40))
        assertEquals(t(26, 18), CatLogic.due(plan, null, t(26, 17, 59), zone))
        assertEquals(t(26, 18), CatLogic.due(plan, null, t(26, 18), zone))
        assertEquals(t(26, 18), CatLogic.due(plan, null, t(26, 23), zone))
        assertEquals("verpasst verfällt mit der nächsten", t(27, 7), CatLogic.due(plan, null, t(27, 7), zone))
        assertEquals("alter Stand ohne since", t(26, 7), CatLogic.due(times, null, t(26, 8), zone))
        assertEquals(plan, Plan.from(plan.json(), Plan(Mode.OFF)))
        assertNull(CatLogic.due(times.copy(times = emptyList()), t(26, 7), t(26, 8), zone))
    }

    @Test fun festeZeitenSommerzeit() {
        // 29.03.2026: Uhr springt von 2 auf 3; 7 Uhr bleibt 7 Uhr
        assertEquals(t(29, 7, month = 3), CatLogic.due(times, t(28, 18, month = 3), t(28, 20, month = 3), zone))
    }

    @Test fun laune() {
        val s = fed(t(26, 8))
        assertEquals(Pose.SLEEP, CatLogic.mood(s, lil, t(26, 10), zone))
        assertEquals(Pose.AWAKE, CatLogic.mood(s, lil, t(26, 15, 30), zone))
        assertEquals(Pose.HUNGRY, CatLogic.mood(s, lil, t(26, 16), zone))
        assertEquals(Pose.AWAKE, CatLogic.mood(CatsState(listOf(lil)), lil, t(26, 16), zone))
    }

    @Test fun ruhezeit() {
        val from = 22 * 60; val to = 7 * 60
        assertEquals(t(27, 7), CatLogic.afterQuiet(t(26, 23), from, to, zone))
        assertEquals(t(27, 7), CatLogic.afterQuiet(t(27, 4), from, to, zone))
        assertEquals(t(27, 7), CatLogic.afterQuiet(t(27, 7), from, to, zone))
        assertEquals(t(26, 21, 59), CatLogic.afterQuiet(t(26, 21, 59), from, to, zone))
        assertEquals(t(26, 15), CatLogic.afterQuiet(t(26, 13), 12 * 60, 15 * 60, zone))
        assertEquals(t(26, 23), CatLogic.afterQuiet(t(26, 23), 60, 60, zone))
    }

    @Test fun erinnerungNachtsWartetBisMorgens() {
        // 20 Uhr gefüttert, 8 Stunden = 4 Uhr früh
        val task = CatLogic.tasks(fed(t(26, 20)), t(26, 21), zone).single { it.kind == Care.FOOD }
        assertEquals(t(27, 4), task.due)
        assertEquals(t(27, 7), task.notifyAt)
    }

    @Test fun spaeterVerschiebtUndFuetternErledigt() {
        val s = fed(t(26, 8)).copy(snoozed = mapOf("food:l" to t(26, 17)), notified = mapOf("food:l" to t(26, 16)))
        assertEquals(t(26, 17), CatLogic.tasks(s, t(26, 16, 5), zone).single().notifyAt)
        val (next, ids) = CatLogic.log(s, Care.FOOD, listOf("l"), t(26, 16, 30))
        assertTrue(next.snoozed.isEmpty() && next.notified.isEmpty())
        assertEquals(1, ids.size)
        assertEquals(t(26, 16, 30), next.last(Care.FOOD, "l")!!.at)
        // rückgängig: der alte Eintrag gilt wieder
        assertEquals(t(26, 8), next.copy(entries = next.entries.filter { it.id !in ids }).last(Care.FOOD, "l")!!.at)
    }

    @Test fun tierarzt() {
        val cat = lil.copy(vetAt = t(28, 10), food = Plan(Mode.OFF))
        val s = CatsState(listOf(cat))
        assertEquals(t(27, 18), CatLogic.tasks(s, t(26, 9), zone).single().notifyAt)
        assertTrue(CatLogic.tasks(s, t(28, 11), zone).isEmpty())
        assertNull(CatLogic.log(s, Care.VET, listOf("l"), t(28, 11)).first.cats[0].vetAt)
        assertNotNull(CatLogic.log(s, Care.VET, listOf("l"), t(26, 11)).first.cats[0].vetAt)
    }

    @Test fun kloGiltFuerAlle() {
        val s = CatsState(listOf(lil.copy(food = Plan(Mode.OFF))), listOf(Entry.new(Care.LITTER, null, t(26, 9))), litter = Plan(Mode.HOURS, 6))
        assertEquals("litter:", CatLogic.tasks(s, t(26, 10), zone).single().key)
        assertEquals(t(26, 15), CatLogic.litterDue(s, t(26, 10), zone))
    }

    @Test fun jsonHinUndZurueck() {
        val s = CatsState(
            listOf(lil.copy(vetAt = 5L, food = times, look = lil.look.copy(paint = mapOf(Pose.SLEEP to mapOf(3 to 0, 7 to -1)), blinks = false))),
            listOf(Entry.new(Care.WEIGHT, "l", 9L, 4.2), Entry.new(Care.LITTER, null, 10L)),
            litter = Plan(Mode.HOURS, 12), remind = true, quietFrom = 1, quietTo = 2,
            snoozed = mapOf("food:l" to 3L), notified = mapOf("litter:" to 4L),
        )
        assertEquals(s, CatsState.from(JSONObject(s.json().toString())))
    }

    @Test fun altesWidgetUebernehmen() {
        val s = CatsState.fromOldWidget(mapOf("Mia" to 1766700000.5))
        assertEquals(listOf("Lillith", "Lucifer", "Mia"), s.cats.map { it.name })
        assertEquals(1766700000500L, s.entries.single().at)
        assertEquals("mia", s.entries.single().cat)
    }

    @Test fun aufraeumen() {
        val old = 1000L
        val now = old + 400L * 24 * 3_600_000
        val s = CatsState(listOf(lil), listOf(
            Entry("a", Care.FOOD, "l", old), Entry("b", Care.FOOD, "l", old + 1), Entry("c", Care.WEIGHT, "l", old), Entry("d", Care.WEIGHT, "l", old + 1)))
        assertEquals(listOf("b", "c", "d"), s.pruned(now).entries.map { it.id })
    }

    @Test fun katzeEntfernenNimmtVerlaufMit() {
        val s = fed(t(26, 8)).copy(snoozed = mapOf("food:l" to 1L, "litter:" to 2L)).without("l")
        assertTrue(s.cats.isEmpty() && s.entries.isEmpty())
        assertEquals(setOf("litter:"), s.snoozed.keys)
    }

    @Test fun vorlagenSindVollstaendig() {
        for (pose in Pose.entries) {
            val rows = Sprites.rows(pose)
            assertEquals("$pose", Sprites.H, rows.size)
            rows.forEachIndexed { i, r -> assertEquals("$pose zeile $i", Sprites.W, r.length) }
        }
    }

    @Test fun gemalterSchwanzWedeltMit() {
        val green = 0xFF00FF00.toInt()
        fun at(x: Int, y: Int) = y * Sprites.W + x
        fun moves(pose: Pose, from: Int, to: Int) {
            val look = lil.look.copy(paint = mapOf(pose to mapOf(from to green)))
            assertEquals(listOf(from), Sprites.render(look, pose, 0).indices.filter { Sprites.render(look, pose, 0)[it] == green })
            assertEquals(listOf(to), Sprites.render(look, pose, 1).indices.filter { Sprites.render(look, pose, 1)[it] == green })
        }
        moves(Pose.AWAKE, at(21, 13), at(22, 13))
        moves(Pose.HUNGRY, at(21, 11), at(22, 11))
        moves(Pose.SLEEP, at(21, 12), at(21, 11))
        // Kein gemaltes Pixel am Schwanz geht beim Wedeln verloren
        for (pose in listOf(Pose.AWAKE, Pose.HUNGRY)) Sprites.rows(pose).forEachIndexed { y, r ->
            r.forEachIndexed { x, c ->
                if (c == 'z') assertTrue("$pose $x,$y", green in Sprites.render(lil.look.copy(paint = mapOf(pose to mapOf(at(x, y) to green))), pose, 1).toList())
            }
        }
        moves(Pose.AWAKE, at(23, 10), at(24, 10)) // höher gemalt als die Vorlage: bewegt sich am Stück mit
        moves(Pose.AWAKE, at(5, 5), at(5, 5)) // der Kopf bleibt ruhig
    }

    @Test fun gemalteAugenBlinzelnAbschaltbar() {
        val i = Sprites.rows(Pose.AWAKE).withIndex().firstNotNullOf { (y, r) -> r.indexOf('p').takeIf { it >= 0 }?.let { y * Sprites.W + it } }
        val look = lil.look.copy(paint = mapOf(Pose.AWAKE to mapOf(i to 0xFF00FF00.toInt())))
        assertNotEquals(0xFF00FF00.toInt(), Sprites.render(look, Pose.AWAKE, 0, blink = true)[i])
        assertEquals(0xFF00FF00.toInt(), Sprites.render(look.copy(blinks = false), Pose.AWAKE, 0, blink = true)[i])
    }

    @Test fun gemaltesLiegtUeberDerVorlage() {
        val look = lil.look.copy(paint = mapOf(Pose.AWAKE to mapOf(0 to 0xFF112233.toInt(), 9999 to 1)))
        assertEquals(0xFF112233.toInt(), Sprites.render(look, Pose.AWAKE)[0])
        assertEquals(0, Sprites.render(look, Pose.SLEEP)[0])
    }

    @Test fun texte() {
        assertEquals("just now", CatLogic.ago(0, 30_000))
        assertEquals("5 h ago", CatLogic.ago(0, 5 * 3_600_000L))
        assertEquals("3 days ago", CatLogic.ago(0, 73 * 3_600_000L))
        assertEquals("since 07:00", CatLogic.foodLine(fed(t(25, 18), lil.copy(food = times)), lil.copy(food = times), t(26, 8), zone))
        assertEquals("ok until 18:00", CatLogic.foodLine(fed(t(26, 7), lil.copy(food = times)), lil.copy(food = times), t(26, 8), zone))
        assertEquals("at 18:00", CatLogic.foodLine(CatsState(listOf(lil)), lil.copy(food = times.copy(since = t(26, 7, 30))), t(26, 8), zone))
    }
}
