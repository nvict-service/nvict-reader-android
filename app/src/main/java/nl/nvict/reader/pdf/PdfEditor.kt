package nl.nvict.reader.pdf

import android.content.Context
import android.graphics.PointF
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Schrijft de bewerkingen (markeringen, tekst, handtekeningen, tekeningen, formulierwaarden, paginabewerkingen)
 * met PdfBox in een kopie van het document. Pdfium levert de omrekening van schermcoördinaten naar PDF-punten,
 * inclusief paginarotatie en cropbox; PdfBox schrijft.
 */
object PdfEditor {

    /** Lettertype dat de Windows-versie ook gebruikt voor toegevoegde tekst. */
    private val helvetica = PDType1Font.HELVETICA
    private const val LINE_HEIGHT = 1.25f
    private const val ASCENT = 0.78f

    /** Lettertype met brede tekenset, voor tekst die niet in Helvetica (West-Europees) past. */
    private const val UNICODE_FONT = "fonts/DejaVuSans.ttf"

    /** Afstand (genormaliseerd) van de hulppunten waarmee de richting van de pagina wordt bepaald. */
    private const val AXIS = 0.1f

    suspend fun apply(
        context: Context,
        doc: OpenDocument,
        annotations: List<Annotation>,
        out: OutputStream,
        formValues: Map<String, String> = emptyMap(),
        removedMarks: List<ExistingMark> = emptyList(),
        pageOps: PageOps? = null,
    ) {
        // 1) Alle coördinaten vooraf omrekenen via Pdfium (suspend), per annotatie
        val resolved = annotations.map { a -> a to resolve(doc, a) }

        // 2) Schrijven met PdfBox op de IO-dispatcher
        withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(doc.uri) ?: throw IOException("File not found")
            // Gemengd geheugen: grote bestanden gaan deels naar een tijdelijk bestand in plaats van het werkgeheugen
            val pdf = input.use {
                PDDocument.load(it, doc.password ?: "", MemoryUsageSetting.setupMixed(64L * 1024 * 1024))
            }
            try {
                pdf.isAllSecurityToBeRemoved = true
                // Eerst verwijderen: de indexen verwijzen naar de annotatielijst zoals die in het bestand staat
                removeMarks(pdf, removedMarks)
                if (formValues.isNotEmpty()) writeFormValues(pdf, formValues)
                val fonts = Fonts(context, pdf)
                resolved.forEach { (a, pts) ->
                    val page = pdf.getPage(a.page)
                    when (a) {
                        is Annotation.Highlight -> writeHighlight(pdf, page, a, pts)
                        is Annotation.Text -> writeText(pdf, page, a, pts, fonts)
                        is Annotation.Image -> writeImage(pdf, page, a, pts)
                        is Annotation.Ink -> writeInk(pdf, page, a, pts)
                    }
                }
                if (pageOps != null) applyPageOps(pdf, pageOps)
                pdf.save(out)
                out.flush()
            } finally {
                pdf.close()
            }
        }
    }

    private fun removeMarks(pdf: PDDocument, marks: List<ExistingMark>) {
        marks.groupBy { it.page }.forEach { (pageIndex, list) ->
            if (pageIndex !in 0 until pdf.numberOfPages) return@forEach
            val page = pdf.getPage(pageIndex)
            val annots = page.annotations.toMutableList()
            list.map { it.index }.distinct().sortedDescending().forEach { i ->
                if (i in annots.indices && annots[i] is PDAnnotationTextMarkup) annots.removeAt(i)
            }
            page.annotations = annots
        }
    }

    private fun applyPageOps(pdf: PDDocument, ops: PageOps) {
        ops.rotations.forEach { (index, degrees) ->
            if (index in 0 until pdf.numberOfPages && degrees % 360 != 0) {
                val page = pdf.getPage(index)
                page.rotation = ((page.rotation + degrees) % 360 + 360) % 360
            }
        }
        ops.deleted.sortedDescending().forEach { index ->
            // Een PDF moet minstens één pagina houden
            if (pdf.numberOfPages > 1 && index in 0 until pdf.numberOfPages) pdf.removePage(index)
        }
    }

    /**
     * Zet de ingevulde waarden in de echte formuliervelden. PdfBox maakt daarbij de weergave opnieuw aan;
     * lukt dat niet (bijvoorbeeld een ontbrekend lettertype), dan vraagt het document de viewer dat te doen.
     */
    private fun writeFormValues(pdf: PDDocument, values: Map<String, String>) {
        val form = pdf.documentCatalog.acroForm ?: return
        var needAppearances = false
        values.forEach { (name, value) ->
            val field = form.getField(name) ?: return@forEach
            try {
                when (field) {
                    is PDTextField -> field.setValue(value)
                    is PDButton -> field.setValue(value) // optiewaarde of "Off"
                    is PDChoice -> field.setValue(value)
                }
            } catch (e: Exception) {
                needAppearances = true
            }
        }
        if (needAppearances) form.setNeedAppearances(true)
    }

    /**
     * Punten in PDF-coördinaten, per annotatie de punten die de schrijver nodig heeft. Door ook hulppunten naar
     * rechts en naar beneden om te rekenen, komt alles op gedraaide pagina's in de juiste richting te staan.
     */
    private suspend fun resolve(doc: OpenDocument, a: Annotation): List<PointF> = when (a) {
        // Per rechthoek: linksboven, rechtsboven, linksonder, rechtsonder (zoals op het scherm)
        is Annotation.Highlight -> doc.toPagePoints(
            a.page,
            a.rects.flatMap { r ->
                listOf(r.left to r.top, r.right to r.top, r.left to r.bottom, r.right to r.bottom)
            },
        )
        // Beginpunt, punt naar rechts, punt naar beneden
        is Annotation.Text -> doc.toPagePoints(a.page, listOf(a.x to a.y, (a.x + AXIS) to a.y, a.x to (a.y + AXIS)))
        // Linksboven, rechtsboven, linksonder
        is Annotation.Image -> doc.toPagePoints(
            a.page,
            listOf(a.rect.left to a.rect.top, a.rect.right to a.rect.top, a.rect.left to a.rect.bottom),
        )
        is Annotation.Ink -> doc.toPagePoints(a.page, a.points.map { it.x to it.y })
    }

    private fun writeHighlight(pdf: PDDocument, page: PDPage, a: Annotation.Highlight, pts: List<PointF>) {
        if (pts.size < a.rects.size * 4 || a.rects.isEmpty()) return
        val quads = FloatArray(a.rects.size * 8)
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in a.rects.indices) {
            // Volgorde volgens Acrobat: linksboven, rechtsboven, linksonder, rechtsonder
            for (k in 0 until 4) {
                val p = pts[i * 4 + k]
                quads[i * 8 + k * 2] = p.x
                quads[i * 8 + k * 2 + 1] = p.y
                minX = min(minX, p.x); maxX = max(maxX, p.x)
                minY = min(minY, p.y); maxY = max(maxY, p.y)
            }
        }
        val annot = PDAnnotationTextMarkup(PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT)
        annot.rectangle = PDRectangle(minX, minY, maxX - minX, maxY - minY)
        annot.quadPoints = quads
        annot.color = rgb(a.color)
        annot.setPrinted(true)
        annot.contents = ""
        runCatching { annot.constructAppearances(pdf) } // weergave voor viewers die zelf geen uiterlijk maken
        // getAnnotations() is niet altijd gekoppeld aan het document; daarom de lijst expliciet terugzetten
        val list = page.annotations.toMutableList()
        list.add(annot)
        page.annotations = list
    }

    private fun writeText(pdf: PDDocument, page: PDPage, a: Annotation.Text, pts: List<PointF>, fonts: Fonts) {
        if (pts.size < 3) return
        val origin = pts[0]
        val right = unit(pts[1].x - origin.x, pts[1].y - origin.y, 1f, 0f)
        val down = unit(pts[2].x - origin.x, pts[2].y - origin.y, 0f, -1f)
        val font = fonts.forText(a.text)
        val lines = a.text.replace('\t', ' ').split('\n').map { sanitize(font, it) }
        val size = a.fontSizePt
        PDPageContentStream(pdf, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            cs.beginText()
            cs.setFont(font, size)
            cs.setNonStrokingColor(rgb(a.color))
            lines.forEachIndexed { i, line ->
                // Basislijn van regel i: vanaf het beginpunt "naar beneden" zoals de pagina wordt weergegeven
                val dist = size * ASCENT + i * size * LINE_HEIGHT
                cs.setTextMatrix(
                    Matrix(right.x, right.y, -down.x, -down.y, origin.x + down.x * dist, origin.y + down.y * dist),
                )
                if (line.isNotEmpty()) cs.showText(line)
            }
            cs.endText()
        }
    }

    private fun writeImage(pdf: PDDocument, page: PDPage, a: Annotation.Image, pts: List<PointF>) {
        if (pts.size < 3) return
        val topLeft = pts[0]
        val topRight = pts[1]
        val bottomLeft = pts[2]
        val image = LosslessFactory.createFromImage(pdf, a.bitmap)
        PDPageContentStream(pdf, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            cs.saveGraphicsState()
            // Eenheidsvierkant van de afbeelding -> het (mogelijk gedraaide) vlak op de pagina
            cs.transform(
                Matrix(
                    topRight.x - topLeft.x, topRight.y - topLeft.y,
                    topLeft.x - bottomLeft.x, topLeft.y - bottomLeft.y,
                    bottomLeft.x, bottomLeft.y,
                ),
            )
            cs.drawImage(image, 0f, 0f, 1f, 1f)
            cs.restoreGraphicsState()
        }
    }

    private fun writeInk(pdf: PDDocument, page: PDPage, a: Annotation.Ink, pts: List<PointF>) {
        if (pts.isEmpty()) return
        PDPageContentStream(pdf, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            cs.saveGraphicsState()
            cs.setStrokingColor(rgb(a.color))
            cs.setLineWidth(a.widthPt)
            cs.setLineCapStyle(1)  // rond
            cs.setLineJoinStyle(1) // rond
            cs.moveTo(pts[0].x, pts[0].y)
            if (pts.size == 1) {
                // Een enkele tik: een punt
                cs.lineTo(pts[0].x + 0.01f, pts[0].y)
            } else {
                for (i in 1 until pts.size) cs.lineTo(pts[i].x, pts[i].y)
            }
            cs.stroke()
            cs.restoreGraphicsState()
        }
    }

    /** Eenheidsvector; bij een nulvector de opgegeven standaardrichting. */
    private fun unit(x: Float, y: Float, defX: Float, defY: Float): PointF {
        val len = sqrt(x * x + y * y)
        return if (len < 1e-4f) PointF(defX, defY) else PointF(x / len, y / len)
    }

    /** Kiest per tekst het lettertype: Helvetica als alles erin past, anders een ingesloten Unicode-lettertype. */
    private class Fonts(private val context: Context, private val pdf: PDDocument) {
        private var unicode: PDFont? = null

        fun forText(text: String): PDFont {
            if (text.all { it == '\n' || it == '\t' || canEncode(helvetica, it.toString()) }) return helvetica
            unicode?.let { return it }
            return runCatching {
                context.assets.open(UNICODE_FONT).use { PDType0Font.load(pdf, it, true) }
            }.getOrNull()?.also { unicode = it } ?: helvetica
        }
    }

    private fun canEncode(font: PDFont, s: String): Boolean = runCatching { font.encode(s); true }.getOrDefault(false)

    /** Tekens die het lettertype niet kent (bijvoorbeeld emoji) worden een vraagteken. */
    private fun sanitize(font: PDFont, text: String): String = buildString {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val s = String(Character.toChars(cp))
            append(if (canEncode(font, s)) s else "?")
            i += Character.charCount(cp)
        }
    }

    private fun rgb(color: Int) = PDColor(floatArrayOf(red(color) / 255f, green(color) / 255f, blue(color) / 255f), PDDeviceRGB.INSTANCE)
    private fun red(c: Int) = (c shr 16) and 0xFF
    private fun green(c: Int) = (c shr 8) and 0xFF
    private fun blue(c: Int) = c and 0xFF
}
