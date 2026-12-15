package nl.nvict.reader.convert

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.util.Matrix
import io.legere.pdfiumandroid.api.PdfPasswordException
import nl.nvict.reader.R
import nl.nvict.reader.ReaderApp
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Waar de bestanden naar worden omgezet. */
enum class OutputKind(val extension: String, val mime: String) {
    PDF_SINGLE("pdf", "application/pdf"),
    PDF_EACH("pdf", "application/pdf"),
    JPG("jpg", "image/jpeg"),
    PNG("png", "image/png"),
    WEBP("webp", "image/webp");

    val isPdf: Boolean get() = this == PDF_SINGLE || this == PDF_EACH
}

/** Paginaformaat van een PDF die uit afbeeldingen wordt gemaakt. */
enum class PageMode { A4, A4_MARGIN, IMAGE }

/** Een bestand in de lijst: afbeelding of PDF. */
data class SourceFile(val uri: Uri, val name: String, val isPdf: Boolean)

data class CreatedFile(val uri: Uri, val name: String)

data class FailedFile(val name: String, val reason: String)

class ConvertResult(
    val created: List<CreatedFile>,
    val failed: List<FailedFile>,
    val cancelled: Boolean,
)

/** Paginaformaat en plek van de afbeelding, in punten (oorsprong linksonder). */
data class PageLayout(
    val pageWidth: Float, val pageHeight: Float,
    val x: Float, val y: Float, val width: Float, val height: Float,
)

/** Fout met een voor de gebruiker leesbare (al vertaalde) melding. */
class ConvertException(message: String) : Exception(message)

private class Cancelled : Exception()

/**
 * Bestanden omzetten: afbeeldingen naar PDF, afbeeldingen naar een ander afbeeldingsformaat en PDF-pagina's
 * naar afbeeldingen. Dezelfde regels als de Windows-versie: bestaande bestanden worden nooit overschreven en
 * een bestand dat mislukt wordt overgeslagen en na afloop met de reden gemeld.
 *
 * Afbeeldingen leest en schrijft Android zelf (JPG, PNG, BMP, GIF, WEBP en op de meeste toestellen HEIC),
 * PDF's worden gemaakt met PdfBox en gerenderd met Pdfium.
 */
class Converter(
    private val context: Context,
    private val isActive: () -> Boolean,
    private val onProgress: (done: Int, total: Int, label: String) -> Unit,
) {
    private val resolver get() = context.contentResolver
    private val created = ArrayList<CreatedFile>()
    private val failed = ArrayList<FailedFile>()

    /**
     * Zet [files] om. [target] is bij [OutputKind.PDF_SINGLE] het (al aangemaakte, lege) PDF-bestand en anders
     * de map waarin de bestanden komen. [pageMode] geldt voor afbeelding -> PDF, [dpi] voor PDF -> afbeelding.
     * Blokkerend: aanroepen vanaf een achtergrondthread.
     */
    fun convert(files: List<SourceFile>, output: OutputKind, target: Uri, pageMode: PageMode, dpi: Int): ConvertResult {
        var cancelled = false
        try {
            when (output) {
                OutputKind.PDF_SINGLE -> toSinglePdf(files, target, pageMode)
                OutputKind.PDF_EACH -> toSeparatePdfs(files, Folder(target), pageMode)
                else -> toImages(files, output, Folder(target), dpi)
            }
        } catch (e: Cancelled) {
            cancelled = true
        }
        return ConvertResult(created, failed, cancelled)
    }

    private fun tick(done: Int, total: Int, label: String) {
        if (!isActive()) throw Cancelled()
        onProgress(done, total, label)
    }

    private fun fail(name: String, error: Throwable) {
        failed += FailedFile(name, friendly(error))
    }

    // ---------------------------------------------------------------- naar PDF

    private fun toSinglePdf(files: List<SourceFile>, target: Uri, pageMode: PageMode) {
        val targetName = displayName(target) ?: "PDF"
        val sources = ArrayList<PDDocument>()
        val pdf = PDDocument(MemoryUsageSetting.setupMixed(MEMORY_LIMIT))
        var saved = false
        try {
            files.forEachIndexed { index, file ->
                tick(index, files.size, file.name)
                try {
                    if (file.isPdf) {
                        // De bron moet open blijven tot het doel is opgeslagen
                        val source = openPdf(file.uri)
                        sources += source
                        PDFMergerUtility().appendDocument(pdf, source)
                    } else {
                        addImagePage(pdf, file.uri, pageMode)
                    }
                } catch (e: Cancelled) {
                    throw e
                } catch (e: Throwable) {
                    fail(file.name, e)
                }
            }
            if (pdf.numberOfPages == 0) return
            tick(files.size, files.size, targetName)
            try {
                savePdf(pdf, target)
                saved = true
                created += CreatedFile(target, targetName)
            } catch (e: Throwable) {
                fail(targetName, e)
            }
        } finally {
            runCatching { pdf.close() }
            sources.forEach { runCatching { it.close() } }
            // Niets opgeslagen (alles mislukt of afgebroken): het lege bestand weer weghalen
            if (!saved) delete(target)
        }
    }

    private fun toSeparatePdfs(files: List<SourceFile>, folder: Folder, pageMode: PageMode) {
        files.forEachIndexed { index, file ->
            tick(index, files.size, file.name)
            if (file.isPdf) {
                failed += FailedFile(file.name, context.getString(R.string.convert_err_already_pdf))
                return@forEachIndexed
            }
            val pdf = PDDocument(MemoryUsageSetting.setupMixed(MEMORY_LIMIT))
            try {
                addImagePage(pdf, file.uri, pageMode)
                val out = folder.create(baseName(file.name), OutputKind.PDF_EACH)
                try {
                    savePdf(pdf, out.uri)
                } catch (e: Throwable) {
                    delete(out.uri)
                    throw e
                }
                created += out
            } catch (e: Throwable) {
                fail(file.name, e)
            } finally {
                runCatching { pdf.close() }
            }
        }
    }

    /** Eerst naar een tijdelijk bestand, zodat een mislukte opslag geen half bestand achterlaat. */
    private fun savePdf(pdf: PDDocument, target: Uri) {
        val dir = File(context.cacheDir, "convert").apply { mkdirs() }
        val temp = File.createTempFile("pdf", ".tmp", dir)
        try {
            pdf.save(temp)
            val out = resolver.openOutputStream(target, "wt") ?: throw FileNotFoundException()
            out.use { stream -> temp.inputStream().use { it.copyTo(stream) } }
        } finally {
            temp.delete()
        }
    }

    /**
     * Opent een PDF als bron om samen te voegen. Beveiligde PDF's worden geweigerd: de gebruiker kan ze eerst
     * openen en zonder wachtwoord opslaan.
     */
    private fun openPdf(uri: Uri): PDDocument {
        val input = resolver.openInputStream(uri) ?: throw FileNotFoundException()
        val pdf = try {
            input.use { PDDocument.load(it, "", MemoryUsageSetting.setupMixed(MEMORY_LIMIT)) }
        } catch (e: InvalidPasswordException) {
            throw ConvertException(context.getString(R.string.convert_err_protected))
        }
        if (pdf.isEncrypted) {
            pdf.close()
            throw ConvertException(context.getString(R.string.convert_err_protected))
        }
        if (pdf.numberOfPages == 0) {
            pdf.close()
            throw ConvertException(context.getString(R.string.convert_err_no_pages))
        }
        return pdf
    }

    /** Voegt de afbeelding als pagina achteraan [pdf] toe. */
    private fun addImagePage(pdf: PDDocument, uri: Uri, pageMode: PageMode) {
        val info = probe(uri)
        if (info.mime == "image/jpeg") {
            val bytes = (resolver.openInputStream(uri) ?: throw FileNotFoundException()).use { it.readBytes() }
            val header = JpegHeader.read(bytes)
            if (header != null && (header.components == 1 || header.components == 3)) {
                // De JPG gaat ongewijzigd de PDF in (geen kwaliteitsverlies, kleine PDF). Een foto die volgens
                // EXIF gedraaid moet worden, wordt op de pagina gedraaid in plaats van opnieuw ingepakt.
                val exif = runCatching { ExifInterface(ByteArrayInputStream(bytes)) }.getOrNull()
                val orientation = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) ?: 1
                val image = PDImageXObject(
                    pdf, ByteArrayInputStream(bytes), COSName.DCT_DECODE, header.width, header.height, 8,
                    if (header.components == 1) PDDeviceGray.INSTANCE else PDDeviceRGB.INSTANCE,
                )
                val turned = orientation in 5..8
                val layout = pageLayout(
                    if (turned) header.height else header.width,
                    if (turned) header.width else header.height,
                    exifDpi(exif), pageMode,
                )
                drawPage(pdf, image, layout, orientation)
                return
            }
        }
        val bitmap = decodeUpright(uri, info)
        try {
            // Foto-formaten (al met verlies ingepakt) als JPG, de rest verliesvrij en met transparantie
            val image = if (info.mime in PHOTO_MIMES && !bitmap.hasAlpha()) {
                JPEGFactory.createFromImage(pdf, bitmap, JPEG_QUALITY / 100f)
            } else {
                LosslessFactory.createFromImage(pdf, bitmap)
            }
            drawPage(pdf, image, pageLayout(bitmap.width, bitmap.height, DEFAULT_DPI, pageMode), 1)
        } finally {
            bitmap.recycle()
        }
    }

    private fun drawPage(pdf: PDDocument, image: PDImageXObject, layout: PageLayout, orientation: Int) {
        val page = PDPage(PDRectangle(layout.pageWidth, layout.pageHeight))
        pdf.addPage(page)
        PDPageContentStream(pdf, page).use { cs ->
            cs.transform(orientationMatrix(orientation, layout))
            cs.drawImage(image, 0f, 0f, 1f, 1f)
        }
    }

    // ---------------------------------------------------------------- naar afbeelding

    private fun toImages(files: List<SourceFile>, output: OutputKind, folder: Folder, dpi: Int) {
        files.forEachIndexed { index, file ->
            tick(index, files.size, file.name)
            try {
                if (file.isPdf) {
                    pdfToImages(file, index, files.size, output, folder, dpi)
                    return@forEachIndexed
                }
                val info = probe(file.uri)
                if (info.mime == output.mime) throw ConvertException(context.getString(R.string.convert_err_same_format))
                val bitmap = decodeUpright(file.uri, info)
                try {
                    writeImage(bitmap, baseName(file.name), output, folder)
                } finally {
                    bitmap.recycle()
                }
            } catch (e: Cancelled) {
                throw e
            } catch (e: Throwable) {
                fail(file.name, e)
            }
        }
    }

    private fun pdfToImages(file: SourceFile, index: Int, total: Int, output: OutputKind, folder: Folder, dpi: Int) {
        val fd = resolver.openFileDescriptor(file.uri, "r") ?: throw FileNotFoundException()
        fd.use {
            val doc = try {
                ReaderApp.instance.pdfium.newDocument(fd, null)
            } catch (e: PdfPasswordException) {
                throw ConvertException(context.getString(R.string.convert_err_protected))
            }
            doc.use {
                val count = doc.getPageCount()
                if (count <= 0) throw ConvertException(context.getString(R.string.convert_err_no_pages))
                val digits = count.toString().length
                val base = baseName(file.name)
                for (pageIndex in 0 until count) {
                    tick(index, total, context.getString(R.string.convert_progress_page, file.name, pageIndex + 1, count))
                    val page = doc.openPage(pageIndex) ?: throw IOException("Page $pageIndex cannot be loaded")
                    val bitmap = page.use {
                        var width = page.getPageWidthPoint().coerceAtLeast(1) * dpi / 72.0
                        var height = page.getPageHeightPoint().coerceAtLeast(1) * dpi / 72.0
                        // Heel grote pagina's (bouwtekeningen) iets minder scherp, zodat het geheugen niet volloopt
                        val scale = min(1.0, Math.sqrt(MAX_RENDER_PIXELS / (width * height)))
                        width *= scale
                        height *= scale
                        val w = width.roundToInt().coerceAtLeast(1)
                        val h = height.roundToInt().coerceAtLeast(1)
                        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                            page.renderPageBitmap(
                                bmp, 0, 0, w, h,
                                renderAnnot = true,
                                canvasColor = 0,
                                pageBackgroundColor = Color.WHITE,
                            )
                        }
                    }
                    try {
                        val name = if (count == 1) base else "${base}_${(pageIndex + 1).toString().padStart(digits, '0')}"
                        writeImage(bitmap, name, output, folder)
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
    }

    private fun writeImage(source: Bitmap, base: String, output: OutputKind, folder: Folder) {
        // JPG kent geen transparantie: doorzichtige delen worden wit
        val bitmap = if (output == OutputKind.JPG && source.hasAlpha()) flatten(source) else source
        val out = folder.create(base, output)
        try {
            val format = when (output) {
                OutputKind.JPG -> Bitmap.CompressFormat.JPEG
                OutputKind.PNG -> Bitmap.CompressFormat.PNG
                else -> webpFormat()
            }
            val ok = (resolver.openOutputStream(out.uri, "wt") ?: throw FileNotFoundException()).use { stream ->
                bitmap.compress(format, JPEG_QUALITY, stream)
            }
            if (!ok) throw ConvertException(context.getString(R.string.convert_err_write))
            created += out
        } catch (e: Throwable) {
            delete(out.uri)
            throw e
        } finally {
            if (bitmap !== source) bitmap.recycle()
        }
    }

    @Suppress("DEPRECATION")
    private fun webpFormat(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP

    private fun flatten(source: Bitmap): Bitmap {
        val flat = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        Canvas(flat).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, 0f, 0f, null)
        }
        return flat
    }

    // ---------------------------------------------------------------- afbeeldingen lezen

    private class ImageInfo(val mime: String, val width: Int, val height: Int)

    /** Bepaalt aan de hand van de inhoud (niet de extensie) wat voor afbeelding het is. */
    private fun probe(uri: Uri): ImageInfo {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        (resolver.openInputStream(uri) ?: throw FileNotFoundException()).use { BitmapFactory.decodeStream(it, null, options) }
        val mime = options.outMimeType
        if (mime == null || options.outWidth <= 0 || options.outHeight <= 0) {
            throw ConvertException(context.getString(R.string.convert_err_not_image))
        }
        return ImageInfo(mime.lowercase(), options.outWidth, options.outHeight)
    }

    /**
     * Leest de afbeelding en zet hem rechtop volgens de EXIF-oriëntatie. Van een bewegende GIF komt alleen het
     * eerste beeld. Een afbeelding die niet in het geheugen past, wordt op halve grootte opnieuw geprobeerd.
     */
    private fun decodeUpright(uri: Uri, info: ImageInfo): Bitmap {
        var sample = 1
        while (info.width.toLong() * info.height / (sample.toLong() * sample) > MAX_DECODE_PIXELS) sample *= 2
        // HEIC/AVIF zet Android bij het lezen zelf al rechtop
        val orientation = if (info.mime in SELF_ROTATING_MIMES) 1 else runCatching {
            resolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }
        }.getOrNull() ?: 1
        var lastError: OutOfMemoryError? = null
        repeat(3) {
            try {
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                val raw = (resolver.openInputStream(uri) ?: throw FileNotFoundException()).use {
                    BitmapFactory.decodeStream(it, null, options)
                } ?: throw ConvertException(context.getString(R.string.convert_err_not_image))
                if (orientation !in 2..8) return raw
                try {
                    return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, bitmapMatrix(orientation), true)
                } finally {
                    raw.recycle()
                }
            } catch (e: OutOfMemoryError) {
                lastError = e
                sample *= 2
            }
        }
        throw lastError ?: OutOfMemoryError()
    }

    private fun bitmapMatrix(orientation: Int) = android.graphics.Matrix().apply {
        when (orientation) {
            2 -> postScale(-1f, 1f)
            3 -> postRotate(180f)
            4 -> postScale(1f, -1f)
            5 -> { postRotate(90f); postScale(-1f, 1f) }
            6 -> postRotate(90f)
            7 -> { postRotate(-90f); postScale(-1f, 1f) }
            8 -> postRotate(-90f)
        }
    }

    private fun exifDpi(exif: ExifInterface?): Float {
        exif ?: return DEFAULT_DPI
        val resolution = exif.getAttributeDouble(ExifInterface.TAG_X_RESOLUTION, 0.0)
        val perInch = when (exif.getAttributeInt(ExifInterface.TAG_RESOLUTION_UNIT, 2)) {
            3 -> resolution * 2.54 // per centimeter
            else -> resolution
        }
        return if (perInch in 50.0..2400.0) perInch.toFloat() else DEFAULT_DPI
    }

    // ---------------------------------------------------------------- doelmap

    /**
     * De gekozen map. Houdt bij welke namen er al zijn (in de map en in deze ronde), zodat een bestaand bestand
     * nooit wordt overschreven: een dubbele naam krijgt " (2)", " (3)" enzovoort.
     */
    private inner class Folder(private val tree: Uri) {
        private val parent: Uri =
            DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        private val taken = HashSet<String>()

        init {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            runCatching {
                resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                    while (c.moveToNext()) c.getString(0)?.let { taken += it.lowercase() }
                }
            }
        }

        fun create(base: String, output: OutputKind): CreatedFile {
            var name = "$base.${output.extension}"
            var number = 2
            while (name.lowercase() in taken) {
                name = "$base ($number).${output.extension}"
                number++
            }
            taken += name.lowercase()
            val uri = DocumentsContract.createDocument(resolver, parent, output.mime, name)
                ?: throw ConvertException(context.getString(R.string.convert_err_write))
            return CreatedFile(uri, displayName(uri) ?: name)
        }
    }

    private fun delete(uri: Uri) {
        runCatching { DocumentsContract.deleteDocument(resolver, uri) }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun friendly(error: Throwable): String = when (error) {
        is ConvertException -> error.message ?: ""
        is FileNotFoundException -> context.getString(R.string.convert_err_missing)
        is SecurityException -> context.getString(R.string.convert_err_access)
        is OutOfMemoryError -> context.getString(R.string.convert_err_memory)
        else -> context.getString(R.string.convert_err_unknown, error.message ?: error.javaClass.simpleName)
    }

    companion object {
        const val A4_WIDTH_PT = 595f
        const val A4_HEIGHT_PT = 842f
        const val A4_MARGIN_PT = 28.35f // 10 mm
        const val DEFAULT_DPI = 96f
        const val JPEG_QUALITY = 90
        const val MAX_PAGE_PT = 14400f // grens van het PDF-formaat (200 inch)

        private const val MEMORY_LIMIT = 64L * 1024 * 1024
        private const val MAX_DECODE_PIXELS = 64_000_000L
        private const val MAX_RENDER_PIXELS = 40_000_000.0

        private val PHOTO_MIMES = setOf("image/jpeg", "image/webp", "image/heic", "image/heif", "image/avif")
        private val SELF_ROTATING_MIMES = setOf("image/heic", "image/heif", "image/avif")

        private val IMAGE_EXTENSIONS =
            setOf("jpg", "jpeg", "jfif", "png", "bmp", "gif", "webp", "heic", "heif", "avif")

        /** Of dit bestand (naar type of extensie) in de lijst mag: null = niet ondersteund, anders isPdf. */
        fun kindOf(mime: String?, name: String): Boolean? {
            val ext = name.substringAfterLast('.', "").lowercase()
            return when {
                mime == "application/pdf" || ext == "pdf" -> true
                mime?.startsWith("image/") == true && mime != "image/tiff" && mime != "image/svg+xml" -> false
                ext in IMAGE_EXTENSIONS -> false
                else -> null
            }
        }

        fun baseName(name: String): String {
            val base = if (name.contains('.')) name.substringBeforeLast('.') else name
            val cleaned = base
                .map { c -> if (c.isISOControl() || c in "/\\:*?\"<>|") '_' else c }
                .joinToString("")
                .trim()
                .trimStart('.')
                .take(100)
            return cleaned.ifBlank { "document" }
        }

        /**
         * [PageMode.IMAGE]: de pagina is precies zo groot als de afbeelding. [PageMode.A4] en
         * [PageMode.A4_MARGIN]: A4, staand of liggend naar de vorm van de afbeelding; de afbeelding wordt passend
         * verkleind en gecentreerd, maar nooit groter gemaakt dan zijn eigen formaat (kleine plaatjes worden niet
         * korrelig opgeblazen).
         */
        fun pageLayout(widthPx: Int, heightPx: Int, dpi: Float, mode: PageMode): PageLayout {
            var width = widthPx * 72f / dpi
            var height = heightPx * 72f / dpi
            if (mode == PageMode.IMAGE) {
                val scale = min(1f, MAX_PAGE_PT / max(width, height))
                width = max(width * scale, 3f)
                height = max(height * scale, 3f)
                return PageLayout(width, height, 0f, 0f, width, height)
            }
            val landscape = width > height
            val pageW = if (landscape) A4_HEIGHT_PT else A4_WIDTH_PT
            val pageH = if (landscape) A4_WIDTH_PT else A4_HEIGHT_PT
            val margin = if (mode == PageMode.A4_MARGIN) A4_MARGIN_PT else 0f
            val scale = min(min((pageW - 2 * margin) / width, (pageH - 2 * margin) / height), 1f)
            width *= scale
            height *= scale
            return PageLayout(pageW, pageH, (pageW - width) / 2, (pageH - height) / 2, width, height)
        }

        /**
         * Matrix die het eenheidsvierkant van de (ongedraaid opgeslagen) afbeelding op zijn plek op de pagina
         * zet, rechtop volgens de EXIF-oriëntatie (1-8).
         */
        fun orientationMatrix(orientation: Int, l: PageLayout): Matrix {
            // u = u0 + us*s + ut*t en v = v0 + vs*s + vt*t, met (s,t) in de afbeelding en (u,v) op de pagina (0..1)
            val c = when (orientation) {
                2 -> floatArrayOf(-1f, 0f, 1f, 0f, 1f, 0f)
                3 -> floatArrayOf(-1f, 0f, 1f, 0f, -1f, 1f)
                4 -> floatArrayOf(1f, 0f, 0f, 0f, -1f, 1f)
                5 -> floatArrayOf(0f, -1f, 1f, -1f, 0f, 1f)
                6 -> floatArrayOf(0f, 1f, 0f, -1f, 0f, 1f)
                7 -> floatArrayOf(0f, 1f, 0f, 1f, 0f, 0f)
                8 -> floatArrayOf(0f, -1f, 1f, 1f, 0f, 0f)
                else -> floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f)
            }
            return Matrix(
                l.width * c[0], l.height * c[3],
                l.width * c[1], l.height * c[4],
                l.x + l.width * c[2], l.y + l.height * c[5],
            )
        }
    }
}

/** Breedte, hoogte en aantal kleurkanalen uit de kop van een JPG-bestand. */
class JpegHeader(val width: Int, val height: Int, val components: Int) {
    companion object {
        fun read(data: ByteArray): JpegHeader? {
            fun u8(i: Int) = data[i].toInt() and 0xFF
            if (data.size < 4 || u8(0) != 0xFF || u8(1) != 0xD8) return null
            var i = 2
            while (i + 9 < data.size) {
                if (u8(i) != 0xFF) return null
                val marker = u8(i + 1)
                if (marker == 0xFF) { i++; continue } // opvulling
                if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) { i += 2; continue }
                val length = (u8(i + 2) shl 8) or u8(i + 3)
                // SOF0..SOF15, behalve DHT (C4), JPG (C8) en DAC (CC)
                if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                    if (marker > 0xC2) return null // alleen gewone en progressieve JPG's kunnen zo de PDF in
                    if (u8(i + 4) != 8) return null // alleen 8 bits per kanaal
                    val height = (u8(i + 5) shl 8) or u8(i + 6)
                    val width = (u8(i + 7) shl 8) or u8(i + 8)
                    if (width <= 0 || height <= 0) return null
                    return JpegHeader(width, height, u8(i + 9))
                }
                if (marker == 0xDA || length < 2) return null
                i += 2 + length
            }
            return null
        }
    }
}
