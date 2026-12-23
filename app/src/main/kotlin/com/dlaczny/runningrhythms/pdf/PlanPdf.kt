package com.dlaczny.runningrhythms.pdf

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.dlaczny.runningrhythms.domain.PlanDoc
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Draws a [PlanDoc] on A4 pages: a title, the races, then each week with its workouts, steps and
 * the runner's notes. Uses the system fonts, so Polish and other accented text prints correctly.
 */
object PlanPdf {
    private const val W = 595
    private const val H = 842
    private const val M = 40f

    private fun paint(size: Float, bold: Boolean = false, italic: Boolean = false, color: Int = Color.BLACK) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = Typeface.create(Typeface.SANS_SERIF, when { bold && italic -> Typeface.BOLD_ITALIC; bold -> Typeface.BOLD; italic -> Typeface.ITALIC; else -> Typeface.NORMAL })
    }

    private val title = paint(20f, bold = true)
    private val muted = paint(10f, color = Color.DKGRAY)
    private val week = paint(12f, bold = true, color = Color.WHITE)
    private val head = paint(11f, bold = true)
    private val body = paint(10f)
    private val steps = paint(9f, color = Color.DKGRAY)
    private val note = paint(9.5f, italic = true, color = Color.rgb(0x1B, 0x5E, 0x20))
    private val footer = paint(8f, color = Color.GRAY)

    fun render(doc: PlanDoc): ByteArray {
        val pdf = PdfDocument()
        var page = 0
        var p: PdfDocument.Page? = null
        var y = 0f

        fun finish() {
            p?.let { pg ->
                val text = "${doc.footer} · ${page}"
                pg.canvas.drawText(text, M, H - 20f, footer)
                pdf.finishPage(pg)
            }
            p = null
        }
        fun newPage() {
            finish()
            page++
            p = pdf.startPage(PdfDocument.PageInfo.Builder(W, H, page).create())
            y = M
        }
        fun layout(text: String, tp: TextPaint, width: Float) =
            StaticLayout.Builder.obtain(text, 0, text.length, tp, width.toInt()).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.1f).build()
        fun draw(text: String, tp: TextPaint, indent: Float = 0f, gapAfter: Float = 2f) {
            val l = layout(text, tp, W - 2 * M - indent)
            if (y + l.height > H - 40f) newPage()
            val c = p!!.canvas
            c.save(); c.translate(M + indent, y); l.draw(c); c.restore()
            y += l.height + gapAfter
        }

        newPage()
        draw(doc.title, title, gapAfter = 4f)
        draw(doc.subtitle, muted, gapAfter = 2f)
        doc.races.forEach { draw(it, muted) }
        y += 8f

        for (wk in doc.weeks) {
            // Keep a week header with at least its first workout.
            if (y + 70f > H - 40f) newPage()
            val bar = Paint().apply { color = Color.rgb(0x2E, 0x3A, 0x59) }
            p!!.canvas.drawRoundRect(M, y, W - M, y + 20f, 4f, 4f, bar)
            p!!.canvas.drawText(wk.title, M + 8f, y + 14f, week)
            val km = "${if (wk.targetKm == Math.rint(wk.targetKm)) wk.targetKm.toLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", wk.targetKm)} km"
            p!!.canvas.drawText(km, W - M - 8f - week.measureText(km), y + 14f, week)
            y += 28f
            for (w in wk.workouts) {
                val mark = when { w.done -> "✓ "; w.skipped -> "– "; else -> "" }
                val day = w.date.substring(8) + "." + w.date.substring(5, 7) + "."
                draw("$mark${w.weekday} $day · ${w.title}", head, 0f, 1f)
                if (w.summary.isNotEmpty()) draw(w.summary, body, 10f, 1f)
                if (w.steps.isNotEmpty()) draw(w.steps, steps, 10f, 1f)
                w.note?.let { draw("${doc.noteLabel}: $it", note, 10f, 1f) }
                y += 5f
            }
            y += 6f
        }
        finish()
        val out = ByteArrayOutputStream()
        pdf.writeTo(out)
        pdf.close()
        return out.toByteArray()
    }

    /** Writes the PDF to the app's cache and returns the share intent for it. */
    fun shareIntent(context: Context, bytes: ByteArray, name: String = "running-rhythms-plan.pdf"): Intent {
        val dir = File(context.cacheDir, "pdf").apply { mkdirs() }
        val file = File(dir, name).also { it.writeBytes(bytes) }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            null,
        )
    }
}
