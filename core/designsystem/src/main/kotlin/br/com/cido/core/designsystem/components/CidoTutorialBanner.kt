package br.com.cido.core.designsystem.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun CidoTutorialBanner(title: String, steps: List<String>, welcome: Boolean, dismiss: () -> Unit) {
    var page by remember(title) { mutableIntStateOf(0) }
    var expanded by remember(title) { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp)) {
            Column(Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState())) {
                Text(if (welcome) "$title · " + (page + 1) + "/3" else title,
                    style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                if (welcome) Text(steps[page], style = MaterialTheme.typography.bodyMedium)
                else if (expanded) steps.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = dismiss) { Text(if (welcome) "Pular" else "Entendi") }
                TextButton(onClick = {
                    if (!welcome) expanded = !expanded
                    else if (page == steps.lastIndex) dismiss() else page++
                }) {
                    Text(if (welcome) {
                        if (page == steps.lastIndex) "Concluir" else "Próximo"
                    } else if (expanded) "Recolher" else "Ver passos")
                }
            }
        }
    }
}
