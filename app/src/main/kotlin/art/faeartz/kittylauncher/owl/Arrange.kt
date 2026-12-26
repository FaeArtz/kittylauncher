package art.faeartz.kittylauncher.owl

/** Rechnet aus, wo Kacheln landen; ohne Android, damit es sich testen lässt. */
object Arrange {
    /**
     * [to] ist die gezogene Kachel an ihrer neuen Stelle. Was dort liegt, rutscht zur Seite: am liebsten dorthin, wo die
     * gezogene herkommt, sonst an die nächste freie Stelle der Seite. Null, wenn nicht alles Platz hat.
     */
    fun drop(all: List<Placement>, to: Placement, cols: Int, rows: Int): List<Placement>? {
        if (!inside(to, cols, rows)) return null
        val from = all.firstOrNull { it.instance == to.instance } ?: return null
        val (hit, rest) = all.filter { it.instance != to.instance }.partition { it.overlaps(to) }
        val placed = (rest + to).toMutableList()
        // Große zuerst, die finden am schwersten Platz
        for (p in hit.sortedByDescending { it.w * it.h }) {
            val swap = p.copy(col = from.col, row = from.row).takeIf { from.page == to.page && free(it, placed, cols, rows) }
            placed += swap ?: nearest(p, placed, cols, rows) ?: return null
        }
        // Reihenfolge behalten, sonst baut die Seite unnötig um
        return all.map { old -> placed.first { it.instance == old.instance } }
    }

    /** [p] zurücklegen: an die alte Stelle, sonst daneben, sonst auf die nächste Seite mit Platz. */
    fun putBack(all: List<Placement>, p: Placement, cols: Int, rows: Int): Placement {
        if (all.none { it.overlaps(p) }) return p
        var page = p.page
        while (true) {
            nearest(p.copy(page = page), all, cols, maxOf(rows, p.h))?.let { return it }
            page++
        }
    }

    private fun nearest(p: Placement, others: List<Placement>, cols: Int, rows: Int): Placement? =
        (0..rows - p.h).flatMap { r -> (0..cols - p.w).map { c -> p.copy(col = c, row = r) } }
            .filter { free(it, others, cols, rows) }
            .minByOrNull { (it.col - p.col) * (it.col - p.col) + (it.row - p.row) * (it.row - p.row) }

    private fun free(p: Placement, others: List<Placement>, cols: Int, rows: Int) = inside(p, cols, rows) && others.none { it.overlaps(p) }

    private fun inside(p: Placement, cols: Int, rows: Int) =
        p.page >= 0 && p.col >= 0 && p.row >= 0 && p.w >= 1 && p.h >= 1 && p.col + p.w <= cols && p.row + p.h <= rows
}
