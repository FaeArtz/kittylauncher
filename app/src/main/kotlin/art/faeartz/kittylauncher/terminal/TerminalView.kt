package art.faeartz.kittylauncher.terminal

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Choreographer
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import art.faeartz.kittylauncher.ui.Palette
import kotlin.math.abs
import kotlin.math.max

/**
 * Zeichnet eine [TerminalSession] und nimmt Tastatur entgegen. Bewusst eine klassische View:
 * Handy-Tastaturen (Samsung, Gboard) verhalten sich mit eigener InputConnection vorhersagbarer
 * als mit Compose-Textfeldern.
 */
@SuppressLint("ViewConstructor")
class TerminalView(context: Context, fontSizeSp: Float = TermFont.DEFAULT) : View(context), Choreographer.FrameCallback {

    var session: TerminalSession? = null
        set(value) {
            field = value
            lastGeneration = -1
            sizeChanged = true
            requestLayout()
            invalidate()
        }

    /** Klebende Modifier aus der Extra-Tastenleiste; werden nach einer Taste zurückgesetzt. */
    var stickyCtrl = false
    var stickyAlt = false
    var onModsConsumed: () -> Unit = {}
    var onExit: (Int) -> Unit = {}

    /** Von Hand gewählte Größe in sp. */
    var fontSize = TermFont.clamp(fontSizeSp); private set
    /** Mindestens so viele Spalten zeigen, notfalls mit kleinerer Schrift; 0 = egal. */
    var fitColumns = 0
        set(value) { field = value; applyFont() }
    /** In der Shell läuft ein Programm, das so viele Spalten braucht (btop); 0 = keins. */
    private var programColumns = 0
    /** Größe, zu der es nach diesem Programm zurückgeht, wenn währenddessen von Hand geändert wurde; 0 = keine. */
    private var sizeBefore = 0f
    /** Was gerade gilt: fest eingestellt oder wegen des laufenden Programms. */
    private val columns get() = if (fitColumns > 0) fitColumns else if (sizeBefore > 0f) 0 else programColumns
    /** Größe von Hand geändert (Zoomen, Tasten). */
    var onFontSize: (Float) -> Unit = {}

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = px(fontSize)
    }
    private val bgPaint = Paint()
    private var cellW = paint.measureText("M")
    private var cellH = kotlin.math.ceil(paint.fontMetrics.descent - paint.fontMetrics.ascent)
    private var baseline = -paint.fontMetrics.ascent
    private val regular = Typeface.MONOSPACE
    private val bold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val italic = Typeface.create(Typeface.MONOSPACE, Typeface.ITALIC)
    private val boldItalic = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD_ITALIC)

    private var symbols = NerdSymbols(context, cellW, cellH)

    // Folgt der Schriftgröße aus den Android-Einstellungen, auch der nichtlinearen ab Android 14
    private fun px(sp: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)

    /** Größe von Hand; hebt [fitColumns] auf. */
    fun chooseFontSize(sp: Float) {
        val new = TermFont.clamp(sp)
        if (new == fontSize && columns == 0) return
        // Neben btop & Co. gilt die Größe nur, bis das Programm endet
        val passing = programColumns > 0 && fitColumns == 0
        if (passing && sizeBefore == 0f) sizeBefore = fontSize
        fontSize = new
        fitColumns = 0
        if (!passing) onFontSize(new)
    }

    /** Taste "80 cols": einpassen oder zurück zur gewählten Größe. */
    fun toggleWide() {
        when {
            fitColumns > 0 -> fitColumns = 0
            columns > 0 -> { sizeBefore = fontSize; applyFont() }
            sizeBefore > 0f -> { fontSize = sizeBefore; sizeBefore = 0f; applyFont() }
            else -> fitColumns = TermFont.WIDE
        }
    }

    private fun programChanged(needs: Int) {
        if (needs == programColumns) return
        programColumns = needs
        if (sizeBefore > 0f) fontSize = sizeBefore
        sizeBefore = 0f
        applyFont()
    }

    /** Was gerade zu sehen ist, in sp: beim Einpassen kleiner als [fontSize]. */
    val shownSize get() = if (columns > 0) TermFont.clamp(fontSize * paint.textSize / px(fontSize)) else fontSize

    private val stretched = android.util.SparseArray<Float>()

    /** Streckung, mit der das Zeichen genau eine Zelle breit wird. */
    private fun stretch(cp: Int): Float = stretched.get(cp) ?: paint.measureText(String(Character.toChars(cp))).let { w ->
        (if (w > 0) cellW / w else 1f).also { stretched.put(cp, it) }
    }

    private fun applyFont() {
        stretched.clear()
        fun measure(size: Float) {
            paint.typeface = regular
            paint.textSize = size
            cellW = paint.measureText("M")
        }
        measure(px(fontSize))
        val room = width - paddingLeft - paddingRight
        val need = columns
        if (need > 0 && room > 0) while (cols() < need && paint.textSize > 4f) {
            measure(minOf(paint.textSize - 0.1f, paint.textSize * room / (cellW * need)))
        }
        cellH = kotlin.math.ceil(paint.fontMetrics.descent - paint.fontMetrics.ascent)
        baseline = -paint.fontMetrics.ascent
        symbols = NerdSymbols(context, cellW, cellH)
        sizeChanged = true
        invalidate()
    }

    private val background get() = theme.background or OPAQUE
    private val cursorChars = CharArray(2)
    private var snapshot: Snapshot? = null
    private var lastGeneration = -1L
    private var theme = Palette.theme
    private var sizeChanged = true
    private var reportedExit = false

    /** Pause zwischen zwei Blicken in die Session; 0 = jedes Bild. */
    var pauseMs = 0L
    /** Aus, solange die Ansicht nicht zu sehen ist: dann fragt sie gar nicht. */
    var watching = true
        set(on) {
            if (field == on) return
            field = on
            if (on && isAttachedToWindow) next(0) else Choreographer.getInstance().removeFrameCallback(this)
        }

    /** Fenster und alle Ebenen darüber zu sehen. Compose steht im Hintergrund still und könnte [watching] nicht mehr ausschalten. */
    private var shown = false

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (shown == isVisible) return
        shown = isVisible
        if (isVisible) next(0) else Choreographer.getInstance().removeFrameCallback(this)
    }

    private fun next(wait: Long) {
        val frames = Choreographer.getInstance()
        // Nie zwei Runden nebeneinander
        frames.removeFrameCallback(this)
        if (watching && shown) frames.postFrameCallbackDelayed(this, wait)
    }

    init {
        // Sonst legt Android nach einer echten Taste einen grauen Schleier über das ganze Terminal
        defaultFocusHighlightEnabled = false
        isFocusable = true
        isFocusableInTouchMode = true
        setBackgroundColor(background)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        next(0)
    }

    override fun onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(this)
        super.onDetachedFromWindow()
    }

    /** Pro Frame nur die Generation fragen; Snapshot nur bei Änderung. */
    override fun doFrame(frameTimeNanos: Long) {
        if (theme !== Palette.theme) {
            theme = Palette.theme
            setBackgroundColor(background)
            lastGeneration = -1
        }
        val s = session
        if (s != null) {
            if (sizeChanged && width > 0) {
                sizeChanged = false
                s.resize(rows(), cols())
            }
            val g = s.generation()
            val now = android.os.SystemClock.uptimeMillis()
            if (g != lastGeneration) {
                lastOutput = now
                lastGeneration = g
                snapshot = s.snapshot()
                invalidate()
                followSelection()
                snapshot?.exitCode?.takeIf { it >= 0 && !reportedExit }?.let { reportedExit = true; onExit(it) }
            }
            lookAtProgram(s, now)
        }
        next(pauseMs)
    }

    private var lastOutput = 0L
    private var lastLook = 0L

    /** Nur kurz nach neuer Ausgabe fragen: ein Programm schreibt etwas, wenn es anfängt, und die Shell, wenn es endet. */
    private fun lookAtProgram(s: TerminalSession, now: Long) {
        if (now - lastLook < LOOK_MS || lastLook > lastOutput + 2 * LOOK_MS) return
        lastLook = now
        programChanged(s.program()?.let { TermFont.columnsFor(listOf(it)) } ?: 0)
    }

    fun rows() = max(1, ((height - paddingTop - paddingBottom) / cellH).toInt())
    fun cols() = max(1, ((width - paddingLeft - paddingRight) / cellW).toInt())

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        sizeChanged = true
        if (columns > 0 && w != oldw) applyFont()
    }

    override fun onDraw(canvas: Canvas) {
        val snap = snapshot ?: return
        val left = paddingLeft.toFloat()
        val top = paddingTop.toFloat()
        val rows = snap.rows
        val cols = snap.cols
        val line = StringBuilder()
        for (r in 0 until rows) {
            val y = top + r * cellH
            // Hintergrund in Läufen gleicher Farbe
            fun back(col: Int) = if (snap.flags(r, col) and Snapshot.F_SELECTED != 0) theme.accentDeep else snap.bg(r, col)
            var c = 0
            while (c < cols) {
                val bg = back(c)
                var end = c + 1
                while (end < cols && back(end) == bg) end++
                if (bg != theme.background) {
                    bgPaint.color = bg or OPAQUE
                    canvas.drawRect(left + c * cellW, y, left + end * cellW, y + cellH, bgPaint)
                }
                c = end
            }
            // Text in Läufen gleicher Farbe+Flags, jede Zelle an ihrem Raster (Breitzeichen nehmen zwei)
            c = 0
            while (c < cols) {
                val fg = snap.fg(r, c)
                val fl = snap.flags(r, c)
                line.setLength(0)
                val start = c
                while (c < cols && snap.fg(r, c) == fg && snap.flags(r, c) == fl) {
                    val cp = snap.char(r, c)
                    if (NerdSymbols.isSymbol(cp)) {
                        val roomy = c + 1 < cols && snap.char(r, c + 1).let { it == 0 || it == ' '.code }
                        symbols.draw(canvas, cp, left + c * cellW, y, fg or OPAQUE, roomy)
                    }
                    if (fl and Snapshot.F_SPACER == 0) line.appendCodePoint(if (cp == 0 || NerdSymbols.isSymbol(cp)) ' '.code else cp)
                    c++
                }
                val text = line.toString()
                if (text.isBlank() && fl and (Snapshot.F_UNDERLINE or Snapshot.F_STRIKE) == 0) continue
                paint.color = fg or OPAQUE
                paint.typeface = when {
                    fl and Snapshot.F_BOLD != 0 && fl and Snapshot.F_ITALIC != 0 -> boldItalic
                    fl and Snapshot.F_BOLD != 0 -> bold
                    fl and Snapshot.F_ITALIC != 0 -> italic
                    else -> regular
                }
                paint.isUnderlineText = fl and Snapshot.F_UNDERLINE != 0
                paint.isStrikeThruText = fl and Snapshot.F_STRIKE != 0
                if (fl and Snapshot.F_WIDE != 0 || text.any { it.code >= 0x2000 }) {
                    // Breite oder zusammengesetzte Zeichen einzeln setzen, damit das Raster stimmt
                    var x = start
                    var i = 0
                    while (i < text.length) {
                        val cp = text.codePointAt(i)
                        val n = Character.charCount(cp)
                        // Linien, Blöcke und Braille kommen oft aus einer anderen Schrift mit eigener Breite
                        if (TermFont.fillsCell(cp)) paint.textScaleX = stretch(cp)
                        if (cp != ' '.code) canvas.drawText(text, i, i + n, left + x * cellW, y + baseline, paint)
                        paint.textScaleX = 1f
                        x += if (fl and Snapshot.F_WIDE != 0) 2 else 1
                        i += n
                    }
                } else {
                    canvas.drawText(text, left + start * cellW, y + baseline, paint)
                }
            }
        }
        paint.isUnderlineText = false
        paint.isStrikeThruText = false
        // Cursor als Block, Zeichen darunter dunkel
        if (snap.cursorRow >= 0 && hasFocus()) {
            val x = left + snap.cursorCol * cellW
            val y = top + snap.cursorRow * cellH
            bgPaint.color = theme.second or OPAQUE
            canvas.drawRect(x, y, x + cellW, y + cellH, bgPaint)
            val ch = snap.char(snap.cursorRow, snap.cursorCol)
            if (NerdSymbols.isSymbol(ch)) {
                symbols.draw(canvas, ch, x, y, background, roomy = false)
            } else if (ch > ' '.code) {
                paint.color = background
                paint.typeface = regular
                val n = Character.toChars(ch, cursorChars, 0)
                canvas.drawText(cursorChars, 0, n, x, y + baseline, paint)
            }
        } else if (snap.cursorRow >= 0) {
            val x = left + snap.cursorCol * cellW
            val y = top + snap.cursorRow * cellH
            bgPaint.color = theme.second or OPAQUE
            bgPaint.style = Paint.Style.STROKE
            canvas.drawRect(x, y, x + cellW, y + cellH, bgPaint)
            bgPaint.style = Paint.Style.FILL
        }
        if (selecting && snap.hasSelection) for (end in listOf(false, true)) {
            val (x, y) = handle(snap, end)
            if (y < top || y > height) continue
            bgPaint.color = theme.second or OPAQUE
            // Tropfen wie in Android: die Spitze zeigt auf die Ecke der Markierung
            val rad = HANDLE_DP * density / 2
            val cx = knob(x, end)
            canvas.drawCircle(cx, y + rad, rad, bgPaint)
            canvas.drawRect(minOf(x, cx), y, maxOf(x, cx), y + rad, bgPaint)
        }
    }

    // ---- Markieren: lange drücken nimmt ein Wort, die Griffe erweitern ----

    private val density = resources.displayMetrics.density
    /** Eine Markierung mit Griffen und Menü ist offen. */
    private var selecting = false
    /** Der Finger zieht gerade daran. */
    private var dragging = false
    private var menu: android.view.ActionMode? = null
    private var fingerX = 0f
    private var fingerY = 0f

    /** Ecke der Markierung, an der ein Griff hängt. */
    private fun handle(s: Snapshot, end: Boolean): Pair<Float, Float> =
        if (end) paddingLeft + (s.selEndCol + 1) * cellW to paddingTop + (s.selEndRow + 1) * cellH
        else paddingLeft + s.selStartCol * cellW to paddingTop + (s.selStartRow + 1) * cellH

    /** Mitte des Tropfens: außen an der Ecke, am Bildrand nach innen gedreht. */
    private fun knob(x: Float, end: Boolean): Float {
        val r = HANDLE_DP * density / 2
        return if (end) (if (x + 2 * r > width) x - r else x + r) else if (x - 2 * r < 0) x + r else x - r
    }

    private fun rowAt(y: Float) = kotlin.math.floor((y - paddingTop) / cellH).toInt().coerceIn(0, rows() - 1)
    private fun colAt(x: Float) = kotlin.math.floor((x - paddingLeft) / cellW).toInt().coerceIn(0, cols() - 1)

    /** Griff unter dem Finger: null = keiner, sonst ob es der hintere ist. */
    private fun grabbed(x: Float, y: Float): Boolean? {
        val s = snapshot?.takeIf { selecting && it.hasSelection } ?: return null
        val reach = 26 * density
        fun far(end: Boolean) = handle(s, end).let { (hx, hy) ->
            val r = HANDLE_DP * density / 2
            kotlin.math.hypot(x - knob(hx, end), y - (hy + r))
        }
        return listOf(true, false).minBy(::far).takeIf { far(it) < reach }
    }

    private val hold = Runnable {
        if (scrolling || pinched) return@Runnable
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        session?.select(Select.Word, rowAt(fingerY), colAt(fingerX))
        selecting = true
        dragging = true
        menu?.finish()
    }

    /** Am Rand weiterrollen, solange der Finger dort bleibt. */
    private val edge = object : Runnable {
        override fun run() {
            if (!dragging) return
            val up = fingerY < paddingTop + cellH
            val down = fingerY > height - paddingBottom - cellH
            if (up || down) {
                session?.scroll(if (up) 1 else -1)
                pull()
                postDelayed(this, 60)
            }
        }
    }

    // Der Finger verdeckt den Griff: gemeint ist die Zeile darüber
    private var lift = 0f
    private fun pull() { session?.select(Select.To, rowAt(fingerY - lift), colAt(fingerX)) }

    private fun endDrag() {
        removeCallbacks(hold)
        removeCallbacks(edge)
        if (!dragging) return
        dragging = false
        if (selecting) showMenu()
    }

    /** Nach neuer Ausgabe, Tippen oder Drehen kann die Markierung weg sein. */
    private fun followSelection() {
        if (!selecting) return
        // Gleich nach dem Drücken ist das neue Bild noch nicht da
        if (snapshot?.hasSelection == true) menu?.invalidateContentRect() else if (!dragging) stopSelecting()
    }

    private fun stopSelecting() {
        if (!selecting) return
        selecting = false
        dragging = false
        session?.select(Select.Clear)
        menu?.finish()
        menu = null
        invalidate()
    }

    private fun showMenu() {
        menu?.finish()
        menu = startActionMode(object : android.view.ActionMode.Callback2() {
            override fun onCreateActionMode(mode: android.view.ActionMode, m: android.view.Menu): Boolean {
                m.add(0, 1, 0, "copy")
                m.add(0, 2, 1, "select all")
                m.add(0, 3, 2, "paste")
                return true
            }
            override fun onPrepareActionMode(mode: android.view.ActionMode, m: android.view.Menu) = false
            override fun onActionItemClicked(mode: android.view.ActionMode, item: android.view.MenuItem): Boolean {
                val clips = context.getSystemService(android.content.ClipboardManager::class.java)
                when (item.itemId) {
                    1 -> session?.selected()?.let { clips?.setPrimaryClip(android.content.ClipData.newPlainText("terminal", it)) }
                    2 -> { session?.select(Select.All); return true }
                    3 -> clips?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.let(::paste)
                }
                stopSelecting()
                return true
            }
            override fun onDestroyActionMode(mode: android.view.ActionMode) { if (menu === mode) menu = null }
            override fun onGetContentRect(mode: android.view.ActionMode, view: View, out: android.graphics.Rect) {
                val s = snapshot?.takeIf { it.hasSelection } ?: return super.onGetContentRect(mode, view, out)
                val one = s.selStartRow == s.selEndRow
                out.set(
                    if (one) (paddingLeft + s.selStartCol * cellW).toInt() else 0,
                    (paddingTop + s.selStartRow * cellH).toInt().coerceIn(0, height),
                    if (one) (paddingLeft + (s.selEndCol + 1) * cellW).toInt() else width,
                    (paddingTop + (s.selEndRow + 1) * cellH + HANDLE_DP * density).toInt().coerceIn(0, height),
                )
            }
        }, android.view.ActionMode.TYPE_FLOATING)
    }

    // ---- Eingabe ----

    private fun mods(event: KeyEvent? = null) = Mods(
        ctrl = stickyCtrl || event?.isCtrlPressed == true,
        alt = stickyAlt || event?.isAltPressed == true,
        shift = event?.isShiftPressed == true,
    )

    private fun consumeMods() {
        if (stickyCtrl || stickyAlt) {
            stickyCtrl = false
            stickyAlt = false
            onModsConsumed()
        }
    }

    fun sendText(text: String) {
        stopSelecting()
        session?.write(Keys.text(text, mods()))
        consumeMods()
    }

    fun sendKey(key: Key, event: KeyEvent? = null) {
        stopSelecting()
        session?.write(Keys.key(key, mods(event), snapshot?.appCursor == true))
        consumeMods()
    }

    fun paste(text: String) {
        val t = text.replace("\r\n", "\r").replace('\n', '\r')
        val bytes = if (snapshot?.bracketedPaste == true) "\u001b[200~$t\u001b[201~" else t
        session?.write(bytes.toByteArray())
    }

    fun toggleKeyboard() {
        val open = rootWindowInsets?.let { androidx.core.view.WindowInsetsCompat.toWindowInsetsCompat(it, this) }
            ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
        if (open) context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0) else showKeyboard()
    }

    fun showKeyboard() {
        requestFocus()
        context.getSystemService(InputMethodManager::class.java)?.showSoftInput(this, 0)
    }

    /** Tastatur an- oder abgesteckt: der Bildschirmtastatur das passende Feld neu melden. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        context.getSystemService(InputMethodManager::class.java)?.restartInput(this)
    }

    override fun onCheckIsTextEditor() = true

    /** Entwurf der Tastatur, der im Terminal schon getippt ist (siehe wayland/Composing). */
    private var composing = ""

    private fun typeText(text: String) {
        text.split('\n').forEachIndexed { i, part ->
            if (i > 0) sendKey(Key.Enter)
            if (part.isNotEmpty()) sendText(part)
        }
    }

    private fun applyComposing(new: String) {
        val step = art.faeartz.kittylauncher.wayland.Composing.diff(composing, new)
        repeat(step.backspaces) { sendKey(Key.Backspace) }
        if (step.insert.isNotEmpty()) typeText(step.insert)
        composing = new
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        // Kein Passwortfeld: sonst sperren Tastaturen (z. B. Samsung) die Emoji. Ohne Vorschläge; falls die
        // Tastatur trotzdem komponiert, geht nur der Unterschied raus.
        outAttrs.inputType = art.faeartz.kittylauncher.ui.KeyboardType.raw(context)
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
        composing = ""
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                applyComposing(text.toString())
                composing = ""
                return true
            }

            override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
                applyComposing(text.toString())
                return true
            }

            override fun finishComposingText(): Boolean {
                composing = ""
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                composing = ""
                repeat(max(1, beforeLength)) { sendKey(Key.Backspace) }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                composing = ""
                if (event.action == KeyEvent.ACTION_DOWN) onKeyDown(event.keyCode, event)
                return true
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val key = when (keyCode) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> Key.Enter
            KeyEvent.KEYCODE_DEL -> Key.Backspace
            KeyEvent.KEYCODE_FORWARD_DEL -> Key.Delete
            KeyEvent.KEYCODE_TAB -> Key.Tab
            KeyEvent.KEYCODE_ESCAPE -> Key.Esc
            KeyEvent.KEYCODE_DPAD_UP -> Key.Up
            KeyEvent.KEYCODE_DPAD_DOWN -> Key.Down
            KeyEvent.KEYCODE_DPAD_LEFT -> Key.Left
            KeyEvent.KEYCODE_DPAD_RIGHT -> Key.Right
            KeyEvent.KEYCODE_MOVE_HOME -> Key.Home
            KeyEvent.KEYCODE_MOVE_END -> Key.End
            KeyEvent.KEYCODE_PAGE_UP -> Key.PageUp
            KeyEvent.KEYCODE_PAGE_DOWN -> Key.PageDown
            KeyEvent.KEYCODE_INSERT -> Key.Insert
            in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> Key.entries[Key.F1.ordinal + keyCode - KeyEvent.KEYCODE_F1]
            else -> null
        }
        if (key != null) {
            sendKey(key, event)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK) return super.onKeyDown(keyCode, event)
        // Hardware-Tastatur: Zeichen ohne Strg/Alt-Meta, die setzen wir selbst
        val cp = event.getUnicodeChar(event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv())
        if (cp > 0) {
            session?.write(Keys.text(String(Character.toChars(cp)), mods(event)))
            consumeMods()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /** Rollt um [lines] Zeilen zurück (positiv) oder vor: im Programm, wenn es das will, sonst im Verlauf. */
    private fun roll(lines: Int, x: Float, y: Float) {
        val s = snapshot ?: return
        when {
            s.mouse -> repeat(abs(lines)) { report(if (lines > 0) Keys.WHEEL_UP else Keys.WHEEL_DOWN, x, y, true) }
            s.scrollsByArrows -> repeat(abs(lines)) { session?.write(Keys.key(if (lines > 0) Key.Up else Key.Down, appCursor = s.appCursor)) }
            else -> session?.scroll(lines)
        }
    }

    private fun report(button: Int, x: Float, y: Float, pressed: Boolean) {
        Keys.mouse(button, rowAt(y), colAt(x), pressed, snapshot?.sgrMouse == true)?.let { session?.write(it) }
    }

    /** Mausrad und Touchpad. */
    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_SCROLL) return super.onGenericMotionEvent(e)
        val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
        if (v != 0f) roll(if (v > 0) max(1, (v * 3).toInt()) else minOf(-1, (v * 3).toInt()), e.x, e.y)
        return true
    }

    // ---- Touch: Tippen = Tastatur (in htop & Co. ein Klick), Ziehen = Rollen, lange drücken = Markieren, zwei Finger = Schriftgröße ----

    private var pinched = false
    private var pinchSize = 0f
    private val pinch = android.view.ScaleGestureDetector(context, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: android.view.ScaleGestureDetector): Boolean { pinchSize = shownSize; return true }
        override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
            pinchSize *= d.scaleFactor
            // In halben Schritten: jede Änderung lässt das Programm darin neu zeichnen
            TermFont.step(pinchSize).let { if (it != shownSize) chooseFontSize(it) }
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private var downY = 0f
    private var lastY = 0f
    private var scrolling = false
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        pinch.onTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_DOWN) pinched = false
        if (e.pointerCount > 1 && !dragging) { pinched = true; removeCallbacks(hold) }
        // Bis alle Finger oben sind, sonst scrollt der übrig gebliebene oder öffnet die Tastatur
        if (pinched) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = e.y; lastY = e.y; scrolling = false
                fingerX = e.x; fingerY = e.y; lift = 0f
                val end = grabbed(e.x, e.y)
                if (end != null) {
                    session?.select(if (end) Select.GrabEnd else Select.GrabStart)
                    lift = e.y - (handle(snapshot!!, end).second - cellH / 2)
                    dragging = true
                    menu?.hide(android.view.ActionMode.DEFAULT_HIDE_DURATION.toLong())
                } else postDelayed(hold, android.view.ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    val moved = rowAt(e.y - lift) != rowAt(fingerY - lift) || colAt(e.x) != colAt(fingerX)
                    fingerX = e.x; fingerY = e.y
                    if (moved) pull()
                    removeCallbacks(edge)
                    postDelayed(edge, 60)
                    return true
                }
                if (!scrolling && kotlin.math.hypot(e.x - fingerX, e.y - downY) > max(slop, cellH / 2)) { scrolling = true; removeCallbacks(hold) }
                if (scrolling) {
                    val lines = ((e.y - lastY) / cellH).toInt()
                    if (lines != 0) {
                        roll(lines, e.x, e.y)
                        lastY += lines * cellH
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                val held = dragging
                endDrag()
                when {
                    held || scrolling -> {}
                    selecting -> stopSelecting()
                    // Ein Klick für das Programm; die Tastatur kommt dort nur über ihre Taste, sonst spränge sie jedes Mal auf
                    snapshot?.mouse == true -> { performClick(); requestFocus(); report(0, e.x, e.y, true); report(0, e.x, e.y, false) }
                    else -> { performClick(); showKeyboard() }
                }
            }
            MotionEvent.ACTION_CANCEL -> endDrag()
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    companion object {
        private const val OPAQUE = 0xff000000.toInt()
        private const val LOOK_MS = 400L
        private const val HANDLE_DP = 18f
    }
}
