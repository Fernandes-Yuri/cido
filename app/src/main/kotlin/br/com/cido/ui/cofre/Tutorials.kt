package br.com.cido.ui.cofre

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.cido.core.designsystem.components.CidoTutorialBanner
import br.com.cido.ui.state.CidoAppState
import kotlinx.coroutines.launch
import org.json.JSONArray

internal enum class Guide(val title: String, vararg val steps: String) {
    WELCOME_TOUR("Boas-vindas ao Cido",
        "Use + sem senha bancária. Importe OFX, CSV ou PDF. As notificações são opcionais.",
        "Compare varejo, atacado, clube e cartão. Confira a nota depois no Extrato.",
        "O cofre é local. Proteja a cópia .vault com Senha-Mestre (Argon2id) e guarde no Drive."),
    RESUMO("Como entender o Saldo Livre Real",
        "Confira o saldo após compromissos. Use + para registrar uma entrada ou saída.",
        "Veja Contas e Cartões e use Organizar Resumo para escolher seus indicadores."),
    OCR_MARKET("Como comparar preços",
        "Mire na etiqueta. Escolha varejo, atacado, clube ou cartão.",
        "Revisar nome permite corrigir agora ou depois. Abra a compra no Extrato para conferir a nota."),
    EXTRATO_SESSIONS("Como conferir uma compra",
        "Toque na compra para editar ou incluir itens e sincronizar a nota.",
        "Confira duplicatas em revisão e marque despesas dedutíveis para o IRPF."),
    CONSULTOR_IRPF("Como consultar seus dados",
        "Converse com o assistente local por texto ou voz. Compare preços na mesma modalidade.",
        "Em IRPF e Deduções, consulte o simulador e gere o dossiê."),
    COFRE_BACKUP("Como proteger seu cofre",
        "Defina a Senha-Mestre do .vault e guarde-a em segurança.",
        "Agende cópias em uma pasta do aparelho ou no Drive. Escolha quais bancos podem enviar notificações."),
    ;
    val id get() = "TUTORIAL_$name"
}

@Composable
internal fun FirstVisit(app: CidoAppState, json: String, area: Guide) {
    val scope = rememberCoroutineScope()
    val seen = remember(json) {
        val values = runCatching { JSONArray(json) }.getOrDefault(JSONArray())
        (0 until values.length()).map { values.optString(it) }
    }
    val guide = if (area == Guide.RESUMO && Guide.WELCOME_TOUR.id !in seen) Guide.WELCOME_TOUR else area
    if (guide.id !in seen) {
        CidoTutorialBanner(guide.title, guide.steps.toList(), guide == Guide.WELCOME_TOUR) {
            scope.launch { app.markTutorial(guide.id) }
        }
    }
}

@Composable
internal fun TutorialCenter(app: CidoAppState, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { VaultHeading("Tutoriais e primeiros passos", back) }
        item {
            Button(onClick = { scope.launch { app.markTutorial(null); back() } }) {
                Text("Rever dicas de primeiro uso")
            }
        }
        Guide.entries.forEach { guide ->
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(guide.title, style = MaterialTheme.typography.titleMedium)
                        guide.steps.forEach { Text(it) }
                    }
                }
            }
        }
    }
}
