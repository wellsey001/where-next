package com.wellsey.wherenext

import android.app.Activity
import android.graphics.Paint
import android.os.Bundle
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout

/** What to take on a trip. You're reminded the evening before you go if anything isn't ticked. */
class PackingActivity : Activity() {
    private lateinit var tripId: String
    private lateinit var list: LinearLayout
    private lateinit var ideas: LinearLayout

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Pal.init(this)
        val t = Store.trip(this, intent.getStringExtra("trip")) ?: return finish()
        tripId = t.id
        val page = Page(this, "Packing for ${t.name}") { finish() }
        val add = field("Add something to pack").apply {
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { v, _, _ -> add(v.text.toString()); v.text = ""; true }
        }
        page.body.addView(hbox().apply {
            addView(add, lp(0, WRAP, 1f))
            addView(iconButton(Icon.Kind.PLUS, "Add", Pal.accent) { add(add.text.toString()); add.setText("") })
        }, lp(MATCH, WRAP).top(dp(6)))
        list = vbox()
        page.body.addView(list, lp(MATCH, WRAP).top(dp(8)))
        page.body.addView(heading("Ideas"))
        ideas = vbox()
        page.body.addView(ideas)
        page.body.addView(label(if (Prefs(this).packOn) "If anything's not ticked, you'll get a reminder at 7pm the evening before you go."
            else "The evening-before reminder is off in Settings.", 14f, Pal.sub).apply { pad(2, 18, 0, 0) })
        draw()
    }

    private fun trip() = Store.trip(this, tripId)

    private fun save(items: List<Pack>) { trip()?.let { Store.save(this, it.copy(packing = items)) }; draw() }

    private fun add(text: String) {
        val t = trip() ?: return
        val clean = text.trim()
        if (clean.isEmpty() || t.packing.any { it.text.equals(clean, true) }) return
        save(t.packing + Pack(Store.newId(), clean.replaceFirstChar { it.uppercase() }))
    }

    private fun draw() {
        val t = trip() ?: return finish()
        list.removeAllViews()
        if (t.packing.isEmpty()) list.addView(label("Nothing yet. Type above, or tap an idea below.", 16f, Pal.sub).apply { pad(2, 6, 0, 0) })
        val left = t.packing.count { !it.done }
        if (t.packing.isNotEmpty()) list.addView(label(if (left == 0) "All packed." else "$left of ${t.packing.size} still to pack", 15f, Pal.sub, Font.BOLD)
            .apply { pad(2, 4, 0, 4) })
        for (p in t.packing.sortedBy { it.done }) list.addView(row(p), lp(MATCH, WRAP).top(dp(6)))

        ideas.removeAllViews()
        val have = t.packing.map { it.text.lowercase() }.toSet()
        val row = FlowRow(this)
        for (i in IDEAS.filter { it.lowercase() !in have }) row.addView(chip(i, false) { add(i) })
        ideas.addView(row, lp(MATCH, WRAP))
    }

    private fun row(p: Pack) = hbox().apply {
        background = rounded(Pal.card, dp(10))
        pad(14, 4, 4, 4)
        addView(label(p.text, 18f, if (p.done) Pal.sub else Pal.text).apply {
            if (p.done) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        }, lp(0, WRAP, 1f))
        addView(iconButton(Icon.Kind.CLOSE, "Remove ${p.text}", Pal.sub) { trip()?.let { t -> save(t.packing.filter { it.id != p.id }) } })
        val ring = FrameLayout(context).apply {
            background = if (p.done) rounded(Pal.accent, dp(15)) else rounded(0, dp(15), dp(2), Pal.sub)
            if (p.done) addView(Icon(context, Icon.Kind.TICK, Pal.onAccent), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        }
        addView(FrameLayout(context).apply { addView(ring, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)) }, lp(dp(48), dp(48)))
        contentDescription = if (p.done) "${p.text}, packed" else "${p.text}, not packed"
        press(dp(10)) { trip()?.let { t -> save(t.packing.map { if (it.id == p.id) it.copy(done = !it.done) else it }) } }
    }

    companion object {
        val IDEAS = listOf("Passport", "Tickets", "Phone charger", "Plug adaptor", "Wallet", "Keys", "Toothbrush", "Toiletries",
            "Medication", "Glasses", "Headphones", "Power bank", "Umbrella", "Coat", "Swimwear", "Sun cream", "Pyjamas",
            "Underwear", "Socks", "Travel insurance", "Driving licence", "Euros")
    }
}

/** Lays chips out in rows, wrapping onto the next line. */
class FlowRow(ctx: android.content.Context) : android.view.ViewGroup(ctx) {
    private val gap = ctx.dp(8)

    override fun onMeasure(w: Int, h: Int) {
        val max = MeasureSpec.getSize(w) - paddingLeft - paddingRight
        var x = 0; var y = 0; var line = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            c.measure(MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
            if (x > 0 && x + c.measuredWidth > max) { x = 0; y += line + gap; line = 0 }
            x += c.measuredWidth + gap
            line = maxOf(line, c.measuredHeight)
        }
        setMeasuredDimension(MeasureSpec.getSize(w), y + line + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val max = r - l - paddingLeft - paddingRight
        var x = 0; var y = 0; var line = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (x > 0 && x + c.measuredWidth > max) { x = 0; y += line + gap; line = 0 }
            c.layout(paddingLeft + x, paddingTop + y, paddingLeft + x + c.measuredWidth, paddingTop + y + c.measuredHeight)
            x += c.measuredWidth + gap
            line = maxOf(line, c.measuredHeight)
        }
    }
}
