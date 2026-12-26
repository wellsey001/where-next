package com.wellsey.wherenext

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.WindowManager
import android.widget.ImageView
import android.widget.ScrollView
import java.io.File
import java.util.UUID

/** Ticket pictures and PDFs, copied into the app so they open with no signal. */
object Tickets {
    fun dir(ctx: Context) = File(ctx.filesDir, "tickets").apply { mkdirs() }

    fun file(ctx: Context, t: Ticket) = File(dir(ctx), t.file)

    /** Copies a picked file in. Null if it couldn't be read or isn't a picture or PDF. Call off the main thread. */
    fun copyIn(ctx: Context, uri: Uri): Ticket? = runCatching {
        val type = ctx.contentResolver.getType(uri) ?: ""
        val ext = when {
            type == "application/pdf" -> "pdf"
            type.startsWith("image/") -> type.substringAfter("/").replace("jpeg", "jpg").takeWhile { it.isLetterOrDigit() }
            else -> return null
        }
        val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "Ticket.$ext"
        val f = File(dir(ctx), "${UUID.randomUUID()}.$ext")
        ctx.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        Ticket(f.name, name)
    }.getOrNull()

    fun open(a: Activity, t: Ticket) = a.startActivity(Intent(a, TicketActivity::class.java).putExtra("file", t.file).putExtra("name", t.name))
}

/** Shows a ticket full screen, at full brightness so barcodes scan. */
class TicketActivity : Activity() {
    private var pdf: PdfRenderer? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Pal.init(this)
        window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL }
        val f = File(Tickets.dir(this), intent.getStringExtra("file") ?: "")
        val page = Page(this, intent.getStringExtra("name") ?: "Ticket") { finish() }
        val b = page.body
        val wide = resources.displayMetrics.widthPixels - dp(32)
        fun show(bmp: Bitmap) = b.addView(ImageView(this).apply {
            setImageBitmap(bmp); adjustViewBounds = true; setBackgroundColor(Color.WHITE)
        }, lp(MATCH, WRAP).top(dp(8)))
        when {
            !f.exists() -> b.addView(label("This ticket isn't on the phone any more.", 17f, Pal.sub))
            f.name.endsWith(".pdf") -> runCatching {
                val r = PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).also { pdf = it }
                for (i in 0 until minOf(r.pageCount, 20)) r.openPage(i).use { p ->
                    val scale = wide * 1.5f / p.width
                    val bmp = Bitmap.createBitmap((p.width * scale).toInt(), (p.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    show(bmp)
                }
            }.onFailure { b.addView(label("Couldn't open this PDF.", 17f, Pal.sub)) }
            else -> {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, o)
                o.inSampleSize = maxOf(1, o.outWidth / (wide * 2))
                o.inJustDecodeBounds = false
                BitmapFactory.decodeFile(f.path, o)?.let(::show) ?: b.addView(label("Couldn't open this picture.", 17f, Pal.sub))
            }
        }
        b.gravity = Gravity.CENTER_HORIZONTAL
    }

    override fun onDestroy() { pdf?.close(); super.onDestroy() }
}
