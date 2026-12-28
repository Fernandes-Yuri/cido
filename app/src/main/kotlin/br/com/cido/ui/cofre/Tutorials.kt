package br.com.cido.ui.cofre

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import br.com.cido.core.designsystem.components.CidoIcons
import br.com.cido.core.domain.json.SeenTutorialsJson
import br.com.cido.ui.state.CofreViewModel
import br.com.cido.ui.state.SessionCoordinator
import kotlinx.coroutines.launch

internal enum class Guide(val title: String, vararg val steps: String) {
    WELCOME_TOUR("Boas-vindas ao Cido",
        "Toque em Lançar para registrar uma entrada ou saída. Importe OFX, CSV ou PDF. As notificações são opcionais.",
        "Compare varejo, atacado, clube e cartão. Confira a nota depois no Extrato.",
        "O cofre é local. Proteja a cópia .vault com Senha-Mestre (Argon2id) e guarde no Drive."),
    RESUMO("Como entender o Saldo Livre Real",
        "Confira o saldo após compromissos. Use Lançar para registrar uma entrada ou saída.",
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
}
private const val CHOICE = "START_17"

internal class Walkthrough {
    var steps by mutableStateOf(emptyList<Pair<String, String>>())
    var bounds by mutableStateOf<Rect?>(null)
    fun advance(label: String) {
        bounds = null
        steps = if (steps.firstOrNull()?.first == label) steps.drop(1) else emptyList()
    }
}

internal val LocalTour = compositionLocalOf { Walkthrough() }

internal fun Modifier.guideTarget(label: String) = composed {
    val tour = LocalTour.current
    if (tour.steps.firstOrNull()?.first != label) this else onGloballyPositioned {
        tour.bounds = it.boundsInRoot()
    }
}

@Composable
internal fun GuidedStart(
    sessionCoordinator: SessionCoordinator, json: String, enabled: Boolean, home: () -> Unit, content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val tour = remember { Walkthrough() }
    val unseen = remember(json) {
        CHOICE !in SeenTutorialsJson.decode(json)
    }
    var choosing by remember(unseen) { mutableStateOf(unseen) }
    fun choose(vararg steps: Pair<String, String>) {
        choosing = false
        scope.launch { sessionCoordinator.markTutorial(CHOICE) }
        if (steps.isNotEmpty()) home()
        tour.steps = steps.toList()
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalTour provides tour) { content() }
        if (enabled && choosing) {
            AlertDialog(onDismissRequest = { choose() },
                title = { Text("O que você gostaria de fazer primeiro?") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Escolha um objetivo ou pule para explorar sozinho. Você pode rever o guia no Cofre.")
                        @Composable fun option(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, action: () -> Unit) {
                            OutlinedButton(action, Modifier.fillMaxWidth()) {
                                Icon(icon, null)
                                Spacer(Modifier.width(10.dp))
                                Text(label, Modifier.weight(1f))
                            }
                        }
                        option("Fazer uma compra no mercado", CidoIcons.Shopping) {
                            choose("Mercado" to "Toque em Mercado para montar seu cupom.",
                                "Entrada" to "Diga ou digite o produto e o preço. Só a finalização lança a despesa.")
                        }
                        option("Registrar uma despesa", CidoIcons.Add) {
                            choose("Lançar" to "Toque em Lançar. Escolha Saída, informe o valor e confira a categoria antes de salvar.")
                        }
                        option("Organizar minhas contas", CidoIcons.Cards) {
                            choose("Cartões" to "Toque em Cartões para cadastrar uma conta ou cartão e organizar seus vencimentos.")
                        }
                        option("Conhecer o Cido", CidoIcons.Advisor) {
                            choose("Extrato" to "O Resumo mostra o saldo do mês. Abra o Extrato para ver os lançamentos.",
                                "Consultor" to "Aqui você confere cada compra. Agora abra o Consultor para comparar preços.",
                                "Cofre" to "No Consultor você também analisa despesas. Abra o Cofre para ver as opções de proteção e backup.")
                        }
                    }
                },
                confirmButton = { TextButton({ choose() }) { Text("Pular") } })
        }
        val step = tour.steps.firstOrNull()
        if (enabled && step != null) {
            BackHandler { tour.advance("") }
            val rect = tour.bounds
            if (rect != null) Canvas(Modifier.fillMaxSize()) {
                val radius = 16.dp.toPx()
                val path = Path().apply { addRoundRect(RoundRect(rect.inflate(4.dp.toPx()), CornerRadius(radius))) }
                clipPath(path, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = .58f)) }
                drawPath(path, Color.White, style = Stroke(2.dp.toPx()))
            }
            val above = rect != null && rect.center.y > with(LocalDensity.current) { maxHeight.toPx() } / 2
            Card(Modifier.align(if (above) Alignment.TopCenter else Alignment.BottomCenter)
                .systemBarsPadding().padding(16.dp).heightIn(max = maxHeight * .43f)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    Text(step.second, style = MaterialTheme.typography.bodyLarge)
                    TextButton({ tour.advance("") }) { Text("Encerrar guia") }
                }
            }
        }
    }
}

@Composable
internal fun TutorialCenter(viewModel: CofreViewModel, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { VaultHeading("Tutoriais e primeiros passos", back) }
        item {
            Button(onClick = { scope.launch { viewModel.markTutorial(null); back() } }) {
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
