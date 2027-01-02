package org.jouleon.android.ui

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import java.util.Locale

/**
 * Supported UI and speech recognition languages for Jouleon Simple Schematic.
 */
enum class AppLanguage(
    val code: String,
    val displayName: String,
    val speechLocale: String,
) {
    DE("DE", "Deutsch", "de-DE"),
    EN("EN", "English", "en-US"),
    ;

    fun toggled(): AppLanguage = if (this == DE) EN else DE

    companion object {
        fun fromSystem(locale: Locale = Locale.getDefault()): AppLanguage =
            if (locale.language.lowercase(Locale.ROOT) == "de") DE else EN

        fun fromCode(code: String?): AppLanguage? = when (code?.trim()?.uppercase(Locale.ROOT)) {
            "DE" -> DE
            "EN" -> EN
            else -> null
        }
    }
}

/**
 * Lightweight SharedPreferences persistence for the user's selected UI & voice language.
 */
object LanguagePrefs {
    private const val PREFS_NAME = "jouleon_prefs"
    private const val KEY_LANGUAGE = "app_language"

    fun load(context: Context): AppLanguage {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_LANGUAGE, null)
        return AppLanguage.fromCode(saved) ?: AppLanguage.fromSystem()
    }

    fun save(context: Context, language: AppLanguage) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, language.code)
            .apply()
    }
}

/**
 * Complete bilingual string table (German / English) supplied via [LocalAppStrings].
 * Instant in-place switching without recreating the Activity or losing the active circuit.
 */
data class AppStrings(
    val language: AppLanguage,
    // Top bar & viewports
    val solvingTitle: String,
    val chipSplit: String,
    val chipSchema: String,
    val chipPlot: String,
    val helpCd: String,
    val languageToggleCd: String,
    // Input bubble
    val bubbleVoice: String,
    val bubbleType: String,
    val bubblePhoto: String,
    val bubbleMenuCd: String,
    val bubbleStopCd: String,
    val bubbleMoveCd: String,
    val bubbleDefaultCd: (String) -> String,
    val bubbleDefaultHint: String,
    val listeningBanner: String,
    val processingBanner: String,
    val idleBanner: String,
    val engineLoading: String,
    val engineLocal: String,
    val quickPhrases: List<String>,
    val editLastCommandCd: String,
    val undoCd: String,
    // Command Popover Dialog
    val popoverTitle: String,
    val popoverTargetPrefix: String,
    val popoverPlaceholderDefault: String,
    val popoverPlaceholderForTarget: (String) -> String,
    val popoverLastPrefix: String,
    val popoverQuickChips: List<String>,
    val popoverCancel: String,
    val popoverRun: String,
    val closeCd: String,
    val clearCd: String,
    // Schematic Canvas HUD
    val btnNew: String,
    val btnDraw: String,
    val btnDone: String,
    val btnNewCd: String,
    val btnDrawCd: String,
    val btnResetViewCd: String,
    val emptyDrawHint: String,
    val emptyViewHint: String,
    // Component Edit Dialog
    val editTitle: (String) -> String,
    val fieldSemiconductorId: String,
    val fieldPiSetpoint: String,
    val fieldSwitchFreq: String,
    val fieldValue: String,
    val waveStep: String,
    val waveSine: String,
    val wavePulse: String,
    val fieldNodeA: String,
    val fieldNodeB: String,
    val btnDeleteCaps: String,
    val btnCancelCaps: String,
    val btnSaveCaps: String,
    // Signal Plotter
    val plotHeaderLosses: String,
    val plotHeaderThermal: String,
    val plotHeaderPiActive: String,
    val plotHeaderFullscreen: String,
    val plotHeaderSignal: String,
    val btnPlotOnly: String,
    val btnSplit: String,
    val awaitingSim: String,
    val solverErrorPrefix: String,
    val noSemiconductorsMsg: String,
    val noWaveformData: String,
    val badgeCoupled: String,
    val labelConduction: String,
    val labelSwitching: String,
    val dcBoardTitle: String,
    // Help Dialog
    val helpSubtitle: String,
    val helpLanguageLabel: String,
    val helpCatalogTitle: String,
    val helpCatalogSubtitle: String,
    val helpClose: String,
    val encyclopediaTitle: String,
    val encyclopediaIntro: String,
    val encyclopediaOpen: String,
    val encyclopediaSteps: String,
    val encyclopediaContents: String,
    val encyclopediaBack: String,
    val encyclopediaUnavailable: String,
    // Photo Dialog
    val photoDialogTitle: String,
    val photoNoSymbols: String,
    val photoDetectedParts: String,
    val photoOpenQuestions: String,
    // Speech recognizer
    val speechPrompt: String,
    val speechErrNoMatch: String,
    val speechErrAudio: String,
    val speechErrPermission: String,
    val speechErrTimeout: String,
    val speechErrBusy: String,
    val speechErrGeneric: (Int) -> String,
    // ViewModel feedback
    val initialFeedback: String,
    val drawModeActive: (String) -> String,
    val drawModeDone: String,
    val newEmptyFeedback: String,
    val componentDeleted: (String) -> String,
    val componentSaved: (String) -> String,
    val componentRotated: (String) -> String,
    val incompleteHint: String,
    val commandErrorPrefix: String,
) {
    companion object {
        val DE = AppStrings(
            language = AppLanguage.DE,
            solvingTitle = "RECHNET…",
            chipSplit = "SPLIT",
            chipSchema = "SCHEMA",
            chipPlot = "PLOT",
            helpCd = "Hilfe & Befehle",
            languageToggleCd = "Sprache wechseln (DE/EN)",
            bubbleVoice = "Befehl sprechen",
            bubbleType = "Befehl tippen",
            bubblePhoto = "Schaltplan aus Foto",
            bubbleMenuCd = "Alle Eingaben zeigen",
            bubbleStopCd = "Zuhören beenden",
            bubbleMoveCd = "Auf die andere Seite schieben",
            bubbleDefaultCd = { action -> "Standard beim Antippen: $action" },
            bubbleDefaultHint = "★ startet beim Antippen der Bubble",
            listeningBanner = "HÖRE ZU… SCHALTUNGSBEFEHL SPRECHEN",
            processingBanner = "ANALYSIERE LOKAL…",
            idleBanner = "Befehl sprechen oder tippen",
            engineLoading = "LADEN…",
            engineLocal = "LOKAL",
            quickPhrases = listOf(
                "Tiefpass 1 kHz",
                "Thermisches Netz",
                "Buck mit Regler",
                "Buck mit Kühlkörper",
                "Zeige Verluste",
                "Bode-Diagramm",
                "Neues Schema",
            ),
            editLastCommandCd = "Letzten Befehl im Popover bearbeiten",
            undoCd = "Rückgängig",
            popoverTitle = "Befehl eingeben",
            popoverTargetPrefix = "Ziel:",
            popoverPlaceholderDefault = "z. B. Setze R1 auf 4,7 kΩ oder Buck mit Regler",
            popoverPlaceholderForTarget = { t -> "z. B. 4,7 kΩ (für $t) oder Tiefpass 1 kHz" },
            popoverLastPrefix = "Letzter:",
            popoverQuickChips = listOf(
                "Setze R1 auf 4,7 kΩ",
                "Thermisches Netz",
                "Tiefpass 1 kHz",
                "Buck mit Regler",
                "Neues Schema",
                "Bode-Diagramm",
            ),
            popoverCancel = "Abbrechen",
            popoverRun = "Ausführen",
            closeCd = "Schließen",
            clearCd = "Leeren",
            btnNew = "NEU",
            btnDraw = "ZEICHNEN",
            btnDone = "FERTIG",
            btnNewCd = "Neues leeres Schema",
            btnDrawCd = "Per Finger zeichnen",
            btnResetViewCd = "Ansicht zentrieren (Zoom zurücksetzen)",
            emptyDrawHint = "FINGER-MODUS: BAUTEIL OBEN WÄHLEN & HIER ZIEHEN ODER TIPPEN",
            emptyViewHint = "LEERES SCHEMA — TIPPE „ZEICHNEN“ ODER SPRICH „TIEFPASS 1 KHZ“",
            editTitle = { id -> "$id bearbeiten" },
            fieldSemiconductorId = "Halbleiter-ID (z. B. Q1, D1)",
            fieldPiSetpoint = "Sollwert V_ref",
            fieldSwitchFreq = "Schaltfrequenz f_sw",
            fieldValue = "Wert",
            waveStep = "Sprung",
            waveSine = "Sinus",
            wavePulse = "Puls",
            fieldNodeA = "Knoten A",
            fieldNodeB = "Knoten B",
            btnDeleteCaps = "LÖSCHEN",
            btnCancelCaps = "ABBRECHEN",
            btnSaveCaps = "SPEICHERN",
            plotHeaderLosses = "VERLUSTE & THERMIK",
            plotHeaderThermal = "PLOT // THERMIK-TRANSIENTE",
            plotHeaderPiActive = "PLOT // PI-REGLER AKTIV",
            plotHeaderFullscreen = "PLOT // VOLLBILD",
            plotHeaderSignal = "PLOT // SIGNAL",
            btnPlotOnly = "NUR PLOT",
            btnSplit = "SPLIT",
            awaitingSim = "WARTE AUF JOULEON-CORE SIMULATION",
            solverErrorPrefix = "SOLVER-FEHLER:",
            noSemiconductorsMsg = "KEINE HALBLEITER (MOSFET / SCHALTER / DIODE) IN DER SCHALTUNG.\nSAGE Z. B. „BUCK 24V AUF 12V“ ODER „GLEICHRICHTER“.",
            noWaveformData = "KEINE SIGNALDATEN",
            badgeCoupled = "GEKOPPELT",
            labelConduction = "Leitung:",
            labelSwitching = "Schalt:",
            dcBoardTitle = "DC-ARBEITSPUNKT // JOULEON-CORE",
            helpSubtitle = "Alle 16 Bauteile & Befehle (zum Ausprobieren antippen)",
            helpLanguageLabel = "Sprache / Language",
            helpCatalogTitle = "Verfügbare Bauteile (16)",
            helpCatalogSubtitle = "Elektrisch, Regelung & Thermik — tippe ein Bauteil an, um den Beispielbefehl direkt auszuführen:",
            helpClose = "Schließen",
            encyclopediaTitle = "So wird gerechnet",
            encyclopediaIntro = "Hier steht, wie Jouleon rechnet: mit welchen Formeln, welchen Annahmen und aus welchen Quellen.",
            encyclopediaOpen = "So wurde gerechnet",
            encyclopediaSteps = "Schritte dieser Rechnung",
            encyclopediaContents = "Alle Artikel",
            encyclopediaBack = "Zurück",
            encyclopediaUnavailable = "Die Texte konnten nicht geladen werden.",
            photoDialogTitle = "Foto-Schema-Entwurf (Lokal)",
            photoNoSymbols = "Keine klaren Schaltplan-Symbole im Foto erkannt.",
            photoDetectedParts = "Erkannte Bauteile:",
            photoOpenQuestions = "Offene Fragen:",
            speechPrompt = "Schaltungsbefehl sprechen…",
            speechErrNoMatch = "Nichts erkannt – bitte erneut sprechen.",
            speechErrAudio = "Mikrofon-Audiofehler.",
            speechErrPermission = "Mikrofon-Berechtigung fehlt.",
            speechErrTimeout = "Zeitüberschreitung beim Zuhören.",
            speechErrBusy = "Spracherkennung beschäftigt – kurz warten.",
            speechErrGeneric = { code -> "Sprachfehler ($code)" },
            initialFeedback = "Bubble antippen und sprechen, oder ZEICHNEN antippen. Alle Eingaben: ••• an der Bubble",
            drawModeActive = { hint -> "Zeichenmodus aktiv — $hint" },
            drawModeDone = "Ansichtsmodus — Zoom/Pan & Antipp-Probe aktiv",
            newEmptyFeedback = "Neues leeres Schema — Bauteil wählen & zeichnen",
            componentDeleted = { id -> "[TOUCH] $id gelöscht" },
            componentSaved = { id -> "[TOUCH] $id gespeichert" },
            componentRotated = { id -> "[TOUCH] $id um 90° gedreht" },
            incompleteHint = "Noch unvollständig (Quelle + GND nötig)",
            commandErrorPrefix = "Befehlsfehler:",
        )

        val EN = AppStrings(
            language = AppLanguage.EN,
            solvingTitle = "SOLVING…",
            chipSplit = "SPLIT",
            chipSchema = "SCHEMA",
            chipPlot = "PLOT",
            helpCd = "Help & Commands",
            languageToggleCd = "Switch language (DE/EN)",
            bubbleVoice = "Speak a command",
            bubbleType = "Type a command",
            bubblePhoto = "Schematic from photo",
            bubbleMenuCd = "Show all inputs",
            bubbleStopCd = "Stop listening",
            bubbleMoveCd = "Move to the other side",
            bubbleDefaultCd = { action -> "Default for a tap: $action" },
            bubbleDefaultHint = "★ starts with a tap on the bubble",
            listeningBanner = "LISTENING… SPEAK A CIRCUIT COMMAND",
            processingBanner = "PARSING ON-DEVICE…",
            idleBanner = "Speak or type a command",
            engineLoading = "LOAD…",
            engineLocal = "LOCAL",
            quickPhrases = listOf(
                "Low-pass 1 kHz",
                "Thermal network",
                "Buck regulated",
                "Buck thermal",
                "Show losses",
                "Bode plot",
                "New schematic",
            ),
            editLastCommandCd = "Edit last command in popover",
            undoCd = "Undo",
            popoverTitle = "Enter command",
            popoverTargetPrefix = "Target:",
            popoverPlaceholderDefault = "e.g. Set R1 to 4.7 kΩ or Buck regulated",
            popoverPlaceholderForTarget = { t -> "e.g. 4.7 kΩ (for $t) or Low-pass 1 kHz" },
            popoverLastPrefix = "Last:",
            popoverQuickChips = listOf(
                "Set R1 to 4.7 kΩ",
                "Thermal network",
                "Low-pass 1 kHz",
                "Buck regulated",
                "New schematic",
                "Bode plot",
            ),
            popoverCancel = "Cancel",
            popoverRun = "Run",
            closeCd = "Close",
            clearCd = "Clear",
            btnNew = "NEW",
            btnDraw = "DRAW",
            btnDone = "DONE",
            btnNewCd = "New empty schematic",
            btnDrawCd = "Draw with finger",
            btnResetViewCd = "Reset zoom and pan",
            emptyDrawHint = "DRAW MODE: PICK A PART ABOVE & DRAG OR TAP HERE",
            emptyViewHint = "EMPTY SCHEMATIC — TAP “DRAW” OR SAY “LOW-PASS 1 KHZ”",
            editTitle = { id -> "Edit $id" },
            fieldSemiconductorId = "Semiconductor ID (e.g. Q1, D1)",
            fieldPiSetpoint = "Setpoint V_ref",
            fieldSwitchFreq = "Switching freq f_sw",
            fieldValue = "Value",
            waveStep = "Step",
            waveSine = "Sine",
            wavePulse = "Pulse",
            fieldNodeA = "Node A",
            fieldNodeB = "Node B",
            btnDeleteCaps = "DELETE",
            btnCancelCaps = "CANCEL",
            btnSaveCaps = "SAVE",
            plotHeaderLosses = "LOSSES & THERMAL",
            plotHeaderThermal = "PLOT // THERMAL TRANSIENT",
            plotHeaderPiActive = "PLOT // PI CONTROLLER",
            plotHeaderFullscreen = "PLOT // FULLSCREEN",
            plotHeaderSignal = "PLOT // SIGNAL",
            btnPlotOnly = "PLOT ONLY",
            btnSplit = "SPLIT",
            awaitingSim = "AWAITING JOULEON-CORE SIMULATION",
            solverErrorPrefix = "SOLVER ERROR:",
            noSemiconductorsMsg = "NO SEMICONDUCTORS (MOSFET / SWITCH / DIODE) IN CIRCUIT.\nTRY “BUCK 24V TO 12V” OR “RECTIFIER”.",
            noWaveformData = "NO WAVEFORM DATA",
            badgeCoupled = "COUPLED",
            labelConduction = "Conduction:",
            labelSwitching = "Switching:",
            dcBoardTitle = "DC OPERATING POINT // JOULEON-CORE",
            helpSubtitle = "All 16 components & commands (tap to run directly)",
            helpLanguageLabel = "Language / Sprache",
            helpCatalogTitle = "Available Components (16)",
            helpCatalogSubtitle = "Electrical, control & thermal — tap any component to execute its example command:",
            helpClose = "Close",
            encyclopediaTitle = "How it is calculated",
            encyclopediaIntro = "This is how Jouleon calculates: the formulas, the assumptions and the sources.",
            encyclopediaOpen = "How this was calculated",
            encyclopediaSteps = "Steps of this calculation",
            encyclopediaContents = "All articles",
            encyclopediaBack = "Back",
            encyclopediaUnavailable = "The texts could not be loaded.",
            photoDialogTitle = "Photo Schematic Draft (On-Device)",
            photoNoSymbols = "No clear circuit symbols detected in photo.",
            photoDetectedParts = "Detected parts:",
            photoOpenQuestions = "Open questions:",
            speechPrompt = "Speak a circuit command…",
            speechErrNoMatch = "Nothing recognized – please speak again.",
            speechErrAudio = "Microphone audio error.",
            speechErrPermission = "Microphone permission missing.",
            speechErrTimeout = "Listening timed out.",
            speechErrBusy = "Speech recognizer busy – wait a moment.",
            speechErrGeneric = { code -> "Speech error ($code)" },
            initialFeedback = "Tap the bubble and speak, or tap DRAW. All inputs: ••• on the bubble",
            drawModeActive = { hint -> "Draw mode active — $hint" },
            drawModeDone = "View mode — pinch zoom/pan & tap-to-probe active",
            newEmptyFeedback = "New empty schematic — pick a part & draw",
            componentDeleted = { id -> "[TOUCH] Deleted $id" },
            componentSaved = { id -> "[TOUCH] Saved $id" },
            componentRotated = { id -> "[TOUCH] Rotated $id by 90°" },
            incompleteHint = "Incomplete (source + GND required)",
            commandErrorPrefix = "Command error:",
        )

        fun forLanguage(lang: AppLanguage): AppStrings = when (lang) {
            AppLanguage.DE -> DE
            AppLanguage.EN -> EN
        }
    }
}

val LocalAppStrings = compositionLocalOf { AppStrings.DE }
