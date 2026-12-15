package nl.nvict.reader.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import nl.nvict.reader.R
import nl.nvict.reader.convert.ConvertResult
import nl.nvict.reader.convert.OutputKind
import nl.nvict.reader.convert.PageMode
import nl.nvict.reader.convert.SourceFile

/**
 * Scherm "Bestanden omzetten": lijst met afbeeldingen en PDF's plus de keuze waar ze naar omgezet worden.
 * Het omzetten zelf doet [nl.nvict.reader.convert.Converter], aangestuurd door [ConvertViewModel].
 * [onOpenPdf] opent een gemaakte PDF in de lezer.
 */
@Composable
fun ConvertScreen(cvm: ConvertViewModel, onOpenPdf: (Uri) -> Unit) {
    val context = LocalContext.current

    val addFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) cvm.add(uris)
    }
    val createPdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) cvm.start(uri)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) cvm.start(uri)
    }

    cvm.message?.let { text ->
        LaunchedEffect(text) {
            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
            cvm.message = null
        }
    }

    Dialog(
        onDismissRequest = { cvm.close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(end = 12.dp)) {
                    IconButton(onClick = { cvm.close() }) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
                    Text(
                        stringResource(R.string.convert_title),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f).padding(start = 4.dp),
                    )
                }

                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    Text(
                        stringResource(R.string.convert_intro),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))

                    cvm.files.forEachIndexed { index, file ->
                        FileRow(
                            file = file,
                            canMoveUp = index > 0,
                            canMoveDown = index < cvm.files.lastIndex,
                            onMove = { cvm.move(file, it) },
                            onRemove = { cvm.remove(file) },
                        )
                    }
                    OutlinedButton(
                        onClick = { addFiles.launch(arrayOf("image/*", "application/pdf")) },
                        modifier = Modifier.padding(vertical = 8.dp),
                    ) {
                        Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.convert_add))
                    }

                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    SectionTitle(R.string.convert_to)
                    listOf(
                        OutputKind.PDF_SINGLE to R.string.convert_out_pdf_single,
                        OutputKind.PDF_EACH to R.string.convert_out_pdf_each,
                        OutputKind.JPG to R.string.convert_out_jpg,
                        OutputKind.PNG to R.string.convert_out_png,
                        OutputKind.WEBP to R.string.convert_out_webp,
                    ).forEach { (kind, label) ->
                        Choice(stringResource(label), selected = cvm.output == kind) { cvm.output = kind }
                    }

                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    if (cvm.output.isPdf) {
                        // Paginaformaat hoort bij afbeelding -> PDF
                        SectionTitle(R.string.convert_page_size)
                        listOf(
                            PageMode.A4 to R.string.convert_page_a4,
                            PageMode.A4_MARGIN to R.string.convert_page_a4_margin,
                            PageMode.IMAGE to R.string.convert_page_image,
                        ).forEach { (mode, label) ->
                            Choice(stringResource(label), selected = cvm.pageMode == mode) { cvm.pageMode = mode }
                        }
                    } else {
                        // Scherpte hoort bij PDF -> afbeelding en doet alleen iets als er een PDF in de lijst staat
                        val enabled = cvm.hasPdf
                        SectionTitle(R.string.convert_sharpness, enabled)
                        listOf(
                            100 to R.string.convert_dpi_100,
                            150 to R.string.convert_dpi_150,
                            300 to R.string.convert_dpi_300,
                        ).forEach { (dpi, label) ->
                            Choice(stringResource(label), selected = cvm.dpi == dpi, enabled = enabled) { cvm.dpi = dpi }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                HorizontalDivider()
                Button(
                    onClick = {
                        val blocked = cvm.blockedReason()
                        when {
                            blocked != null -> Toast.makeText(context, blocked, Toast.LENGTH_LONG).show()
                            cvm.output == OutputKind.PDF_SINGLE -> createPdf.launch(cvm.suggestedPdfName())
                            else -> pickFolder.launch(null)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(
                        stringResource(
                            if (cvm.output == OutputKind.PDF_SINGLE) R.string.convert_start else R.string.convert_start_folder,
                        ),
                    )
                }
            }
        }

        cvm.progress?.let { p ->
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.convert_busy)) },
                text = {
                    Column {
                        Text(p.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(
                            progress = { if (p.total > 0) p.done.toFloat() / p.total else 0f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = { TextButton(onClick = { cvm.cancel() }) { Text(stringResource(R.string.cancel)) } },
            )
        }

        cvm.result?.let { result ->
            ResultDialog(
                result = result,
                onDismiss = { cvm.dismissResult() },
                onOpen = { uri ->
                    cvm.dismissResult()
                    onOpenPdf(uri)
                },
            )
        }
    }
}

@Composable
private fun SectionTitle(label: Int, enabled: Boolean = true) {
    Text(
        stringResource(label),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.alpha(if (enabled) 1f else 0.45f),
    )
}

@Composable
private fun Choice(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f),
    ) {
        RadioButton(selected = selected, onClick = onClick, enabled = enabled)
        Text(label)
    }
}

@Composable
private fun FileRow(
    file: SourceFile,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Icon(
            if (file.isPdf) Icons.Default.PictureAsPdf else Icons.Default.Image,
            contentDescription = null,
            tint = if (file.isPdf) NVictColors.Error else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
        Text(
            file.name,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
        )
        IconButton(onClick = { onMove(-1) }, enabled = canMoveUp) {
            Icon(Icons.Default.KeyboardArrowUp, stringResource(R.string.convert_move_up))
        }
        IconButton(onClick = { onMove(1) }, enabled = canMoveDown) {
            Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.convert_move_down))
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Default.Close, stringResource(R.string.convert_remove))
        }
    }
}

/** Uitslag: hoeveel bestanden er zijn gemaakt en welke bestanden zijn overgeslagen, met de reden. */
@Composable
private fun ResultDialog(result: ConvertResult, onDismiss: () -> Unit, onOpen: (Uri) -> Unit) {
    val count = result.created.size
    val singlePdf = result.created.singleOrNull()?.takeIf { it.name.endsWith(".pdf", ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (result.cancelled) R.string.convert_cancelled else R.string.convert_done)) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text(
                    if (count == 0) stringResource(R.string.convert_created_none)
                    else if (count == 1) stringResource(R.string.convert_created_one, result.created[0].name)
                    else pluralStringResource(R.plurals.convert_created, count, count),
                )
                if (result.failed.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.convert_failed), fontWeight = FontWeight.SemiBold)
                    result.failed.forEach { f ->
                        Spacer(Modifier.height(6.dp))
                        if (f.name.isNotEmpty()) Text(f.name, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            f.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (singlePdf != null) {
                TextButton(onClick = { onOpen(singlePdf.uri) }) { Text(stringResource(R.string.link_open)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) }
            }
        },
        dismissButton = if (singlePdf != null) {
            { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } }
        } else null,
    )
}
