package org.jouleon.android

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import org.jouleon.android.ui.AppLanguage
import org.jouleon.android.ui.AppStrings
import org.jouleon.android.ui.JouleonViewModel
import org.jouleon.android.ui.LanguagePrefs
import org.jouleon.android.ui.LocalAppStrings
import org.jouleon.android.ui.MainScreen
import org.jouleon.android.ui.theme.JouleonCyberTheme
import org.jouleon.android.voice.VoiceRecognizerController

class MainActivity : ComponentActivity() {
    private val viewModel: JouleonViewModel by viewModels()
    private lateinit var voiceController: VoiceRecognizerController

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            voiceController.startListening(viewModel.uiState.value.language.speechLocale)
        }
    }

    /** Fallback system speech dialog when headless SpeechRecognizer hits error 11/12/13. */
    private val speechDialogLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val best = matches?.firstOrNull().orEmpty().trim()
            if (best.isNotEmpty()) {
                viewModel.onTranscriptReceived(best)
            }
        }
    }

    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            val bitmap = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val src = ImageDecoder.createSource(contentResolver, uri)
                    ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                        decoder.isMutableRequired = false
                    }
                } else {
                    @Suppress("DEPRECATION")
                    MediaStore.Images.Media.getBitmap(contentResolver, uri)
                }
            }.getOrNull()
            if (bitmap != null) {
                viewModel.onPhotoSelected(bitmap)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val initialLang = LanguagePrefs.load(this)
        viewModel.onSelectLanguage(initialLang, announce = false)

        voiceController = VoiceRecognizerController(
            context = this,
            onFinalTranscript = { transcript ->
                viewModel.onTranscriptReceived(transcript)
            },
            onFallbackToSystemDialog = { intent ->
                runCatching { speechDialogLauncher.launch(intent) }
            },
        )
        voiceController.setLanguage(initialLang)

        setContent {
            val uiState by viewModel.uiState.collectAsState()
            val speechState by voiceController.state.collectAsState()
            LaunchedEffect(speechState.errorMessage) { speechState.errorMessage?.let(viewModel::onSpeechError) }

            CompositionLocalProvider(LocalAppStrings provides AppStrings.forLanguage(uiState.language)) {
                JouleonCyberTheme {
                    MainScreen(
                        uiState = uiState,
                        speechState = speechState,
                        onSelectLanguage = { lang: AppLanguage ->
                            LanguagePrefs.save(this@MainActivity, lang)
                            voiceController.setLanguage(lang)
                            viewModel.onSelectLanguage(lang, announce = true)
                        },
                        onOpenCommandPopover = { prefill -> viewModel.onOpenCommandPopover(prefill) },
                        onDismissCommandPopover = { viewModel.onDismissCommandPopover() },
                        onCommandInputChange = { text -> viewModel.onCommandInputChange(text) },
                        onSubmitCommand = { viewModel.onSubmitCommandInput() },
                        onEditLastTranscript = { viewModel.onEditLastTranscript() },
                        onVoiceOrbClick = {
                            if (speechState.isListening) {
                                voiceController.stopListening()
                            } else {
                                requestMicAndListen()
                            }
                        },
                        onPhotoImportClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        onUndoClick = { viewModel.onUndo() },
                        onQuickVoicePhrase = { phrase -> viewModel.onTranscriptReceived(phrase) },
                        onProbeSelected = { target -> viewModel.onProbeSelected(target) },
                        onToggleDrawMode = { viewModel.onToggleDrawMode() },
                        onNewEmptySchematic = { viewModel.onNewEmptySchematic() },
                        onSelectDrawTool = { tool -> viewModel.onSelectDrawTool(tool) },
                        onDrawGestureFinished = { start, end, bend -> viewModel.onCanvasDrawGesture(start, end, bend) },
                        onDrawTap = { pt, hitId -> viewModel.onCanvasDrawTap(pt, hitId) },
                        onWireEdit = { edit -> viewModel.onCanvasWireEdit(edit) },
                        onMoveComponent = { id, delta -> viewModel.onCanvasMoveComponent(id, delta) },
                        onSaveEditedComponent = { spec -> viewModel.onSaveEditedComponent(spec) },
                        onRotateEditingComponent = { viewModel.onRotateEditingComponent() },
                        onDeleteEditingComponent = { viewModel.onDeleteEditingComponent() },
                        onDismissEditDialog = { viewModel.onDismissEditDialog() },
                        onToggleTrace = { label -> viewModel.onToggleTrace(label) },
                        onViewportChange = { mode -> viewModel.onViewportToggle(mode) },
                        onToggleLossesPanel = { viewModel.onToggleLossesPanel() },
                        onSelectJunctionTemp = { tj -> viewModel.onSelectJunctionTemp(tj) },
                        onOpenHelp = { viewModel.onShowHelp(true) },
                        onDismissHelp = { viewModel.onShowHelp(false) },
                        onDismissPhotoDialog = { viewModel.dismissPhotoDialog() },
                    )
                }
            }
        }
    }

    private fun requestMicAndListen() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            voiceController.startListening(viewModel.uiState.value.language.speechLocale)
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun onDestroy() {
        voiceController.release()
        super.onDestroy()
    }
}
