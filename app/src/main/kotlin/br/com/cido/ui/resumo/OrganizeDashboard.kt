package br.com.cido.ui.resumo

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.domain.model.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrganizeDashboard(initial: DashboardLayoutConfig, dismiss: () -> Unit, save: (DashboardLayoutConfig) -> Unit) {
    var settings by remember(initial) { mutableStateOf(initial.items) }
    fun move(from: Int, to: Int) {
        settings = settings.toMutableList().apply { add(to, removeAt(from)) }
    }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding()) {
            Text("Organizar Resumo", style = CidoTextStyles.headline)
            Text("Escolha os blocos e ajuste a ordem. No modo Essencial, blocos sem dados ficam recolhidos.")
            settings.forEachIndexed { i, item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = item.visible, onCheckedChange = { visible ->
                        settings = settings.toMutableList().apply { this[i] = item.copy(visible = visible) }
                    })
                    Text(item.block.label, Modifier.weight(1f))
                    IconButton(enabled = i > 0, onClick = { move(i, i - 1) }) { Text("↑") }
                    IconButton(enabled = i < settings.lastIndex, onClick = { move(i, i + 1) }) { Text("↓") }
                }
            }
            Button(onClick = { save(DashboardLayoutConfig(settings)) }, modifier = Modifier.fillMaxWidth()) { Text("Salvar ordem") }
            TextButton(onClick = { settings = DashboardLayoutConfig().items }) { Text("Restaurar padrão") }
        }
    }
}
