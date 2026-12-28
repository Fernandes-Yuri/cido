package br.com.cido.ui.market

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import br.com.cido.assistant.LocalVoiceController
import br.com.cido.core.designsystem.components.CidoIcons
import br.com.cido.core.domain.price.FreshProduceCatalog
import br.com.cido.ui.cofre.LocalTour
import br.com.cido.ui.cofre.guideTarget
import kotlinx.coroutines.delay

/** Recognition is scoped to this visible control. Leaving the list, pausing or opening a dialog stops it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MarketInput(
    planning: Boolean, blocked: Boolean, busy: Boolean, draft: String,
    write: (String) -> Unit, submit: (String) -> Boolean, feedback: (String) -> Unit, manual: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val controller = remember(context) { LocalVoiceController(context) }
    val focus = LocalFocusManager.current
    val tour = LocalTour.current
    var sequence by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var partialTranscript by remember { mutableStateOf("") }
    var cycle by remember { mutableIntStateOf(0) }
    val latestSubmit by rememberUpdatedState(submit)
    val latestFeedback by rememberUpdatedState(feedback)
    val latestWrite by rememberUpdatedState(write)
    fun stop() {
        ready = false
        active = false
        partialTranscript = ""
        controller.stopDictation()
    }
    DisposableEffect(owner, controller) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) stop() }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            controller.release()
        }
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && !blocked && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) active = true
        else feedback("Microfone indisponível. Você pode digitar.")
    }
    LaunchedEffect(blocked, planning) { if (blocked) stop() }
    LaunchedEffect(cycle, active, blocked, busy, planning) {
        if (!active || blocked || busy) return@LaunchedEffect
        delay(350)
        if (owner.lifecycle.currentState != Lifecycle.State.RESUMED) {
            stop()
            return@LaunchedEffect
        }
        controller.startDictation(
            onResult = { text ->
                if (active) {
                    partialTranscript = ""
                    latestWrite(text)
                    val accepted = latestSubmit(text)
                    if (accepted && sequence) cycle++ else stop()
                }
            },
            onError = { message -> stop(); latestFeedback(message) },
            onListeningChanged = { ready = it },
            onPartialResult = { partial -> if (active) partialTranscript = partial },
        )
    }
    Column(Modifier.guideTarget("Entrada"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = if (active && partialTranscript.isNotBlank()) partialTranscript else draft,
            onValueChange = { tour.advance("Entrada"); write(it.take(400)) },
            modifier = Modifier.fillMaxWidth().testTag("market-input"),
            enabled = !active && !busy,
            label = { Text(if (planning) "O que levar?" else "Produto e preço") },
            trailingIcon = {
                if (!planning) IconButton({ tour.advance("Entrada"); focus.clearFocus(); manual() }, enabled = !active && !busy) {
                    Icon(CidoIcons.Add, "Preencher item manualmente")
                }
            },
            minLines = 1,
            maxLines = 3,
        )
        if (active && partialTranscript.isNotBlank()) {
            Text(
                text = "Transcrevendo ao vivo…",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        val produceSuggestions = remember(planning, active, draft) {
            if (!planning && !active && draft.length >= 2 && draft.none(Char::isDigit)) {
                FreshProduceCatalog.suggest(draft, limit = 4)
            } else {
                emptyList()
            }
        }
        if (produceSuggestions.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                produceSuggestions.forEach { item ->
                    SuggestionChip(
                        onClick = {
                            write(if (item.defaultPerKg) "1 kg de ${item.displayName} a " else "1 ${item.displayName} a ")
                        },
                        label = { Text(item.displayName) },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({
                tour.advance("Entrada")
                focus.clearFocus()
                if (active) stop()
                else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED) active = true
                else mic.launch(Manifest.permission.RECORD_AUDIO)
            }, Modifier.weight(1f), enabled = active || !busy) {
                Icon(CidoIcons.Mic, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (active) "Parar" else "Ditar")
            }
            Button({
                tour.advance("Entrada")
                focus.clearFocus()
                submit(draft)
            }, Modifier.weight(1f), enabled = !active && !busy && draft.isNotBlank()) {
                Text(if (planning) "Incluir" else "Anotar")
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(sequence, { sequence = it }, enabled = !active)
            Spacer(Modifier.width(8.dp))
            Text(if (active && ready) "Ouvindo · fale agora" else if (active) "Microfone ativo" else "Ditar em sequência", style = MaterialTheme.typography.labelLarge)
        }
    }
}
