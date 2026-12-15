package my.dreamora.settings.sections

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.SettingsVoice
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import my.dreamora.coreui.components.PillSlider
import my.dreamora.coreui.theme.DreamoraSpacing
import my.dreamora.settings.R
import my.dreamora.settings.ui.SettingsClickableItem
import my.dreamora.settings.ui.SettingsDivider
import my.dreamora.settings.ui.SettingsDropdownItem
import my.dreamora.settings.ui.SettingsLabel
import my.dreamora.settings.ui.SettingsToggleItem
import my.dreamora.text_to_speech.engine.LocalModelStatus
import my.dreamora.text_to_speech.engine.NarrationRuntime
import my.dreamora.text_to_speech.engine.OfflineVoiceSettings
import my.dreamora.text_to_speech.engine.TtsEngineId
import my.dreamora.text_to_speech.engine.TtsEngineMode
import my.dreamora.text_to_speech.engine.supertonic.SupertonicModels
import my.dreamora.text_to_speech.engine.supertonic.TtsModelManager
import my.dreamora.text_to_speech.engine.supertonic.TtsModelSpec
import java.util.Locale

@Composable
internal fun narrationModeName(mode: TtsEngineMode): String = when (mode) {
    TtsEngineMode.ANDROID_SYSTEM -> stringResource(R.string.narration_system)
    TtsEngineMode.SUPERTONIC_3 -> SupertonicModels.SUPERTONIC_3.displayName
    TtsEngineMode.SUPERTONIC_2 -> SupertonicModels.SUPERTONIC_2.displayName
    TtsEngineMode.AUTOMATIC -> stringResource(R.string.narration_automatic)
    TtsEngineMode.GOOGLE_CLOUD -> stringResource(R.string.narration_system) // Cloud has no settings entry yet.
}

@Composable
internal fun SettingsNarration(runtime: NarrationRuntime) {
    val settings by runtime.settings.collectAsStateWithLifecycle()
    val models by runtime.modelStatus.collectAsStateWithLifecycle()
    val freeSpace by runtime.freeBytes.collectAsStateWithLifecycle()
    val preview by runtime.previewEngine.collectAsStateWithLifecycle()
    val previewError by runtime.previewError.collectAsStateWithLifecycle()
    val reading by runtime.readerPlaying.collectAsStateWithLifecycle()
    var reset by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(runtime) {
        runtime.refreshStorage()
        onDispose { runtime.stopPreview() }
    }

    val modes = buildList {
        add(TtsEngineMode.ANDROID_SYSTEM)
        if (runtime.localSupported) {
            add(TtsEngineMode.AUTOMATIC)
            runtime.modelSpecs.filter { models[it.engineId]?.ready == true }.forEach { spec ->
                add(TtsEngineMode.fromKey(spec.engineId.persistedKey))
            }
        }
    }
    SettingsDropdownItem(
        icon = Icons.Outlined.Headphones,
        title = stringResource(R.string.narration_engine),
        selectedValue = narrationModeName(settings.mode),
        options = modes.map { narrationModeName(it) },
        selectedIndex = modes.indexOf(settings.mode),
        onSelect = { runtime.setMode(modes[it]) },
    )
    if (settings.mode == TtsEngineMode.ANDROID_SYSTEM) {
        Text(stringResource(R.string.narration_system_settings), style = MaterialTheme.typography.bodySmall)
    }
    if (!runtime.localSupported) {
        Text(stringResource(R.string.narration_32_bit), style = MaterialTheme.typography.bodyMedium)
        return
    }

    SettingsDivider()
    SettingsLabel(stringResource(R.string.narration_local_section), icon = Icons.Outlined.Storage)
    val context = LocalContext.current
    if (freeSpace > 0) {
        Text(
            stringResource(R.string.narration_storage_free, Formatter.formatFileSize(context, freeSpace)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    runtime.modelSpecs.forEach { spec ->
        SettingsDivider()
        ModelSection(
            spec = spec,
            status = models[spec.engineId] ?: LocalModelStatus(),
            voice = settings.voices.getValue(spec.engineId),
            freeSpace = freeSpace,
            isOtherDownloadActive = models.any { (id, status) -> id != spec.engineId && status.downloading },
            isReading = reading,
            isPreviewing = preview == spec.engineId,
            runtime = runtime,
        )
    }
    previewError?.let { ErrorText(stringResource(it)) }

    SettingsDivider()
    SettingsToggleItem(
        icon = Icons.Outlined.AudioFile,
        title = stringResource(R.string.narration_cache_audio),
        subtitle = stringResource(R.string.narration_cache_summary),
        checked = settings.cacheAudio,
        onCheckedChange = runtime::setCacheAudio,
    )
    SettingsToggleItem(
        icon = Icons.Outlined.Memory,
        title = stringResource(R.string.narration_low_memory),
        subtitle = stringResource(R.string.narration_low_memory_summary),
        checked = settings.lowMemory,
        onCheckedChange = runtime::setLowMemory,
    )
    SettingsClickableItem(
        icon = Icons.Outlined.RestartAlt,
        title = stringResource(R.string.narration_reset),
        subtitle = "",
        tint = MaterialTheme.colorScheme.primary,
        onClick = { reset = true },
    )
    if (reset) ConfirmNarrationAction(
        title = stringResource(R.string.narration_reset),
        body = stringResource(R.string.narration_reset_body),
        action = stringResource(android.R.string.ok),
        onConfirm = { runtime.reset(); reset = false },
        onDismiss = { reset = false },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelSection(
    spec: TtsModelSpec,
    status: LocalModelStatus,
    voice: OfflineVoiceSettings,
    freeSpace: Long,
    isOtherDownloadActive: Boolean,
    isReading: Boolean,
    isPreviewing: Boolean,
    runtime: NarrationRuntime,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val needed = spec.totalBytes - status.bytes + TtsModelManager.STORAGE_HEADROOM_BYTES
    val insufficientSpace = !status.ready && freeSpace > 0 && freeSpace < needed
    var remove by rememberSaveable(spec.versionKey) { mutableStateOf(false) }
    var preview by rememberSaveable(spec.versionKey) { mutableStateOf(false) }
    val modelSize = Formatter.formatFileSize(context, spec.totalBytes)
    Column(verticalArrangement = Arrangement.spacedBy(DreamoraSpacing.xs)) {
        Text(spec.displayName, style = MaterialTheme.typography.titleMedium)
        Text(
            if (status.ready) stringResource(R.string.narration_model_downloaded, modelSize)
            else stringResource(R.string.narration_model_size, modelSize, spec.languages.count { it != "na" }),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (status.downloading || (!status.ready && status.bytes > 0)) {
            LinearProgressIndicator(
                progress = { (status.bytes.toFloat() / spec.totalBytes).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(top = DreamoraSpacing.sm),
            )
            Text(
                stringResource(R.string.narration_download_progress, Formatter.formatFileSize(context, status.bytes), modelSize),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        status.error?.let { ErrorText(stringResource(it)) }
        if (insufficientSpace && !status.downloading) ErrorText(stringResource(R.string.narration_no_storage))
        if (status.ready) {
            OfflineVoiceFields(spec, voice) { runtime.setVoice(spec.engineId, it) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.sm)) {
            when {
                status.ready -> FilledTonalButton(
                    onClick = { if (isPreviewing) runtime.stopPreview() else preview = true },
                    enabled = !isReading,
                ) { Text(stringResource(if (isPreviewing) R.string.narration_stop_preview else R.string.narration_test_voice)) }
                status.downloading -> FilledTonalButton(onClick = runtime::pauseDownload) {
                    Text(stringResource(R.string.narration_pause_download))
                }
                !status.removing -> FilledTonalButton(
                    onClick = { runtime.download(spec) },
                    enabled = !insufficientSpace && !isOtherDownloadActive,
                ) { Text(stringResource(if (status.bytes > 0) R.string.narration_resume_download else R.string.download)) }
            }
            if (status.bytes > 0 && !status.downloading && !status.removing) {
                TextButton(onClick = { remove = true }, enabled = !isReading) { Text(stringResource(R.string.delete)) }
            }
            TextButton(onClick = { uriHandler.openUri(spec.licenseUrl) }) { Text(stringResource(R.string.narration_model_license)) }
        }
    }

    if (remove) ConfirmNarrationAction(
        title = stringResource(R.string.narration_remove_title, spec.displayName),
        body = stringResource(R.string.narration_remove_body, Formatter.formatFileSize(context, status.bytes)),
        action = stringResource(R.string.delete),
        onConfirm = { runtime.remove(spec); remove = false },
        onDismiss = { remove = false },
    )
    if (preview) {
        var text by rememberSaveable { mutableStateOf(samplePassage(voice.language)) }
        AlertDialog(
            onDismissRequest = { preview = false },
            title = { Text(stringResource(R.string.narration_test_voice)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(400) },
                    label = { Text(stringResource(R.string.narration_preview_text)) },
                    maxLines = 5,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { runtime.preview(spec.engineId, text); preview = false },
                    enabled = text.isNotBlank() && !isReading,
                ) { Text(stringResource(R.string.narration_test_voice)) }
            },
            dismissButton = { TextButton(onClick = { preview = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun OfflineVoiceFields(spec: TtsModelSpec, voice: OfflineVoiceSettings, onChange: (OfflineVoiceSettings) -> Unit) {
    val agnostic = stringResource(R.string.narration_language_auto)
    val languages = remember(spec, agnostic) {
        spec.languages.map { code ->
            code to if (code == "na") agnostic else Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault())
        }.sortedBy { it.second }
    }
    val langIndex = languages.indexOfFirst { it.first == voice.language }
    SettingsDropdownItem(
        icon = Icons.Outlined.Language,
        title = stringResource(R.string.language),
        selectedValue = languages.getOrNull(langIndex)?.second ?: voice.language,
        options = languages.map { it.second },
        selectedIndex = langIndex,
        onSelect = { onChange(voice.copy(language = languages[it].first)) },
    )
    SettingsDropdownItem(
        icon = Icons.Outlined.SettingsVoice,
        title = stringResource(R.string.narration_voice),
        selectedValue = voice.voice,
        options = spec.voices,
        selectedIndex = spec.voices.indexOf(voice.voice),
        onSelect = { onChange(voice.copy(voice = spec.voices[it])) },
    )
    var speed by remember(voice.speed) { mutableFloatStateOf(voice.speed) }
    PillSlider(
        label = stringResource(R.string.voice_speed),
        value = speed,
        valueRange = 0.7f..2f,
        valueText = "%.2f×".format(speed),
        onValueChange = { speed = it },
        onValueChangeFinished = { onChange(voice.copy(speed = speed)) },
        modifier = Modifier.fillMaxWidth(),
    )
    if (spec.engineId == TtsEngineId.SUPERTONIC_3) {
        SettingsToggleItem(
            icon = Icons.Outlined.Speed,
            title = stringResource(R.string.narration_expressions),
            subtitle = stringResource(R.string.narration_expressions_summary),
            checked = voice.expressions,
            onCheckedChange = { onChange(voice.copy(expressions = it)) },
        )
    }
}

@Composable
private fun ErrorText(message: String) {
    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ConfirmNarrationAction(title: String, body: String, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(action) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private fun samplePassage(language: String): String = when (language) {
    "ar" -> "فُتح الباب، وبدأت الحكاية."
    "bg" -> "Вратата се отвори и историята започна."
    "cs" -> "Dveře se otevřely a příběh začal."
    "da" -> "Døren åbnede sig, og historien begyndte."
    "de" -> "Die Tür öffnete sich, und die Geschichte begann."
    "el" -> "Η πόρτα άνοιξε και η ιστορία άρχισε."
    "es" -> "La puerta se abrió y comenzó la historia."
    "et" -> "Uks avanes ja lugu algas."
    "fi" -> "Ovi avautui, ja tarina alkoi."
    "fr" -> "La porte s’est ouverte, et l’histoire a commencé."
    "hi" -> "दरवाज़ा खुला और कहानी शुरू हुई।"
    "hr" -> "Vrata su se otvorila i priča je počela."
    "hu" -> "Az ajtó kinyílt, és elkezdődött a történet."
    "id" -> "Pintu terbuka dan cerita pun dimulai."
    "it" -> "La porta si aprì e la storia cominciò."
    "ja" -> "扉が開き、物語が始まりました。"
    "ko" -> "문이 열리고 이야기가 시작됐어요."
    "lt" -> "Durys atsidarė, ir prasidėjo istorija."
    "lv" -> "Durvis atvērās, un stāsts sākās."
    "nl" -> "De deur ging open en het verhaal begon."
    "pl" -> "Drzwi się otworzyły i zaczęła się opowieść."
    "pt" -> "A porta se abriu, e a história começou."
    "ro" -> "Ușa s-a deschis și povestea a început."
    "ru" -> "Дверь открылась, и история началась."
    "sk" -> "Dvere sa otvorili a príbeh sa začal."
    "sl" -> "Vrata so se odprla in zgodba se je začela."
    "sv" -> "Dörren öppnades och berättelsen började."
    "tr" -> "Kapı açıldı ve hikâye başladı."
    "uk" -> "Двері відчинилися, і почалася історія."
    "vi" -> "Cánh cửa mở ra, và câu chuyện bắt đầu."
    else -> "The door opened, and the story began."
}
