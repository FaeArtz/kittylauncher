package art.faeartz.kittylauncher.wayland

/** Wohin Finger im Linux-Fenster gehen; so bleibt die Entscheidung ohne Android testbar. */
interface TouchSink {
    fun down(slot: Int, x: Float, y: Float)
    fun motion(slot: Int, x: Float, y: Float)
    fun up(slot: Int)
    fun frame()
    fun cancel()
    /** Die Maus-Geste des ersten Fingers abbrechen, ohne Klick. */
    fun dropMouse()
}

/**
 * Entscheidet zwischen Maus und echten Fingern: Ein Finger ist die Maus (das versteht jede App), ab dem zweiten
 * bekommt die App alle Finger als wl_touch, bis der letzte weg ist. Mit [direct] gilt das schon für den ersten.
 */
class TouchRouter(private val sink: TouchSink) {
    var direct = false
    private val slots = sortedSetOf<Int>()
    val active get() = slots.isNotEmpty()

    data class Finger(val slot: Int, val x: Float, val y: Float)

    /** [fingers]: alle, die jetzt aufliegen. true = erledigt, die Maus-Logik bleibt außen vor. */
    fun down(fingers: List<Finger>): Boolean {
        if (!active && !direct && fingers.size < 2) return false
        if (!active) sink.dropMouse()
        for (f in fingers) if (slots.add(f.slot)) sink.down(f.slot, f.x, f.y)
        sink.frame()
        return true
    }

    fun move(fingers: List<Finger>): Boolean {
        if (!active) return false
        for (f in fingers) if (f.slot in slots) sink.motion(f.slot, f.x, f.y)
        sink.frame()
        return true
    }

    fun up(slot: Int): Boolean {
        if (!active) return false
        if (slots.remove(slot)) { sink.up(slot); sink.frame() }
        return true
    }

    fun cancel(): Boolean {
        if (!active) return false
        slots.clear()
        sink.cancel()
        return true
    }
}
