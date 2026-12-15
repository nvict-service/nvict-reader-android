package nl.nvict.reader.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.nvict.reader.R
import nl.nvict.reader.convert.ConvertResult
import nl.nvict.reader.convert.Converter
import nl.nvict.reader.convert.FailedFile
import nl.nvict.reader.convert.OutputKind
import nl.nvict.reader.convert.PageMode
import nl.nvict.reader.convert.SourceFile
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Voortgang van het omzetten: [done] van [total] bestanden, [label] is het bestand dat nu aan de beurt is. */
data class ConvertProgress(val done: Int, val total: Int, val label: String)

/** Toestand van het scherm "Bestanden omzetten". */
class ConvertViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx get() = getApplication<Application>()

    /** Of het scherm zichtbaar is. */
    var visible by mutableStateOf(false)
        private set

    val files = mutableStateListOf<SourceFile>()
    var output by mutableStateOf(OutputKind.PDF_SINGLE)
    var pageMode by mutableStateOf(PageMode.A4)
    var dpi by mutableStateOf(150)

    var progress by mutableStateOf<ConvertProgress?>(null)
        private set
    var result by mutableStateOf<ConvertResult?>(null)
        private set

    /** Korte melding voor de gebruiker (bijvoorbeeld overgeslagen bestanden); het scherm toont en wist hem. */
    var message by mutableStateOf<String?>(null)

    private var job: Job? = null
    private val cancelRequested = AtomicBoolean(false)

    val hasPdf: Boolean get() = files.any { it.isPdf }

    /** Toont het scherm. [typeHint] is het type dat de delende app opgaf, voor als het bestand het zelf niet zegt. */
    fun show(uris: List<Uri> = emptyList(), typeHint: String? = null) {
        visible = true
        if (uris.isNotEmpty()) add(uris, typeHint)
    }

    fun close() {
        if (progress != null) return
        visible = false
        result = null
        message = null
        files.clear()
    }

    /** Voegt bestanden toe aan de lijst; wat geen afbeelding of PDF is, wordt overgeslagen en gemeld. */
    fun add(uris: List<Uri>, typeHint: String? = null) {
        viewModelScope.launch {
            val known = files.map { it.uri }.toMutableSet()
            var skipped = 0
            val added = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    if (!known.add(uri)) return@mapNotNull null
                    val name = displayName(uri)
                    val type = runCatching { ctx.contentResolver.getType(uri) }.getOrNull()
                    val isPdf = Converter.kindOf(type, name) ?: Converter.kindOf(typeHint, name)
                    if (isPdf == null) {
                        skipped++
                        null
                    } else {
                        SourceFile(uri, name, isPdf)
                    }
                }
            }
            files.addAll(added)
            if (skipped > 0) message = ctx.resources.getQuantityString(R.plurals.convert_skipped, skipped, skipped)
        }
    }

    fun remove(file: SourceFile) {
        files.remove(file)
    }

    fun move(file: SourceFile, delta: Int) {
        val from = files.indexOf(file)
        val to = from + delta
        if (from < 0 || to !in files.indices) return
        files.add(to, files.removeAt(from))
    }

    /** Voorgestelde bestandsnaam voor "alles in één PDF". */
    fun suggestedPdfName(): String = Converter.baseName(files.firstOrNull()?.name ?: "document") + ".pdf"

    /**
     * Reden waarom er nu niet omgezet kan worden, of null als het kan. Zo krijgt de gebruiker de melding
     * voordat hij een map of bestandsnaam heeft gekozen.
     */
    fun blockedReason(): String? = when {
        files.isEmpty() -> ctx.getString(R.string.convert_no_files)
        output == OutputKind.PDF_EACH && files.all { it.isPdf } -> ctx.getString(R.string.convert_only_pdfs)
        else -> null
    }

    /** Start het omzetten naar [target]: het PDF-bestand bij "alles in één PDF", anders de gekozen map. */
    fun start(target: Uri) {
        if (job?.isActive == true) return
        val list = files.toList()
        val kind = output
        val mode = pageMode
        val resolution = dpi
        progress = ConvertProgress(0, list.size, list.firstOrNull()?.name ?: "")
        cancelRequested.set(false)
        job = viewModelScope.launch {
            // Annuleren gaat via een vlag: de converter maakt het lopende bestand netjes af en ruimt zelf op
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    Converter(
                        context = ctx,
                        isActive = { !cancelRequested.get() },
                        onProgress = { done, total, label -> progress = ConvertProgress(done, total, label) },
                    ).convert(list, kind, target, mode, resolution)
                }
            }
            runCatching { File(ctx.cacheDir, "convert").listFiles()?.forEach { it.delete() } }
            progress = null
            result = outcome.getOrElse { error ->
                ConvertResult(
                    emptyList(),
                    listOf(FailedFile("", ctx.getString(R.string.convert_err_unknown, error.message ?: ""))),
                    cancelled = false,
                )
            }
        }
    }

    fun cancel() {
        cancelRequested.set(true)
    }

    /** Sluit de uitslag; als er iets is gemaakt, is het werk klaar en gaat ook het scherm dicht. */
    fun dismissResult() {
        val done = result?.created?.isNotEmpty() == true
        result = null
        if (done) close()
    }

    private fun displayName(uri: Uri): String {
        var name: String? = null
        if (uri.scheme == "content") {
            runCatching {
                ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) name = c.getString(0)
                }
            }
        }
        return ReaderViewModel.safeFileName(name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "document")
    }
}
