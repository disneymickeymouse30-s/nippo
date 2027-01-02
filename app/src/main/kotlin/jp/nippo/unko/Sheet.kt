package jp.nippo.unko

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import jp.nippo.unko.ui.stampMinute
import java.io.File
import java.util.Locale

/** A4縦の帳票。上から順に書き足し、入りきらない分は次のページに送る。 */
class Sheet(private val title: String, private val subtitle: String) {
    class Column(val title: String, val width: Float, val right: Boolean = false)

    class Row(val cells: List<String>, val shaded: Boolean = false, val bold: Boolean = false)

    private val pages = mutableListOf<MutableList<Canvas.() -> Unit>>()
    private val createdAt = System.currentTimeMillis()
    private var y = 0f

    val pageCount get() = pages.size

    init {
        newPage()
    }

    /** 見出しと値の並び。 */
    fun stats(items: List<Pair<String, String>>) {
        val width = (RIGHT - LEFT) / items.size
        val cells = items.map { (label, value) -> text(label, width - 8, 8.5f, SUB) to text(value, width - 8, 13f) }
        place(cells.maxOf { it.first.height + it.second.height } + 22f) { top ->
            cells.forEachIndexed { i, (label, value) ->
                put(label, LEFT + i * width, top)
                put(value, LEFT + i * width, top + label.height + 2)
            }
        }
    }

    /** 表の前の見出し。見出しだけがページの終わりに残らないよう、表の始まりの分も空きを確かめる。 */
    fun heading(value: String) {
        if (y + 90 > BOTTOM) newPage()
        val t = text(value, RIGHT - LEFT, 11f, bold = true)
        place(t.height + 8f) { put(t, LEFT, it) }
    }

    fun table(columns: List<Column>, rows: List<Row>, gap: Float = 5f) {
        fun line(row: Row, size: Float, color: Int): Pair<Float, Canvas.(Float) -> Unit> {
            val cells = row.cells.mapIndexed { i, v -> text(v, columns[i].width - 2 * PAD, size, color, row.bold, columns[i].right) }
            val height = cells.maxOf { it.height } + 2 * gap
            return height to { top ->
                if (row.shaded) drawRect(LEFT, top, RIGHT, top + height, Paint().apply { this.color = SHADE })
                var x = LEFT
                cells.forEachIndexed { i, c ->
                    put(c, x + PAD, top + gap)
                    x += columns[i].width
                }
                drawLine(LEFT, top + height, RIGHT, top + height, Paint().apply { this.color = RULE; strokeWidth = 0.6f })
            }
        }
        val (headHeight, head) = line(Row(columns.map { it.title }), 8.5f, SUB)
        place(headHeight, head)
        rows.forEach {
            val (height, draw) = line(it, 9.5f, INK)
            if (y + height > BOTTOM) {
                newPage()
                place(headHeight, head)
            }
            place(height, draw)
        }
        y += 18
    }

    private fun newPage() {
        val head = text(title, 300f, 18f, bold = true)
        val sub = text(subtitle, 220f, 12f, right = true)
        pages += mutableListOf<Canvas.() -> Unit>({
            put(head, LEFT, TOP)
            put(sub, RIGHT - sub.width, TOP + head.getLineBaseline(0) - sub.getLineBaseline(0))
            drawLine(LEFT, TOP + head.height + 6, RIGHT, TOP + head.height + 6, Paint().apply { color = INK; strokeWidth = 1f })
        })
        y = TOP + head.height + 20
    }

    private fun place(height: Float, draw: Canvas.(Float) -> Unit) {
        if (y + height > BOTTOM) newPage()
        val top = y
        pages.last() += { draw(top) }
        y += height
    }

    private fun Canvas.put(t: StaticLayout, x: Float, top: Float) {
        save()
        translate(x, top)
        t.draw(this)
        restore()
    }

    private fun text(value: String, width: Float, size: Float, ink: Int = INK, bold: Boolean = false, right: Boolean = false): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            color = ink
            textLocale = Locale.JAPAN
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        return StaticLayout.Builder.obtain(value, 0, value.length, paint, width.toInt())
            .setAlignment(if (right) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(1.5f, 1f)
            .build()
    }

    fun draw(page: Int, canvas: Canvas) {
        pages[page].forEach { it(canvas) }
        val made = text("運行記録  ${stampMinute(createdAt)} 作成", 300f, 8f, SUB)
        val number = text("${page + 1} / $pageCount", 100f, 8f, SUB, right = true)
        canvas.put(made, LEFT, HEIGHT - 32f)
        canvas.put(number, RIGHT - number.width, HEIGHT - 32f)
    }

    fun writePdf(file: File) {
        val pdf = PdfDocument()
        try {
            repeat(pageCount) {
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, it + 1).create())
                draw(it, page.canvas)
                pdf.finishPage(page)
            }
            file.outputStream().use(pdf::writeTo)
        } finally {
            pdf.close()
        }
    }

    companion object {
        /** A4(1/72インチ単位)。 */
        const val WIDTH = 595
        const val HEIGHT = 842
        private const val LEFT = 40f
        private const val RIGHT = WIDTH - 40f
        private const val TOP = 40f
        private const val BOTTOM = HEIGHT - 48f
        private const val PAD = 5f
        private const val INK = 0xFF1C2B33.toInt()
        private const val SUB = 0xFF5B6870.toInt()
        private const val RULE = 0xFFCDD4D7.toInt()
        private const val SHADE = 0xFFF1F3F4.toInt()
    }
}
