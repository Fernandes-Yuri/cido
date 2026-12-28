package br.com.cido.ui.cofre

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.MerchantRuleEntity
import br.com.cido.core.designsystem.components.CidoIcons
import br.com.cido.core.designsystem.components.CidoSurfaceCard
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.model.CategoryKind
import br.com.cido.core.domain.model.RuleMatchType
import br.com.cido.ui.state.CofreViewModel
import kotlinx.coroutines.launch

private enum class ManagementTab(val label: String) {
    CATEGORIES("Categorias"),
    RULES("Regras automáticas"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CategoriesAndRulesScreen(
    appState: CofreViewModel,
    back: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val neutrals = CidoTheme.neutrals
    val allCategories by appState.allCategories.collectAsStateWithLifecycle(initialValue = emptyList())
    val rules by appState.merchantRules.collectAsStateWithLifecycle(initialValue = emptyList())
    var selectedTab by remember { mutableStateOf(ManagementTab.CATEGORIES) }
    var showArchived by remember { mutableStateOf(false) }
    var showCategoryEditor by remember { mutableStateOf(false) }
    var editingCategory by remember { mutableStateOf<CategoryEntity?>(null) }
    var showRuleEditor by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<MerchantRuleEntity?>(null) }

    val visibleCategories = remember(allCategories, showArchived) {
        if (showArchived) allCategories else allCategories.filterNot { it.isArchived }
    }
    val topLevel = remember(visibleCategories) { visibleCategories.filter { it.parentId == null } }
    val childrenByParent = remember(visibleCategories) {
        visibleCategories.filter { it.parentId != null }.groupBy { it.parentId }
    }
    val categoryMap = remember(allCategories) { allCategories.associateBy { it.id } }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(neutrals.bgCanvas),
        contentPadding = PaddingValues(CidoSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(CidoSpacing.md),
    ) {
        item { VaultHeading("Categorias e regras", back) }
        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
            ) {
                ManagementTab.entries.forEach { tab ->
                    FilterChip(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        label = { Text(tab.label, maxLines = 1, softWrap = false) },
                    )
                }
            }
        }

        if (selectedTab == ManagementTab.CATEGORIES) {
            item {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = showArchived,
                        onClick = { showArchived = !showArchived },
                        label = { Text("Mostrar arquivadas", maxLines = 1, softWrap = false) },
                    )
                    Button(
                        onClick = {
                            editingCategory = null
                            showCategoryEditor = true
                        },
                        shape = CidoShapes.control,
                        modifier = Modifier.heightIn(min = CidoSpacing.minTouchTarget),
                    ) { Text("Nova categoria", maxLines = 1, softWrap = false) }
                }
            }

            items(topLevel, key = { it.id }) { parent ->
                val children = childrenByParent[parent.id].orEmpty()
                CidoSurfaceCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                editingCategory = parent
                                showCategoryEditor = true
                            }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = CidoIcons.byKey(parent.iconKey, parent.id),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = parent.name + if (parent.isArchived) " (arquivada)" else "",
                                style = CidoTextStyles.title,
                                color = if (parent.isArchived) neutrals.textDisabled else neutrals.textPrimary,
                            )
                            Text(
                                text = "${kindLabelPtBr(parent.kind)} · ${children.size} subcategoria(s)",
                                style = CidoTextStyles.label,
                                color = neutrals.textSecondary,
                            )
                        }
                        TextButton(
                            onClick = {
                                scope.launch { appState.setCategoryArchived(parent.id, !parent.isArchived) }
                            },
                        ) {
                            Text(if (parent.isArchived) "Reativar" else "Arquivar")
                        }
                    }
                    children.forEach { child ->
                        HorizontalDivider(color = neutrals.borderHairline)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    editingCategory = child
                                    showCategoryEditor = true
                                }
                                .padding(start = CidoSpacing.lg, top = 6.dp, bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = CidoIcons.byKey(child.iconKey, parent.id),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = neutrals.textSecondary,
                            )
                            Text(
                                text = child.name + if (child.isArchived) " (arquivada)" else "",
                                style = CidoTextStyles.body,
                                color = if (child.isArchived) neutrals.textDisabled else neutrals.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    scope.launch { appState.setCategoryArchived(child.id, !child.isArchived) }
                                },
                            ) {
                                Text(if (child.isArchived) "Reativar" else "Arquivar")
                            }
                        }
                    }
                }
            }
        } else {
            item {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${rules.size} regra(s) salva(s)",
                        style = CidoTextStyles.label,
                        color = neutrals.textSecondary,
                    )
                    Button(
                        onClick = {
                            editingRule = null
                            showRuleEditor = true
                        },
                        shape = CidoShapes.control,
                        modifier = Modifier.heightIn(min = CidoSpacing.minTouchTarget),
                    ) { Text("Nova regra", maxLines = 1, softWrap = false) }
                }
            }

            if (rules.isEmpty()) {
                item {
                    CidoSurfaceCard {
                        Text("Nenhuma regra personalizada ainda", style = CidoTextStyles.title)
                        Text(
                            "Ao reclassificar um lançamento ou criar uma regra aqui, o Cido aplica a categoria automaticamente nas próximas entradas.",
                            style = CidoTextStyles.body,
                            color = neutrals.textSecondary,
                        )
                    }
                }
            } else {
                items(rules, key = { it.id }) { rule ->
                    val catName = categoryMap[rule.categoryId]?.name ?: "Categoria"
                    val subName = rule.subcategoryId?.let { categoryMap[it]?.name }
                    CidoSurfaceCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                editingRule = rule
                                showRuleEditor = true
                            },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rule.pattern, style = CidoTextStyles.title, color = neutrals.textPrimary)
                                Text(
                                    buildString {
                                        append(catName)
                                        if (subName != null) append(" › $subName")
                                        append(" · ${matchTypeLabelPtBr(rule.matchType)}")
                                        append(" · ${rule.hitCount} uso(s)")
                                    },
                                    style = CidoTextStyles.label,
                                    color = neutrals.textSecondary,
                                )
                            }
                            Switch(
                                checked = rule.isEnabled,
                                onCheckedChange = { enabled ->
                                    scope.launch { appState.toggleMerchantRule(rule.id, enabled) }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCategoryEditor) {
        CategoryEditorDialog(
            existing = editingCategory,
            allCategories = allCategories,
            onDismiss = { showCategoryEditor = false },
            onSave = { name, kind, parentId, iconKey ->
                val targetId = editingCategory?.id
                showCategoryEditor = false
                scope.launch {
                    runCatching {
                        appState.saveCategory(targetId, name, kind, parentId, iconKey)
                    }.onFailure { err ->
                        appState.showMessage(err.message ?: "Não foi possível salvar a categoria.")
                    }
                }
            },
        )
    }

    if (showRuleEditor) {
        RuleEditorDialog(
            existing = editingRule,
            activeCategories = allCategories.filterNot { it.isArchived },
            onDismiss = { showRuleEditor = false },
            onSave = { pattern, matchType, categoryId, subcategoryId, priority, enabled ->
                val targetId = editingRule?.id
                showRuleEditor = false
                scope.launch {
                    runCatching {
                        appState.saveMerchantRule(
                            existingId = targetId,
                            pattern = pattern,
                            matchType = matchType,
                            categoryId = categoryId,
                            subcategoryId = subcategoryId,
                            priority = priority,
                            isEnabled = enabled,
                        )
                    }.onFailure { err ->
                        appState.showMessage(err.message ?: "Não foi possível salvar a regra.")
                    }
                }
            },
            onDelete = editingRule?.let { target ->
                {
                    showRuleEditor = false
                    scope.launch { appState.deleteMerchantRule(target.id) }
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun CategoryEditorDialog(
    existing: CategoryEntity?,
    allCategories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onSave: (String, CategoryKind, String?, String) -> Unit,
) {
    var name by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var kind by remember(existing?.id) {
        mutableStateOf(
            existing?.kind?.let { runCatching { CategoryKind.valueOf(it) }.getOrNull() } ?: CategoryKind.EXPENSE,
        )
    }
    var parentId by remember(existing?.id) { mutableStateOf(existing?.parentId) }
    var iconKey by remember(existing?.id) { mutableStateOf(existing?.iconKey ?: "dots") }
    var parentExpanded by remember { mutableStateOf(false) }

    val hasChildren = existing != null && allCategories.any { it.parentId == existing.id }
    val parentCandidates = remember(allCategories, kind, existing?.id) {
        allCategories.filter {
            !it.isArchived && it.parentId == null && it.kind == kind.name && it.id != existing?.id
        }
    }
    val selectedParentLabel = parentCandidates.firstOrNull { it.id == parentId }?.name ?: "Nenhuma (categoria principal)"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Nova categoria" else "Editar categoria") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text("Nome") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (existing?.isSystem != true) {
                    Text("Tipo", style = CidoTextStyles.label)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs)) {
                        CategoryKind.entries.forEach { option ->
                            FilterChip(
                                selected = kind == option,
                                onClick = {
                                    kind = option
                                    if (parentCandidates.none { it.id == parentId && it.kind == option.name }) {
                                        parentId = null
                                    }
                                },
                                label = { Text(kindLabelPtBr(option.name)) },
                            )
                        }
                    }
                }
                if (!hasChildren && existing?.isSystem != true) {
                    ExposedDropdownMenuBox(
                        expanded = parentExpanded,
                        onExpandedChange = { parentExpanded = it },
                    ) {
                        OutlinedTextField(
                            value = selectedParentLabel,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Categoria principal (opcional)") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = parentExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = parentExpanded,
                            onDismissRequest = { parentExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Nenhuma (categoria principal)") },
                                onClick = {
                                    parentId = null
                                    parentExpanded = false
                                },
                            )
                            parentCandidates.forEach { candidate ->
                                DropdownMenuItem(
                                    text = { Text(candidate.name) },
                                    onClick = {
                                        parentId = candidate.id
                                        parentExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                Text("Ícone", style = CidoTextStyles.label)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                ) {
                    CidoIcons.selectableCategoryKeys.forEach { (key, label) ->
                        FilterChip(
                            selected = iconKey == key,
                            onClick = { iconKey = key },
                            leadingIcon = {
                                Icon(CidoIcons.byKey(key), contentDescription = label, modifier = Modifier.size(16.dp))
                            },
                            label = { Text(label) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = { onSave(name, kind, parentId, iconKey) },
            ) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun RuleEditorDialog(
    existing: MerchantRuleEntity?,
    activeCategories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onSave: (String, RuleMatchType, String, String?, Int, Boolean) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val parents = remember(activeCategories) { activeCategories.filter { it.parentId == null } }
    var pattern by remember(existing?.id) { mutableStateOf(existing?.pattern.orEmpty()) }
    var matchType by remember(existing?.id) {
        mutableStateOf(
            existing?.matchType?.let { runCatching { RuleMatchType.valueOf(it) }.getOrNull() }
                ?: RuleMatchType.CONTAINS,
        )
    }
    var selectedParentId by remember(existing?.id, parents) {
        mutableStateOf(existing?.categoryId ?: parents.firstOrNull()?.id.orEmpty())
    }
    var selectedSubId by remember(existing?.id) { mutableStateOf(existing?.subcategoryId) }
    var priorityText by remember(existing?.id) { mutableStateOf((existing?.priority ?: 100).toString()) }
    var enabled by remember(existing?.id) { mutableStateOf(existing?.isEnabled ?: true) }
    var catExpanded by remember { mutableStateOf(false) }
    var subExpanded by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val subcategories = remember(activeCategories, selectedParentId) {
        activeCategories.filter { it.parentId == selectedParentId }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Nova regra" else "Editar regra") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                OutlinedTextField(
                    value = pattern,
                    onValueChange = {
                        pattern = it
                        errorMessage = null
                    },
                    label = { Text("Texto ou padrão do estabelecimento") },
                    singleLine = true,
                    isError = errorMessage != null,
                    supportingText = errorMessage?.let { msg -> { Text(msg) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs)) {
                    RuleMatchType.entries.forEach { type ->
                        FilterChip(
                            selected = matchType == type,
                            onClick = { matchType = type; errorMessage = null },
                            label = { Text(matchTypeLabelPtBr(type.name)) },
                        )
                    }
                }
                ExposedDropdownMenuBox(expanded = catExpanded, onExpandedChange = { catExpanded = it }) {
                    OutlinedTextField(
                        value = parents.firstOrNull { it.id == selectedParentId }?.name ?: "Categoria",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Categoria") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = catExpanded) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(expanded = catExpanded, onDismissRequest = { catExpanded = false }) {
                        parents.forEach { cat ->
                            DropdownMenuItem(
                                text = { Text(cat.name) },
                                onClick = {
                                    selectedParentId = cat.id
                                    selectedSubId = null
                                    catExpanded = false
                                },
                            )
                        }
                    }
                }
                if (subcategories.isNotEmpty()) {
                    ExposedDropdownMenuBox(expanded = subExpanded, onExpandedChange = { subExpanded = it }) {
                        OutlinedTextField(
                            value = subcategories.firstOrNull { it.id == selectedSubId }?.name ?: "Nenhuma",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Subcategoria (opcional)") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = subExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(expanded = subExpanded, onDismissRequest = { subExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text("Nenhuma") },
                                onClick = {
                                    selectedSubId = null
                                    subExpanded = false
                                },
                            )
                            subcategories.forEach { sub ->
                                DropdownMenuItem(
                                    text = { Text(sub.name) },
                                    onClick = {
                                        selectedSubId = sub.id
                                        subExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = priorityText,
                    onValueChange = { priorityText = it.filter(Char::isDigit).take(4) },
                    label = { Text("Prioridade (0–1000)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Regra ativa", style = CidoTextStyles.body)
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                if (onDelete != null) {
                    OutlinedButton(
                        onClick = onDelete,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Excluir regra", color = CidoTheme.semantics.expense)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (pattern.isBlank()) {
                        errorMessage = "Informe um padrão."
                        return@TextButton
                    }
                    if (matchType == RuleMatchType.REGEX && runCatching { Regex(pattern.trim(), RegexOption.IGNORE_CASE) }.isFailure) {
                        errorMessage = "Expressão regular inválida."
                        return@TextButton
                    }
                    if (selectedParentId.isBlank()) return@TextButton
                    onSave(
                        pattern,
                        matchType,
                        selectedParentId,
                        selectedSubId,
                        priorityText.toIntOrNull() ?: 100,
                        enabled,
                    )
                },
            ) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

private fun kindLabelPtBr(raw: String): String = when (raw) {
    CategoryKind.EXPENSE.name -> "Despesa"
    CategoryKind.INCOME.name -> "Receita"
    CategoryKind.TRANSFER.name -> "Transferência"
    else -> raw
}

private fun matchTypeLabelPtBr(raw: String): String = when (raw) {
    RuleMatchType.EXACT_NORM.name -> "Exato"
    RuleMatchType.CONTAINS.name -> "Contém"
    RuleMatchType.REGEX.name -> "Regex"
    else -> raw
}
