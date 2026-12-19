package nl.nvict.reader.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import nl.nvict.reader.R
import nl.nvict.reader.data.SignatureKind
import nl.nvict.reader.data.ThemeMode
import nl.nvict.reader.pdf.Annotation
import nl.nvict.reader.pdf.TextColors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ------------------------------------------------------------------ tekst

@Composable
fun TextAnnotationDialog(
    initial: Annotation.Text?,
    onDismiss: () -> Unit,
    onConfirm: (text: String, fontSizePt: Float, color: Int) -> Unit,
) {
    var text by remember { mutableStateOf(initial?.text ?: "") }
    var size by remember { mutableFloatStateOf(initial?.fontSizePt ?: 12f) }
    var color by remember { mutableIntStateOf(initial?.color ?: TextColors.all.first().first) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial == null) R.string.add_text else R.string.edit_text)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Text(stringResource(R.string.font_size, size.roundToInt()), style = MaterialTheme.typography.labelLarge)
                Slider(value = size, onValueChange = { size = it.roundToInt().toFloat() }, valueRange = 6f..36f, steps = 29)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextColors.all.forEach { (c, _) -> ColorDot(c, selected = c == color) { color = c } }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text, size, color) }, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// ------------------------------------------------------------------ handtekening en paraaf

/**
 * Overzicht van de vaste handtekening en paraaf (zoals in Fill & Sign).
 * Met [onPlace] (in een document) plaatst een tik het item op de pagina; zonder [onPlace] (beginscherm)
 * is het alleen beheren: tekenen, opnieuw tekenen en verwijderen.
 */
@Composable
fun SignaturesDialog(
    saved: Map<SignatureKind, Bitmap>,
    onDismiss: () -> Unit,
    onSave: (SignatureKind, Bitmap) -> Unit,
    onDelete: (SignatureKind) -> Unit,
    onPlace: ((SignatureKind, Bitmap) -> Unit)? = null,
) {
    var drawing by remember { mutableStateOf<SignatureKind?>(null) }

    drawing?.let { kind ->
        SignaturePadDialog(
            kind = kind,
            onDismiss = { drawing = null },
            onDone = { bmp ->
                drawing = null
                onSave(kind, bmp)
                onPlace?.invoke(kind, bmp)
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.signatures_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                SignatureKind.entries.forEach { kind ->
                    SignatureRow(
                        kind = kind,
                        bitmap = saved[kind],
                        placeMode = onPlace != null,
                        onTap = {
                            val bmp = saved[kind]
                            if (bmp == null) drawing = kind
                            else if (onPlace != null) onPlace(kind, bmp)
                            else drawing = kind
                        },
                        onRedraw = { drawing = kind },
                        onDelete = { onDelete(kind) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun SignatureRow(
    kind: SignatureKind,
    bitmap: Bitmap?,
    placeMode: Boolean,
    onTap: () -> Unit,
    onRedraw: () -> Unit,
    onDelete: () -> Unit,
) {
    Column {
        Text(stringResource(kind.label()), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(if (kind == SignatureKind.SIGNATURE) 76.dp else 60.dp)
                    .background(Color.White, RoundedCornerShape(8.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                    .clickable(onClick = onTap)
                    .padding(8.dp),
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = stringResource(kind.label()),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Add, null, tint = NVictColors.Accent, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(kind.createLabel()), color = NVictColors.Accent)
                    }
                }
            }
            if (bitmap != null) {
                IconButton(onClick = onRedraw) { Icon(Icons.Default.Edit, stringResource(R.string.redraw)) }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
            }
        }
        if (bitmap != null && placeMode) {
            Text(
                stringResource(R.string.tap_to_place),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

private fun SignatureKind.label() = if (this == SignatureKind.SIGNATURE) R.string.signature else R.string.initials
private fun SignatureKind.createLabel() = if (this == SignatureKind.SIGNATURE) R.string.create_signature else R.string.create_initials
private fun SignatureKind.padTitle() = if (this == SignatureKind.SIGNATURE) R.string.sign_here else R.string.initials_here

// ------------------------------------------------------------------ instellingen

@Composable
fun SettingsDialog(
    theme: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
    trueBlack: Boolean,
    onTrueBlack: (Boolean) -> Unit,
    protectSignatures: Boolean,
    onProtectSignatures: (Boolean) -> Unit,
    darkPages: Boolean,
    onDarkPages: (Boolean) -> Unit,
    onSignatures: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings)) },
        text = {
            Column {
                Text(stringResource(R.string.theme), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                listOf(
                    ThemeMode.SYSTEM to R.string.theme_system,
                    ThemeMode.LIGHT to R.string.theme_light,
                    ThemeMode.DARK to R.string.theme_dark,
                ).forEach { (mode, label) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onTheme(mode) }
                            .padding(vertical = 2.dp),
                    ) {
                        RadioButton(selected = theme == mode, onClick = { onTheme(mode) })
                        Text(stringResource(label))
                    }
                }
                SettingSwitch(
                    title = stringResource(R.string.true_black),
                    summary = stringResource(R.string.true_black_summary),
                    checked = trueBlack,
                    enabled = theme != ThemeMode.LIGHT,
                    onChange = onTrueBlack,
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { onDarkPages(!darkPages) }.padding(vertical = 4.dp),
                ) {
                    Text(stringResource(R.string.night_pages), modifier = Modifier.weight(1f))
                    Switch(checked = darkPages, onCheckedChange = onDarkPages)
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                TextButton(onClick = onSignatures, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                    Icon(Icons.Default.Draw, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.signatures_title))
                }
                SettingSwitch(
                    title = stringResource(R.string.protect_signatures),
                    summary = stringResource(R.string.protect_signatures_summary),
                    checked = protectSignatures,
                    onChange = onProtectSignatures,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun SettingSwitch(
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onChange(!checked) }
            .padding(vertical = 4.dp),
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                title,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

// ------------------------------------------------------------------ handtekening tekenen

private val PEN_COLORS = listOf(0xFF111111.toInt(), 0xFF0D47A1.toInt())

@Composable
fun SignaturePadDialog(kind: SignatureKind, onDismiss: () -> Unit, onDone: (Bitmap) -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var current by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var penColor by remember { mutableIntStateOf(PEN_COLORS.first()) }
    val density = LocalDensity.current
    val strokeWidthPx = with(density) { 3.dp.toPx() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(16.dp),
            ) {
                Text(stringResource(kind.padTitle()), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .weight(1f, fill = kind == SignatureKind.SIGNATURE)
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = if (kind == SignatureKind.INITIALS) 260.dp else androidx.compose.ui.unit.Dp.Unspecified)
                        .background(Color.White, RoundedCornerShape(12.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)),
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    down.consume()
                                    current = listOf(down.position)
                                    drag(down.id) { ch ->
                                        ch.consume()
                                        current = current + ch.position
                                    }
                                    if (current.size == 1) current = listOf(current[0], current[0] + Offset(0.5f, 0.5f))
                                    strokes.add(current)
                                    current = emptyList()
                                }
                            },
                    ) {
                        // Hulplijn onderaan, zoals op papier
                        val y = size.height * 0.75f
                        drawLine(Color(0xFFBDBDBD), Offset(24f, y), Offset(size.width - 24f, y), strokeWidth = 2f)
                        (strokes + listOf(current)).forEach { pts ->
                            if (pts.size < 2) return@forEach
                            drawPath(
                                smoothPath(pts),
                                color = Color(penColor),
                                style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PEN_COLORS.forEach { c -> ColorDot(c, selected = c == penColor) { penColor = c } }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(onClick = { strokes.clear() }) { Text(stringResource(R.string.clear)) }
                }
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                    Spacer(Modifier.size(8.dp))
                    Button(
                        onClick = { renderSignature(strokes, penColor, strokeWidthPx)?.let(onDone) },
                        enabled = strokes.isNotEmpty(),
                    ) { Text(stringResource(R.string.save)) }
                }
            }
        }
    }
}

/** Vloeiende lijn door de punten (kwadratische Bézier via de middens). */
private fun smoothPath(pts: List<Offset>): Path = Path().apply {
    moveTo(pts[0].x, pts[0].y)
    for (i in 1 until pts.size) {
        val prev = pts[i - 1]
        val mid = Offset((prev.x + pts[i].x) / 2f, (prev.y + pts[i].y) / 2f)
        quadraticTo(prev.x, prev.y, mid.x, mid.y)
    }
    lineTo(pts.last().x, pts.last().y)
}

/** Zet de getekende lijnen om naar een bijgesneden PNG-waardige bitmap met transparante achtergrond. */
private fun renderSignature(strokes: List<List<Offset>>, penColor: Int, lineWidthPx: Float): Bitmap? {
    val all = strokes.flatten()
    if (all.isEmpty()) return null
    val pad = lineWidthPx * 2
    val minX = all.minOf { it.x } - pad
    val minY = all.minOf { it.y } - pad
    val maxX = all.maxOf { it.x } + pad
    val maxY = all.maxOf { it.y } + pad
    val w = max(1f, maxX - minX)
    val h = max(1f, maxY - minY)
    // Hoge resolutie voor een scherpe afdruk, maar begrensd in geheugen
    val scale = min(2f, 1600f / max(w, h)).coerceAtLeast(0.5f)
    val bmp = Bitmap.createBitmap((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = penColor
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = lineWidthPx * scale
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
    }
    strokes.forEach { pts ->
        if (pts.size < 2) return@forEach
        val path = android.graphics.Path()
        fun tx(o: Offset) = (o.x - minX) * scale
        fun ty(o: Offset) = (o.y - minY) * scale
        path.moveTo(tx(pts[0]), ty(pts[0]))
        for (i in 1 until pts.size) {
            val prev = pts[i - 1]
            val mid = Offset((prev.x + pts[i].x) / 2f, (prev.y + pts[i].y) / 2f)
            path.quadTo(tx(prev), ty(prev), tx(mid), ty(mid))
        }
        path.lineTo(tx(pts.last()), ty(pts.last()))
        canvas.drawPath(path, paint)
    }
    return bmp
}
