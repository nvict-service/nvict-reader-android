package nl.nvict.reader.ui

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import nl.nvict.reader.R
import nl.nvict.reader.pdf.OpenDocument
import nl.nvict.reader.pdf.PageBitmapCache
import nl.nvict.reader.pdf.PageOps
import kotlin.math.roundToInt

private const val THUMB_WIDTH = 240

/**
 * Paginaoverzicht met miniaturen. Tik = naar die pagina. Lang indrukken selecteert een pagina om te draaien
 * of te verwijderen; die wijzigingen worden pas met "Opslaan" in het bestand gezet.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PagesDialog(state: DocState, vm: ReaderViewModel, onDismiss: () -> Unit) {
    val doc = state.doc
    var rotations by remember { mutableStateOf<Map<Int, Int>>(emptyMap()) }
    var deleted by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var selected by remember { mutableStateOf<Int?>(null) }
    val ops = PageOps(rotations, deleted)
    val changed = !ops.isEmpty
    val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = state.currentPage.coerceIn(0, doc.pageCount - 1))

    fun rotate(page: Int, degrees: Int) {
        rotations = rotations + (page to (((rotations[page] ?: 0) + degrees) % 360 + 360) % 360)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(end = 12.dp)) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
                    Text(
                        stringResource(R.string.page_overview),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f).padding(start = 4.dp),
                    )
                    if (changed) {
                        Button(onClick = {
                            vm.applyPageOps(state, ops)
                            onDismiss()
                        }) { Text(stringResource(R.string.save)) }
                    }
                }
                Text(
                    stringResource(R.string.page_overview_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
                )

                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    state = gridState,
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    items(count = doc.pageCount, key = { it }) { index ->
                        PageThumb(
                            doc = doc,
                            index = index,
                            rotation = rotations[index] ?: 0,
                            deleted = index in deleted,
                            selected = selected == index,
                            current = index == state.currentPage,
                            modifier = Modifier.combinedClickable(
                                onClick = {
                                    // Tijdens bewerken selecteert een tik; anders naar de pagina
                                    if (selected != null || changed) {
                                        selected = index
                                    } else {
                                        vm.goToPage(state, index)
                                        onDismiss()
                                    }
                                },
                                onLongClick = { selected = index },
                            ),
                        )
                    }
                }

                selected?.let { page ->
                    val isDeleted = page in deleted
                    // De laatste overgebleven pagina kan niet verwijderd worden
                    val canDelete = isDeleted || deleted.size < doc.pageCount - 1
                    HorizontalDivider()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            stringResource(R.string.page_number, page + 1),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(start = 8.dp).weight(1f),
                        )
                        IconButton(onClick = { rotate(page, -90) }, enabled = !isDeleted) {
                            Icon(Icons.AutoMirrored.Filled.RotateLeft, stringResource(R.string.rotate_left))
                        }
                        IconButton(onClick = { rotate(page, 90) }, enabled = !isDeleted) {
                            Icon(Icons.AutoMirrored.Filled.RotateRight, stringResource(R.string.rotate_right))
                        }
                        IconButton(
                            onClick = { deleted = if (isDeleted) deleted - page else deleted + page },
                            enabled = canDelete,
                        ) {
                            if (isDeleted) {
                                Icon(Icons.Default.RestoreFromTrash, stringResource(R.string.restore_page))
                            } else {
                                Icon(Icons.Default.Delete, stringResource(R.string.delete_page), tint = MaterialTheme.colorScheme.error)
                            }
                        }
                        TextButton(onClick = { selected = null }) { Text(stringResource(R.string.done)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PageThumb(
    doc: OpenDocument,
    index: Int,
    rotation: Int,
    deleted: Boolean,
    selected: Boolean,
    current: Boolean,
    modifier: Modifier,
) {
    val bitmap by produceState<Bitmap?>(PageBitmapCache.anyFor(doc.id, index, false), doc.id, index) {
        if (value != null) return@produceState
        val key = PageBitmapCache.Key(doc.id, index, THUMB_WIDTH, false)
        val height = (THUMB_WIDTH * doc.pageSizes[index].ratio).roundToInt().coerceIn(1, THUMB_WIDTH * 4)
        val bmp = runCatching { doc.render(index, THUMB_WIDTH, height, darkPages = false) }.getOrNull()
        if (bmp != null) {
            PageBitmapCache.put(key, bmp)
            value = bmp
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.72f)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .then(
                    if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary)
                    else Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ),
        ) {
            bitmap?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(6.dp)
                        .rotate(rotation.toFloat())
                        .alpha(if (deleted) 0.25f else 1f),
                )
            }
            if (deleted) {
                Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(36.dp))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            (index + 1).toString(),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}
