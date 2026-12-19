package nl.nvict.reader.ui

import android.app.KeyguardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import nl.nvict.reader.BuildConfig
import nl.nvict.reader.export.PdfPrintAdapter

class MainActivity : FragmentActivity() {

    private val vm: ReaderViewModel by viewModels()
    private val convertVm: ConvertViewModel by viewModels()

    /** Document dat wacht op een locatie voor "Opslaan als". */
    private var pendingSaveAs: DocState? = null
    private val saveAsLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val state = pendingSaveAs
        pendingSaveAs = null
        if (uri != null && state != null) vm.save(state, uri)
        else if (state != null) vm.saveAsCancelled(state)
    }

    /** Android 8: bevestigen met de schermvergrendeling van het toestel (handtekening ontgrendelen). */
    private var pendingCredential: (() -> Unit)? = null
    private val credentialLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val onSuccess = pendingCredential
        pendingCredential = null
        if (result.resultCode == RESULT_OK) onSuccess?.invoke()
    }

    fun confirmDeviceCredential(title: String, description: String, onSuccess: () -> Unit) {
        @Suppress("DEPRECATION")
        val intent = getSystemService(KeyguardManager::class.java)?.createConfirmDeviceCredentialIntent(title, description)
        if (intent == null) {
            // Geen schermvergrendeling ingesteld: niets te bevestigen
            onSuccess()
            return
        }
        pendingCredential = onSuccess
        credentialLauncher.launch(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val theme by vm.theme.collectAsState()
            val trueBlack by vm.trueBlack.collectAsState()
            NVictTheme(theme, trueBlack) {
                ReaderScreen(vm, onConvert = { convertVm.show(it) })
                if (convertVm.visible) ConvertScreen(convertVm, onOpenPdf = { vm.open(it) })
                LaunchedEffect(Unit) {
                    vm.events.collect { handle(it) }
                }
            }
        }
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        // App uit beeld: handtekening en paraaf weer vergrendelen
        vm.lockSignatures()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { vm.open(it) }
            Intent.ACTION_SEND -> {
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return
                // Een gedeelde afbeelding gaat naar "Bestanden omzetten", een gedeelde PDF wordt geopend
                val type = intent.type ?: runCatching { contentResolver.getType(uri) }.getOrNull()
                if (type?.startsWith("image/") == true) convertVm.show(listOf(uri), type) else vm.open(uri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (!uris.isNullOrEmpty()) convertVm.show(uris, intent.type)
            }
        }
    }

    private fun handle(event: UiEvent) {
        when (event) {
            is UiEvent.Toast -> Toast.makeText(this, event.text, Toast.LENGTH_SHORT).show()
            is UiEvent.OpenUrl -> runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(event.url)))
            }.onFailure { Toast.makeText(this, event.url, Toast.LENGTH_SHORT).show() }
            is UiEvent.ShareFile -> {
                val uri = FileProvider.getUriForFile(this, "${BuildConfig.APPLICATION_ID}.fileprovider", event.file)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = event.mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, event.title)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(send, event.title))
            }
            is UiEvent.SaveAs -> {
                pendingSaveAs = event.state
                saveAsLauncher.launch(event.suggestedName)
            }
            is UiEvent.Print -> lifecycleScope.launch {
                PdfPrintAdapter.print(this@MainActivity, event.uri, event.name)
            }
        }
    }
}
