package com.wellsey.wherenext

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate
import java.time.LocalTime

/** Colours borrowed from British road signs: green main-road signs, white lettering, yellow numbers. */
object Pal {
    var dark = false
        private set
    /** The accent picked for every app in Knock-Off, or 0. */
    private var picked = 0

    fun init(ctx: Context) {
        dark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        picked = Suite.accent(ctx)
    }

    val bg get() = if (dark) 0xFF0E1512.toInt() else 0xFFEDF2EF.toInt()
    val card get() = if (dark) 0xFF19231E.toInt() else Color.WHITE
    val field get() = if (dark) 0xFF24302A.toInt() else 0xFFE2EAE5.toInt()
    val text get() = if (dark) 0xFFECF3EF.toInt() else 0xFF11201A.toInt()
    val sub get() = if (dark) 0xFFA6B8AF.toInt() else 0xFF4E6058.toInt()
    val line get() = if (dark) 0xFF33433B.toInt() else 0xFFC9D5CE.toInt()
    val accent get() = if (picked != 0) Suite.tuned(picked, dark) else if (dark) 0xFF5FD39B.toInt() else 0xFF00703C.toInt()
    val onAccent get() = if (dark) 0xFF07150E.toInt() else Color.WHITE
    /** The big "next" sign stays dark enough for white lettering in both modes. */
    val sign get() = if (picked != 0) Suite.tuned(picked, false) else 0xFF00643A.toInt()
    val yellow = 0xFFFFD21F.toInt()
    val danger get() = if (dark) 0xFFFF8A80.toInt() else 0xFFB3261E.toInt()
}

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
fun LinearLayout.LayoutParams.top(v: Int) = apply { topMargin = v }
fun Context.hbox() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
fun Context.vbox() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun View.pad(l: Int, t: Int, r: Int, b: Int) = setPadding(context.dp(l), context.dp(t), context.dp(r), context.dp(b))

enum class Font(val res: Int) { REGULAR(R.font.overpass_regular), BOLD(R.font.overpass_bold), HEAVY(R.font.overpass_heavy) }

private val faces = HashMap<Font, Typeface>()
fun Context.face(f: Font): Typeface = faces.getOrPut(f) { resources.getFont(f.res) }

fun Context.label(s: CharSequence, size: Float, color: Int = Pal.text, font: Font = Font.REGULAR, lines: Int = 0) = TextView(this).apply {
    text = s
    textSize = size
    typeface = face(font)
    setTextColor(color)
    if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
}

fun rounded(color: Int, radius: Int, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius.toFloat()
    if (stroke > 0) setStroke(stroke, strokeColor)
}

/** Touch ripple, clipped to a rounded shape. */
fun View.press(radius: Int, light: Boolean = Pal.dark, onClick: () -> Unit) {
    foreground = RippleDrawable(ColorStateList.valueOf(if (light) 0x33FFFFFF else 0x1F000000), null, rounded(Color.WHITE, radius))
    isClickable = true
    isFocusable = true
    setOnClickListener { onClick() }
}

class Button(ctx: Context, s: String, icon: Icon.Kind?, back: Int, fore: Int, small: Boolean, onClick: () -> Unit) : LinearLayout(ctx) {
    init {
        gravity = Gravity.CENTER
        val r = ctx.dp(10)
        background = rounded(back, r)
        minimumHeight = ctx.dp(if (small) 44 else 54)
        pad(if (small) 14 else 20, 6, if (small) 16 else 20, 6)
        if (icon != null) addView(Icon(ctx, icon, fore), lp(ctx.dp(20), ctx.dp(20)).apply { marginEnd = ctx.dp(8) })
        addView(ctx.label(s, if (small) 15f else 17f, fore, Font.BOLD, 1))
        contentDescription = s
        press(r, light = fore == Color.WHITE, onClick)
    }
}

fun Context.primary(s: String, icon: Icon.Kind? = null, small: Boolean = false, onClick: () -> Unit) =
    Button(this, s, icon, Pal.accent, Pal.onAccent, small, onClick)

fun Context.quiet(s: String, icon: Icon.Kind? = null, small: Boolean = false, onClick: () -> Unit) =
    Button(this, s, icon, Pal.field, Pal.text, small, onClick)

/** Line icons on a 24-unit grid. */
class Icon(ctx: Context, private val kind: Kind, private val color: Int) : View(ctx) {
    enum class Kind { PLUS, BACK, GEAR, EDIT, ROUTE, DOWN, TICK, CLOSE, SEARCH, HOME, SHARE, BAG, TICKET, MAP, MORE, IMPORT, CLOUD, IDEA }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = this@Icon.color
    }

    private fun Canvas.lines(vararg p: Float) {
        val path = Path().apply { moveTo(p[0], p[1]) }
        for (i in 2 until p.size step 2) path.lineTo(p[i], p[i + 1])
        drawPath(path, paint)
    }

    override fun onDraw(c: Canvas) {
        val s = minOf(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom) / 24f
        c.translate((width - 24 * s) / 2, (height - 24 * s) / 2)
        c.scale(s, s)
        when (kind) {
            Kind.PLUS -> { c.lines(12f, 5f, 12f, 19f); c.lines(5f, 12f, 19f, 12f) }
            Kind.BACK -> c.lines(15f, 5f, 8f, 12f, 15f, 19f)
            Kind.DOWN -> c.lines(6f, 9f, 12f, 15f, 18f, 9f)
            Kind.TICK -> c.lines(5f, 12.5f, 10f, 17.5f, 19f, 7f)
            Kind.CLOSE -> { c.lines(6f, 6f, 18f, 18f); c.lines(18f, 6f, 6f, 18f) }
            Kind.SEARCH -> { c.drawCircle(10.5f, 10.5f, 6f, paint); c.lines(15f, 15f, 20f, 20f) }
            Kind.EDIT -> { c.lines(4f, 20f, 5f, 15.5f, 16f, 4.5f, 19.5f, 8f, 8.5f, 19f, 4f, 20f); c.lines(13.5f, 7f, 17f, 10.5f) }
            // A right turn, like a junction sign
            Kind.ROUTE -> { c.lines(6f, 20f, 6f, 11f, 9f, 8f, 19f, 8f); c.lines(15f, 4f, 19f, 8f, 15f, 12f) }
            Kind.HOME -> { c.lines(4f, 11f, 12f, 4f, 20f, 11f); c.lines(6.5f, 9.5f, 6.5f, 20f, 17.5f, 20f, 17.5f, 9.5f); c.lines(10f, 20f, 10f, 14f, 14f, 14f, 14f, 20f) }
            Kind.SHARE -> { c.drawCircle(6f, 12f, 2.6f, paint); c.drawCircle(18f, 6f, 2.6f, paint); c.drawCircle(18f, 18f, 2.6f, paint)
                c.lines(8.3f, 10.8f, 15.7f, 7.2f); c.lines(8.3f, 13.2f, 15.7f, 16.8f) }
            Kind.BAG -> { c.drawRoundRect(4f, 8f, 20f, 20f, 2.5f, 2.5f, paint); c.lines(9f, 8f, 9f, 5f, 15f, 5f, 15f, 8f); c.lines(4f, 13f, 20f, 13f) }
            Kind.TICKET -> { c.lines(4f, 7f, 20f, 7f, 20f, 10f); c.lines(20f, 14f, 20f, 17f, 4f, 17f, 4f, 14f); c.lines(4f, 10f, 4f, 7f)
                c.drawArc(2f, 10f, 6f, 14f, -90f, 180f, false, paint); c.drawArc(18f, 10f, 22f, 14f, 90f, 180f, false, paint); c.lines(14f, 7.5f, 14f, 16.5f) }
            Kind.MAP -> { c.lines(4f, 6f, 9f, 4f, 15f, 6f, 20f, 4f, 20f, 18f, 15f, 20f, 9f, 18f, 4f, 20f, 4f, 6f); c.lines(9f, 4f, 9f, 18f); c.lines(15f, 6f, 15f, 20f) }
            Kind.MORE -> { paint.style = Paint.Style.FILL; for (x in listOf(6f, 12f, 18f)) c.drawCircle(x, 12f, 1.8f, paint); paint.style = Paint.Style.STROKE }
            Kind.IMPORT -> { c.lines(12f, 4f, 12f, 15f); c.lines(7.5f, 10.5f, 12f, 15f, 16.5f, 10.5f); c.lines(4f, 15f, 4f, 20f, 20f, 20f, 20f, 15f) }
            Kind.CLOUD -> { c.drawArc(4f, 9f, 12f, 17f, 90f, 180f, false, paint); c.drawArc(8f, 5f, 17f, 14f, 180f, 160f, false, paint)
                c.drawArc(13f, 9f, 21f, 17f, -90f, 180f, false, paint); c.lines(8f, 17f, 17f, 17f) }
            Kind.IDEA -> { c.drawCircle(12f, 10f, 5.5f, paint); c.lines(9.5f, 17.5f, 14.5f, 17.5f); c.lines(10.5f, 20.5f, 13.5f, 20.5f); c.lines(10f, 15f, 10f, 17.5f); c.lines(14f, 15f, 14f, 17.5f) }
            Kind.GEAR -> {
                for (y in listOf(7f to 15f, 17f to 9f)) {
                    c.lines(4f, y.first, y.second - 2.6f, y.first)
                    c.lines(y.second + 2.6f, y.first, 20f, y.first)
                    c.drawCircle(y.second, y.first, 2.6f, paint)
                }
            }
        }
    }
}

fun Context.iconButton(kind: Icon.Kind, name: String, color: Int = Pal.text, onClick: () -> Unit) = Icon(this, kind, color).apply {
    contentDescription = name
    layoutParams = lp(dp(48), dp(48))
    pad(12, 12, 12, 12)
    press(dp(24), onClick = onClick)
}

/** A screen with a back button and title, a scrolling body, and room at the bottom for the main button. */
class Page(a: Activity, title: String, onBack: () -> Unit) {
    val body = a.vbox().apply { pad(16, 4, 16, 28) }
    val foot = a.hbox().apply { pad(16, 8, 16, 12) }
    val scroll = ScrollView(a).apply { addView(body); isFillViewport = true }

    init {
        val bar = a.hbox().apply {
            pad(4, 6, 16, 2)
            addView(a.iconButton(Icon.Kind.BACK, "Back", onClick = onBack))
            addView(a.label(title, 22f, font = Font.HEAVY, lines = 1), lp(0, WRAP, 1f).apply { marginStart = a.dp(4) })
        }
        a.setContentView(a.vbox().apply {
            setBackgroundColor(Pal.bg)
            addView(bar)
            addView(scroll, lp(MATCH, 0, 1f))
            addView(foot)
        })
    }
}

fun Context.heading(s: String) = label(s, 15f, Pal.sub, Font.BOLD).apply { pad(2, 20, 0, 6) }

fun Context.field(hint: String, value: String = "", multi: Boolean = false) = EditText(this).apply {
    setText(value)
    this.hint = hint
    textSize = 18f
    typeface = face(Font.REGULAR)
    setTextColor(Pal.text)
    setHintTextColor(Pal.sub)
    background = rounded(Pal.card, dp(10), dp(1), Pal.line)
    pad(14, 13, 14, 13)
    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
        if (multi) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0
    if (multi) { minLines = 2; gravity = Gravity.TOP }
}

/** A tappable box showing a chosen value, such as a date. */
fun Context.choice(name: String, value: String, onClick: () -> Unit): LinearLayout = vbox().apply {
    background = rounded(Pal.card, dp(10), dp(1), Pal.line)
    pad(14, 9, 14, 9)
    addView(label(name, 13f, Pal.sub, lines = 1))
    addView(label(value, 18f, font = Font.BOLD, lines = 2))
    contentDescription = "$name, $value"
    press(dp(10), onClick = onClick)
}

fun Activity.pickDate(start: LocalDate, min: LocalDate? = null, max: LocalDate? = null, done: (LocalDate) -> Unit) {
    hideKeyboard()
    fun ms(d: LocalDate) = d.atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    DatePickerDialog(this, { _, y, m, d -> done(LocalDate.of(y, m + 1, d)) }, start.year, start.monthValue - 1, start.dayOfMonth).apply {
        if (min != null) datePicker.minDate = ms(min)
        if (max != null) datePicker.maxDate = ms(max)
    }.show()
}

fun Activity.pickTime(start: LocalTime, done: (LocalTime) -> Unit) {
    hideKeyboard()
    TimePickerDialog(this, { _, h, m -> done(LocalTime.of(h, m)) }, start.hour, start.minute, DateFormat.is24HourFormat(this)).show()
}

fun Activity.pickOne(title: String, options: List<String>, chosen: Int, done: (Int) -> Unit) {
    hideKeyboard()
    AlertDialog.Builder(this).setTitle(title)
        .setSingleChoiceItems(options.toTypedArray(), chosen) { d, i -> d.dismiss(); done(i) }
        .setNegativeButton("Cancel", null).show()
}

fun Activity.ask(title: String, message: String, yes: String, no: String = "Cancel", done: () -> Unit) {
    AlertDialog.Builder(this).setTitle(title).setMessage(message)
        .setPositiveButton(yes) { _, _ -> done() }.setNegativeButton(no, null).show()
}

fun Activity.hideKeyboard() {
    val v = currentFocus ?: return
    getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0)
    v.clearFocus()
}

/** The "next" sign: a green panel with the white inset border of a road sign. */
class SignPanel(ctx: Context) : LinearLayout(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = ctx.dp(2).toFloat() }
    private val box = RectF()

    init {
        orientation = VERTICAL
        background = rounded(Pal.sign, ctx.dp(16))
        setWillNotDraw(false)
        pad(20, 17, 20, 18)
    }

    override fun onDraw(c: Canvas) {
        val i = context.dp(5).toFloat()
        box.set(i, i, width - i, height - i)
        c.drawRoundRect(box, context.dp(11).toFloat(), context.dp(11).toFloat(), paint)
    }
}

/** A map picture with a pin on it. */
class MapCard(ctx: Context) : FrameLayout(ctx) {
    private val image = android.widget.ImageView(ctx).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP }
    private val pin = object : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val r = w * 0.42f
            p.color = 0xFF00643A.toInt()
            c.drawPath(Path().apply { moveTo(w / 2 - r * 0.8f, r * 1.6f); lineTo(w / 2, height.toFloat()); lineTo(w / 2 + r * 0.8f, r * 1.6f); close() }, p)
            c.drawCircle(w / 2, r + 1, r, p)
            p.color = Color.WHITE
            c.drawCircle(w / 2, r + 1, r * 0.42f, p)
        }
    }
    private val credit = ctx.label("© OpenStreetMap contributors", 10f, 0xFF333333.toInt()).apply { setBackgroundColor(0xCCFFFFFF.toInt()); pad(5, 1, 5, 1) }

    init {
        background = rounded(Pal.field, ctx.dp(10))
        clipToOutline = true
        addView(image, LayoutParams(MATCH, MATCH))
        addView(pin, LayoutParams(ctx.dp(30), ctx.dp(40), Gravity.CENTER).apply { bottomMargin = ctx.dp(40) })
        addView(credit, LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END))
        visibility = GONE
    }

    fun load(lat: Double, lon: Double) {
        val w = resources.displayMetrics.widthPixels - context.dp(32)
        val h = context.dp(150)
        Thread {
            val m = Places.map(context.applicationContext, lat, lon, w, h) ?: return@Thread
            post {
                image.setImageBitmap(m.image)
                pin.visibility = if (m.fromGoogle) GONE else VISIBLE
                credit.visibility = pin.visibility
                visibility = VISIBLE
            }
        }.start()
    }
}

/** A small button that can be switched on, in a row of others. */
fun Context.chip(s: String, on: Boolean, onClick: () -> Unit) = label(s, 15f, if (on) Pal.onAccent else Pal.text, Font.BOLD, 1).apply {
    background = rounded(if (on) Pal.accent else Pal.field, dp(10))
    gravity = Gravity.CENTER
    minHeight = dp(44)
    pad(14, 4, 14, 4)
    isSelected = on
    press(dp(10), light = on || Pal.dark, onClick)
}

/**
 * Type a place, see matches underneath, tap one. For plans it also has buttons for kinds of place, and a choice
 * of looking near you or near the trip. [trip] is the trip's name and position, or null when picking a destination.
 */
class PlaceSearch(
    private val a: Activity,
    hint: String,
    private val towns: Boolean,
    private val trip: Pair<String, Pair<Double, Double>?>?,
    private val askLocation: () -> Unit,
    private val onPick: (Place) -> Unit,
) : LinearLayout(a) {
    val input = a.field(hint)
    private val nearRow = a.hbox()
    private val kinds = a.hbox()
    private val results = a.vbox()
    private val note = a.label("", 15f, Pal.sub).apply { pad(4, 10, 4, 0); visibility = GONE }
    private var round = 0
    private var session = Places.newSession()
    private val run = Runnable { search() }

    private var me: Pair<Double, Double>? = null
    private var finding = false
    /** Looking near you rather than near the trip. Once chosen, it stays chosen for this plan. */
    var useMe = trip?.second == null
        private set
    private var chose = false
    private var kind: Kind? = null

    init {
        orientation = VERTICAL
        input.setSingleLine()
        addView(input, lp(MATCH, WRAP))
        if (!towns) {
            fun strip(row: LinearLayout) = android.widget.HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(row) }
            addView(strip(kinds), lp(MATCH, WRAP).top(a.dp(8)))
            addView(strip(nearRow), lp(MATCH, WRAP).top(a.dp(8)))
            drawChips()
            locate(false)
        }
        addView(note)
        addView(results)
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (s.isNullOrEmpty() && kind != null) return
                if (kind != null) { kind = null; drawChips() }
                again()
            }
        })
    }

    /** Starts off looking near you, because that was chosen a moment ago. */
    fun nearMe() { useMe = true; chose = true; drawChips() }

    /** Cancels the lookup that filling in the box would start. */
    fun quiet() {
        round++
        removeCallbacks(run)
        results.removeAllViews()
        say(null)
    }

    val typed get() = input.text.toString().trim()

    private fun say(s: String?) { note.text = s ?: ""; note.visibility = if (s == null) GONE else VISIBLE }

    private fun centre() = if (useMe) me else trip?.second

    private fun again() {
        round++
        removeCallbacks(run)
        if (kind == null && typed.length < 3) { results.removeAllViews(); say(null) } else postDelayed(run, if (kind != null) 0 else 400)
    }

    private fun drawChips() {
        kinds.removeAllViews()
        for (k in Kind.entries.filter { it.button }) kinds.addView(a.chip(k.label, k == kind) {
            kind = if (kind == k) null else k
            input.setText("")
            a.hideKeyboard()
            results.removeAllViews()
            drawChips()
            again()
        }, lp(WRAP, WRAP).apply { marginEnd = a.dp(8) })
        nearRow.removeAllViews()
        nearRow.addView(a.chip("Near me", useMe && Here.allowed(a)) {
            useMe = true; chose = true
            drawChips()
            if (Here.allowed(a)) locate(true) else askLocation()
        }, lp(WRAP, WRAP).apply { marginEnd = a.dp(8) })
        if (trip?.second != null) nearRow.addView(a.chip("Near ${trip.first}", !useMe) { useMe = false; chose = true; drawChips(); again() })
    }

    /** Finds the phone. If you're already where the trip is, "near me" becomes the usual choice. */
    fun locate(chosen: Boolean) {
        if (!Here.allowed(a)) { drawChips(); if (chosen) say("Location is off for this app. You can allow it in Settings."); return }
        if (me != null) { if (chosen) again(); return }
        if (finding) return
        finding = true
        if (chosen) say("Finding where you are…")
        Here.find(a.applicationContext) { found ->
            finding = false
            me = found
            val at = trip?.second
            if (!chosen && !chose && found != null && at != null && Rank.km(found, at.first, at.second) <= Rank.NEAR) useMe = true
            drawChips()
            if (chosen && found == null) say("Couldn't find where you are. Check location is on for your phone.")
            else if (useMe || chosen) again()
        }
    }

    private fun search() {
        // Wait for the phone's position rather than searching in the wrong place; finding it starts this again
        if (useMe && me == null && finding) return say("Finding where you are…")
        val mine = ++round
        val q = typed
        val k = kind
        val from = centre()
        val mineIsMe = useMe
        if (results.childCount == 0) say("Looking…")
        Thread {
            val app = a.applicationContext
            val found = if (k != null) Places.nearby(app, k, from) else Places.search(app, q, from, session, towns)
            post {
                if (mine != round) return@post
                say(found.note)
                results.removeAllViews()
                for (p in found.places) results.addView(row(p, found.from, mineIsMe && found.from == from), lp(MATCH, WRAP).top(a.dp(6)))
            }
        }.start()
    }

    private fun row(p: Place, from: Pair<Double, Double>?, isMe: Boolean) = a.vbox().apply {
        background = rounded(Pal.card, a.dp(10))
        minimumHeight = a.dp(52)
        gravity = Gravity.CENTER_VERTICAL
        pad(14, 9, 14, 9)
        addView(a.label(p.name, 17f, font = Font.BOLD, lines = 2))
        if (p.address.isNotBlank()) addView(a.label(p.address, 14f, Pal.sub, lines = 2))
        if (isMe && from != null && p.lat != null) {
            val km = Rank.km(from, p)
            if (km < 500) addView(a.label("${Rank.distance(km, Here.miles(a))} away", 14f, Pal.accent, Font.BOLD, 1))
        }
        press(a.dp(10)) {
            val mine = ++round
            a.hideKeyboard()
            say("Getting the address…")
            Thread {
                val full = Places.resolve(a.applicationContext, p, session)
                post { if (mine == round) { session = Places.newSession(); say(null); results.removeAllViews(); onPick(full) } }
            }.start()
        }
    }
}
