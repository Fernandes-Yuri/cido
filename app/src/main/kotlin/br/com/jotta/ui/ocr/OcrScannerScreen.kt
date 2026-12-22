package br.com.jotta.ui.ocr

import android.Manifest
import android.content.pm.PackageManager
import android.view.MotionEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import br.com.jotta.core.data.local.entity.CategoryEntity
import br.com.jotta.core.data.local.entity.ShoppingSessionItemEntity
import br.com.jotta.core.designsystem.components.MoneyText
import br.com.jotta.core.designsystem.components.PriceCandidateChip
import br.com.jotta.core.designsystem.components.PriceVariationBanner
import br.com.jotta.core.designsystem.components.QuantityStepper
import br.com.jotta.core.designsystem.theme.JotaShapes
import br.com.jotta.core.designsystem.theme.JotaSpacing
import br.com.jotta.core.designsystem.theme.JotaTextStyles
import br.com.jotta.core.designsystem.theme.JotaTheme
import br.com.jotta.core.domain.catalog.DefaultPfCategories
import br.com.jotta.core.domain.model.CategoryKind
import br.com.jotta.core.domain.model.ExactMoneyMath
import br.com.jotta.core.domain.model.NormalizedBounds
import br.com.jotta.core.domain.model.OcrPriceCandidate
import br.com.jotta.core.domain.model.OcrPriceParseResult
import br.com.jotta.core.domain.model.OcrPricePreference
import br.com.jotta.core.domain.model.OcrTextBlock
import br.com.jotta.core.domain.model.PriceKind
import br.com.jotta.core.domain.normalize.PtBrNormalizer
import br.com.jotta.core.domain.ocr.OcrPriceCandidateParser
import br.com.jotta.core.domain.price.DosageUnit
import br.com.jotta.core.domain.price.HistoricalProductPrice
import br.com.jotta.core.domain.price.OcrShelfLabelParser
import br.com.jotta.core.domain.price.ParsedProductIdentity
import br.com.jotta.core.domain.price.PriceComparisonStatus
import br.com.jotta.core.domain.price.PriceComparisonWindow
import br.com.jotta.core.domain.price.PriceTrend
import br.com.jotta.core.domain.price.ProductAliasRelation
import br.com.jotta.core.domain.price.ProductIdentityParser
import br.com.jotta.core.domain.price.ProductMeasureSignature
import br.com.jotta.core.domain.price.ProductPriceHistoryMatcher
import br.com.jotta.core.domain.price.ShelfLabelDraft
import br.com.jotta.core.domain.receipt.FullReceiptItemParser
import br.com.jotta.core.domain.receipt.NfceQrCodeParser
import br.com.jotta.core.domain.receipt.ParsedFullReceipt
import br.com.jotta.core.domain.receipt.ParsedNfceQrCode
import br.com.jotta.core.domain.receipt.ParsedReceiptLineItem
import br.com.jotta.ui.state.JotaAppState
import br.com.jotta.ui.state.PriceHistoryContext
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

private const val GRAM_STEP_MILLI = 100L
private val SHELF_ROI = NormalizedBounds(left = 0.08, top = 0.24, right = 0.92, bottom = 0.68)

private enum class ScannerMode(val label: String) {
    SHELF_LABEL("Etiqueta"),
    FULL_RECEIPT("Cupom / NFC-e"),
}

/**
 * Fullscreen on-device CameraX + ML Kit shelf-label OCR scanner integrated with a real Room
 * [br.com.jotta.core.data.local.entity.ShoppingSessionEntity].
 */
@Composable
fun OcrScannerScreen(
    appState: JotaAppState,
    categories: List<CategoryEntity>,
    ocrPreference: OcrPricePreference,
    defaultPriceWindow: PriceComparisonWindow = PriceComparisonWindow.LAST_PURCHASE,
    hideBalances: Boolean = false,
    initialOpenCart: Boolean = false,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var permissionRequestedOnce by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
        permissionRequestedOnce = true
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission && !permissionRequestedOnce) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val openSession by appState.openShoppingSession.collectAsState(initial = null)
    val sessionItemsFlow = remember(openSession?.id) {
        openSession?.id?.let { appState.observeShoppingItems(it) } ?: flowOf(emptyList())
    }
    val sessionItems by sessionItemsFlow.collectAsState(initial = emptyList())

    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    val textRecognizer = remember {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    val qrScanner = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build(),
        )
    }
    var scannerMode by remember { mutableStateOf(ScannerMode.SHELF_LABEL) }
    var cameraProviderRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var isZoom2x by remember { mutableStateOf(false) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var isProcessing by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var parseResult by remember { mutableStateOf<OcrPriceParseResult?>(null) }
    var shelfDraft by remember { mutableStateOf<ShelfLabelDraft?>(null) }
    var historyContext by remember { mutableStateOf(PriceHistoryContext()) }
    var selectedPriceWindow by remember(defaultPriceWindow) { mutableStateOf(defaultPriceWindow) }
    var showConfirmationSheet by remember { mutableStateOf(false) }
    var showCartDialog by remember(initialOpenCart) { mutableStateOf(initialOpenCart) }
    var localFeedback by remember { mutableStateOf<String?>(null) }
    var parsedFullReceipt by remember { mutableStateOf<ParsedFullReceipt?>(null) }
    var parsedNfceQr by remember { mutableStateOf<ParsedNfceQrCode?>(null) }
    var showReceiptReviewSheet by remember { mutableStateOf(false) }

    LaunchedEffect(localFeedback) {
        if (localFeedback != null) {
            delay(2_800L)
            localFeedback = null
        }
    }

    LaunchedEffect(Unit) {
        historyContext = appState.loadPriceHistoryContext()
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { cameraProviderRef?.unbindAll() }
            textRecognizer.close()
            qrScanner.close()
            cameraExecutor.shutdown()
        }
    }

    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }

    fun captureAndAnalyze() {
        val capture = imageCapture ?: run {
            errorMessage = "Câmera ainda inicializando. Tente novamente."
            return
        }
        if (isProcessing) return
        isProcessing = true
        errorMessage = null

        capture.takePicture(
            cameraExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(imageProxy: ImageProxy) {
                    val rotation = imageProxy.imageInfo.rotationDegrees
                    val bitmap = try {
                        imageProxy.toBitmap()
                    } catch (e: Exception) {
                        null
                    } finally {
                        imageProxy.close()
                    }

                    if (bitmap == null) {
                        mainExecutor.execute {
                            isProcessing = false
                            errorMessage = "Não foi possível ler o quadro da câmera."
                        }
                        return
                    }

                    val uprightWidth = if (rotation == 90 || rotation == 270) {
                        bitmap.height.toDouble()
                    } else {
                        bitmap.width.toDouble()
                    }
                    val uprightHeight = if (rotation == 90 || rotation == 270) {
                        bitmap.width.toDouble()
                    } else {
                        bitmap.height.toDouble()
                    }
                    val inputImage = InputImage.fromBitmap(bitmap, rotation)

                    if (scannerMode == ScannerMode.FULL_RECEIPT) {
                        var ocrTextResult: String? = null
                        var qrResult: ParsedNfceQrCode? = null
                        var pendingTasks = 2

                        fun finishReceiptScan() {
                            pendingTasks--
                            if (pendingTasks > 0) return
                            val receipt = FullReceiptItemParser.parse(
                                rawText = ocrTextResult.orEmpty(),
                                knownUserBrands = historyContext.knownUserBrands,
                            )
                            parsedFullReceipt = receipt
                            parsedNfceQr = qrResult
                            isProcessing = false
                            if (receipt.items.isNotEmpty() || qrResult != null) {
                                showReceiptReviewSheet = true
                            } else {
                                errorMessage = "Nenhum item ou QR Code NFC-e detectado. Aproxime o cupom."
                            }
                        }

                        textRecognizer.process(inputImage)
                            .addOnSuccessListener(mainExecutor) { visionText ->
                                ocrTextResult = visionText.text
                            }
                            .addOnFailureListener(mainExecutor) {
                                errorMessage = "Falha no OCR local do cupom."
                            }
                            .addOnCompleteListener(mainExecutor) { finishReceiptScan() }

                        qrScanner.process(inputImage)
                            .addOnSuccessListener(mainExecutor) { barcodes ->
                                qrResult = barcodes.firstNotNullOfOrNull { barcode ->
                                    barcode.rawValue?.let(NfceQrCodeParser::parse)
                                }
                            }
                            .addOnCompleteListener(mainExecutor) { finishReceiptScan() }
                    } else {
                        textRecognizer.process(inputImage)
                            .addOnSuccessListener(mainExecutor) { visionText ->
                                val blocks = visionText.toOcrTextBlocks(uprightWidth, uprightHeight)
                                val parsed = OcrPriceCandidateParser.parse(
                                    blocks = blocks,
                                    preference = ocrPreference,
                                    roi = SHELF_ROI,
                                )
                                parseResult = parsed
                                val anchorBounds = parsed.suggestedCandidate?.bounds
                                    ?: parsed.candidates.firstOrNull()?.bounds
                                shelfDraft = OcrShelfLabelParser.parse(
                                    blocks = blocks,
                                    knownUserBrands = historyContext.knownUserBrands,
                                    selectedPriceKind = parsed.suggestedCandidate?.priceKind,
                                    roi = SHELF_ROI,
                                    anchorBounds = anchorBounds,
                                )
                                showConfirmationSheet = true
                                if (parsed.candidates.isEmpty()) {
                                    errorMessage = "Nenhum preço detectado. Digite o valor ou refaça a foto."
                                }
                            }
                            .addOnFailureListener(mainExecutor) {
                                errorMessage = "Falha no OCR local. Tente aproximar a etiqueta."
                            }
                            .addOnCompleteListener(mainExecutor) {
                                isProcessing = false
                            }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    mainExecutor.execute {
                        isProcessing = false
                        errorMessage = "Falha ao capturar foto. Tente novamente."
                    }
                }
            },
        )
    }

    val totalCents = remember(sessionItems) { sessionItems.sumOf { it.lineTotalCents } }

    Surface(
        color = JotaTheme.neutrals.bgCanvas,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(JotaTheme.neutrals.bgSurface)
                    .padding(horizontal = JotaSpacing.sm, vertical = JotaSpacing.xs),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .heightIn(min = JotaSpacing.minTouchTarget)
                        .widthIn(min = JotaSpacing.minTouchTarget),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Fechar scanner")
                }
                Text(
                    text = "Scanner de Etiquetas",
                    style = JotaTextStyles.title,
                    color = JotaTheme.neutrals.textPrimary,
                )
                IconButton(
                    onClick = {
                        parseResult = OcrPriceParseResult(
                            candidates = emptyList(),
                            suggestedCandidate = null,
                            requiresUserSelection = false,
                        )
                        shelfDraft = null
                        showConfirmationSheet = true
                    },
                    modifier = Modifier
                        .heightIn(min = JotaSpacing.minTouchTarget)
                        .widthIn(min = JotaSpacing.minTouchTarget),
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = "Digitar preço manualmente")
                }
            }

            // Camera viewport or permission rationale
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                if (hasCameraPermission) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            val previewView = PreviewView(ctx).apply {
                                scaleType = PreviewView.ScaleType.FILL_CENTER
                            }
                            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                            cameraProviderFuture.addListener(
                                {
                                    runCatching {
                                        val cameraProvider = cameraProviderFuture.get()
                                        cameraProviderRef = cameraProvider
                                        val preview = Preview.Builder().build().also {
                                            it.surfaceProvider = previewView.surfaceProvider
                                        }
                                        val capture = ImageCapture.Builder()
                                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                                            .build()
                                        imageCapture = capture
                                        cameraProvider.unbindAll()
                                        cameraRef = cameraProvider.bindToLifecycle(
                                            lifecycleOwner,
                                            CameraSelector.DEFAULT_BACK_CAMERA,
                                            preview,
                                            capture,
                                        )
                                        cameraRef?.cameraControl?.setZoomRatio(if (isZoom2x) 2f else 1f)
                                    }.onFailure {
                                        errorMessage = "Não foi possível iniciar a câmera traseira."
                                    }
                                },
                                mainExecutor,
                            )
                            previewView.setOnTouchListener { view, event ->
                                if (event.action == MotionEvent.ACTION_UP) {
                                    val camera = cameraRef
                                    if (camera != null) {
                                        val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                                        val action = FocusMeteringAction.Builder(point).build()
                                        camera.cameraControl.startFocusAndMetering(action)
                                    }
                                    view.performClick()
                                }
                                true
                            }
                            previewView
                        },
                    )

                    if (scannerMode == ScannerMode.SHELF_LABEL) {
                        val guideColor = MaterialTheme.colorScheme.primary
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val scrim = Color.Black.copy(alpha = 0.42f)
                            val left = (SHELF_ROI.left * size.width).toFloat()
                            val top = (SHELF_ROI.top * size.height).toFloat()
                            val right = (SHELF_ROI.right * size.width).toFloat()
                            val bottom = (SHELF_ROI.bottom * size.height).toFloat()
                            val boxW = right - left
                            val boxH = bottom - top

                            // Outer dimmed bands around the central shelf-label ROI
                            drawRect(color = scrim, topLeft = Offset.Zero, size = Size(size.width, top))
                            drawRect(color = scrim, topLeft = Offset(0f, bottom), size = Size(size.width, size.height - bottom))
                            drawRect(color = scrim, topLeft = Offset(0f, top), size = Size(left, boxH))
                            drawRect(color = scrim, topLeft = Offset(right, top), size = Size(size.width - right, boxH))

                            drawRoundRect(
                                color = Color.White.copy(alpha = 0.75f),
                                topLeft = Offset(left, top),
                                size = Size(boxW, boxH),
                                cornerRadius = CornerRadius(14.dp.toPx()),
                                style = Stroke(width = 1.5.dp.toPx()),
                            )

                            val cornerLen = 24.dp.toPx()
                            val strokeW = 3.5.dp.toPx()
                            // Top-left
                            drawLine(guideColor, Offset(left, top), Offset(left + cornerLen, top), strokeW, StrokeCap.Round)
                            drawLine(guideColor, Offset(left, top), Offset(left, top + cornerLen), strokeW, StrokeCap.Round)
                            // Top-right
                            drawLine(guideColor, Offset(right - cornerLen, top), Offset(right, top), strokeW, StrokeCap.Round)
                            drawLine(guideColor, Offset(right, top), Offset(right, top + cornerLen), strokeW, StrokeCap.Round)
                            // Bottom-left
                            drawLine(guideColor, Offset(left, bottom), Offset(left + cornerLen, bottom), strokeW, StrokeCap.Round)
                            drawLine(guideColor, Offset(left, bottom - cornerLen), Offset(left, bottom), strokeW, StrokeCap.Round)
                            // Bottom-right
                            drawLine(guideColor, Offset(right - cornerLen, bottom), Offset(right, bottom), strokeW, StrokeCap.Round)
                            drawLine(guideColor, Offset(right, bottom - cornerLen), Offset(right, bottom), strokeW, StrokeCap.Round)
                        }
                    }

                    // Subtle alignment guide & status banner
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(JotaSpacing.md),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm)) {
                            ScannerMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = scannerMode == mode,
                                    onClick = {
                                        scannerMode = mode
                                        errorMessage = null
                                    },
                                    label = { Text(mode.label, maxLines = 1) },
                                )
                            }
                            if (scannerMode == ScannerMode.SHELF_LABEL) {
                                FilterChip(
                                    selected = isZoom2x,
                                    onClick = {
                                        isZoom2x = !isZoom2x
                                        cameraRef?.cameraControl?.setZoomRatio(if (isZoom2x) 2f else 1f)
                                    },
                                    label = { Text(if (isZoom2x) "2x" else "1x", maxLines = 1) },
                                )
                            }
                        }
                        Surface(
                            shape = JotaShapes.pill,
                            color = JotaTheme.neutrals.bgSurface.copy(alpha = 0.9f),
                        ) {
                            Text(
                                text = if (scannerMode == ScannerMode.SHELF_LABEL) {
                                    "Centralize a etiqueta na mira e toque para focar"
                                } else {
                                    "Enquadre os itens ou o QR Code do cupom NFC-e"
                                },
                                style = JotaTextStyles.label,
                                color = JotaTheme.neutrals.textPrimary,
                                modifier = Modifier.padding(horizontal = JotaSpacing.md, vertical = JotaSpacing.xs),
                            )
                        }
                        errorMessage?.let { msg ->
                            Surface(
                                shape = JotaShapes.control,
                                color = JotaTheme.semantics.warningContainer,
                            ) {
                                Text(
                                    text = msg,
                                    style = JotaTextStyles.label,
                                    color = JotaTheme.semantics.warning,
                                    modifier = Modifier.padding(horizontal = JotaSpacing.md, vertical = JotaSpacing.xs),
                                )
                            }
                        }
                    }

                    // Capture button overlay
                    Button(
                        onClick = ::captureAndAnalyze,
                        enabled = !isProcessing,
                        shape = JotaShapes.pill,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = JotaSpacing.lg)
                            .heightIn(min = 56.dp),
                    ) {
                        if (isProcessing) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier
                                    .padding(end = JotaSpacing.sm)
                                    .size(18.dp),
                            )
                            Text(
                                if (scannerMode == ScannerMode.SHELF_LABEL) "Lendo etiqueta..." else "Lendo cupom...",
                            )
                        } else {
                            Text(
                                if (scannerMode == ScannerMode.SHELF_LABEL) "Capturar etiqueta" else "Ler cupom / QR",
                            )
                        }
                    }
                } else {
                    CameraPermissionRationale(
                        onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                        onManualEntry = {
                            parseResult = OcrPriceParseResult(emptyList(), null, false)
                            shelfDraft = null
                            showConfirmationSheet = true
                        },
                    )
                }
            }

            localFeedback?.let { feedback ->
                Surface(
                    color = JotaTheme.semantics.incomeContainer,
                    border = BorderStroke(1.dp, JotaTheme.semantics.income),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = feedback,
                        style = JotaTextStyles.label,
                        color = JotaTheme.semantics.income,
                        modifier = Modifier.padding(horizontal = JotaSpacing.lg, vertical = JotaSpacing.sm),
                    )
                }
            }

            // Persistent bottom cart bar bound to real Room ShoppingSession
            Surface(
                color = JotaTheme.neutrals.bgSurface,
                border = BorderStroke(1.dp, JotaTheme.neutrals.borderHairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = JotaSpacing.lg, vertical = JotaSpacing.md)
                        .clickable { showCartDialog = true },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ShoppingCart,
                            contentDescription = "Lista em andamento",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column {
                            Text(
                                text = "${sessionItems.size} ${if (sessionItems.size == 1) "item" else "itens"} na lista (rascunho)",
                                style = JotaTextStyles.label,
                                color = JotaTheme.neutrals.textSecondary,
                            )
                            MoneyText(
                                amountCents = totalCents,
                                masked = hideBalances,
                                style = JotaTextStyles.moneyRow,
                                color = JotaTheme.neutrals.textPrimary,
                            )
                        }
                    }
                    Button(
                        onClick = { showCartDialog = true },
                        enabled = sessionItems.isNotEmpty(),
                        shape = JotaShapes.control,
                        modifier = Modifier.heightIn(min = JotaSpacing.minTouchTarget),
                    ) {
                        Text("Revisar")
                    }
                }
            }
        }
    }

    if (showConfirmationSheet && parseResult != null) {
        OcrConfirmationDialog(
            parseResult = parseResult!!,
            shelfDraft = shelfDraft,
            historyContext = historyContext,
            selectedWindow = selectedPriceWindow,
            onWindowChange = { selectedPriceWindow = it },
            hideBalances = hideBalances,
            onSaveAlias = { sourceKey, targetKey, relation, brandNorm ->
                scope.launch {
                    appState.saveProductAlias(sourceKey, targetKey, relation, brandNorm)
                    historyContext = appState.loadPriceHistoryContext()
                }
            },
            onDismiss = { showConfirmationSheet = false },
            onRetake = {
                showConfirmationSheet = false
                shelfDraft = null
                errorMessage = null
            },
            onAddToCart = { label, unitPriceCents, quantityMilli, priceKind, minQtyMilli, identity ->
                showConfirmationSheet = false
                scope.launch {
                    val sessionId = appState.getOrCreateOpenShoppingSession(openSession?.storeName)
                    appState.addShoppingSessionItem(
                        sessionId = sessionId,
                        label = label,
                        unitPriceCents = unitPriceCents,
                        quantityMilli = quantityMilli,
                        priceKind = priceKind,
                        minQtyMilli = minQtyMilli,
                        candidates = parseResult?.candidates.orEmpty(),
                        identity = identity,
                    )
                    historyContext = appState.loadPriceHistoryContext()
                    localFeedback = "\"$label\" adicionado à lista (rascunho). Toque em Revisar para finalizar."
                }
            },
        )
    }

    if (showCartDialog) {
        ShoppingCartDialog(
            initialStoreName = openSession?.storeName.orEmpty(),
            items = sessionItems,
            categories = categories,
            historyContext = historyContext,
            priceWindow = selectedPriceWindow,
            hideBalances = hideBalances,
            onDismiss = { showCartDialog = false },
            onRemoveItem = { itemId ->
                val sessionId = openSession?.id ?: return@ShoppingCartDialog
                scope.launch {
                    appState.removeShoppingSessionItem(sessionId, itemId)
                    localFeedback = "Item removido da lista."
                }
            },
            onCancelSession = {
                val sessionId = openSession?.id ?: run {
                    showCartDialog = false
                    return@ShoppingCartDialog
                }
                showCartDialog = false
                scope.launch {
                    appState.cancelShoppingSession(sessionId)
                    localFeedback = "Lista de compras cancelada."
                }
            },
            onFinalize = { storeName, categoryId, subcategoryId ->
                val sessionId = openSession?.id ?: return@ShoppingCartDialog
                showCartDialog = false
                scope.launch {
                    if (storeName.isNotBlank()) {
                        appState.updateShoppingSessionStoreName(sessionId, storeName)
                    }
                    val txId = appState.finalizeShoppingSession(sessionId, categoryId, subcategoryId)
                    if (txId != null) {
                        onDismiss()
                    } else {
                        localFeedback = "Não foi possível finalizar: adicione ao menos um item."
                    }
                }
            },
        )
    }

    if (showReceiptReviewSheet && parsedFullReceipt != null) {
        FullReceiptReviewSheet(
            receipt = parsedFullReceipt!!,
            qrCode = parsedNfceQr,
            categories = categories,
            historyContext = historyContext,
            priceWindow = selectedPriceWindow,
            hideBalances = hideBalances,
            onDismiss = { showReceiptReviewSheet = false },
            onImport = { storeName, items, totalCents, catId, subId ->
                showReceiptReviewSheet = false
                scope.launch {
                    val ok = appState.importFullReceiptItems(
                        storeName = storeName,
                        items = items,
                        totalCents = totalCents,
                        categoryId = catId,
                        subcategoryId = subId,
                        nfceAccessKey = parsedNfceQr?.accessKey,
                        occurredAtEpochMs = parsedFullReceipt?.occurredAtEpochMs,
                    )
                    if (ok) {
                        historyContext = appState.loadPriceHistoryContext()
                        onDismiss()
                    }
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FullReceiptReviewSheet(
    receipt: ParsedFullReceipt,
    qrCode: ParsedNfceQrCode?,
    categories: List<CategoryEntity>,
    historyContext: PriceHistoryContext,
    priceWindow: PriceComparisonWindow,
    hideBalances: Boolean,
    onDismiss: () -> Unit,
    onImport: (String, List<ParsedReceiptLineItem>, Long, String, String?) -> Unit,
) {
    var storeName by remember(receipt) { mutableStateOf(receipt.storeName.orEmpty()) }
    var editableItems by remember(receipt) { mutableStateOf(receipt.items) }
    val expenseCategories = remember(categories) {
        categories.filter { it.parentId == null && it.kind == CategoryKind.EXPENSE.name }
    }
    val defaultCatId = remember(expenseCategories) {
        expenseCategories.firstOrNull { it.id == DefaultPfCategories.ALIMENTACAO.id }?.id
            ?: expenseCategories.firstOrNull()?.id
            ?: DefaultPfCategories.ALIMENTACAO.id
    }
    var selectedCategoryId by remember(defaultCatId) { mutableStateOf(defaultCatId) }
    val computedTotal = remember(editableItems) { editableItems.sumOf { it.lineTotalCents } }
    val effectiveTotal = if (computedTotal > 0L) computedTotal else (receipt.declaredTotalCents ?: qrCode?.totalValueCents ?: 0L)

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = JotaTheme.neutrals.bgSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = JotaSpacing.lg)
                .padding(bottom = JotaSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
        ) {
            Text("Revisar Cupom / NFC-e", style = JotaTextStyles.title, color = JotaTheme.neutrals.textPrimary)

            if (qrCode != null) {
                Surface(
                    shape = JotaShapes.control,
                    color = JotaTheme.semantics.incomeContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(JotaSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            "QR NFC-e validado (${qrCode.ufSigla} · ${qrCode.yearMonth})",
                            style = JotaTextStyles.label,
                            color = JotaTheme.semantics.income,
                        )
                        Text(
                            "Chave: ${qrCode.accessKey.take(12)}...${qrCode.accessKey.takeLast(8)}",
                            style = JotaTextStyles.monoMeta,
                            color = JotaTheme.neutrals.textPrimary,
                        )
                    }
                }
            }

            OutlinedTextField(
                value = storeName,
                onValueChange = { storeName = it },
                label = { Text("Estabelecimento") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (expenseCategories.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    expenseCategories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategoryId == cat.id,
                            onClick = { selectedCategoryId = cat.id },
                            label = { Text(cat.name) },
                        )
                    }
                }
            }

            if (editableItems.isEmpty()) {
                Text(
                    "QR lido, mas nenhum item textual foi extraído. Refaça enquadrando a lista de itens.",
                    style = JotaTextStyles.label,
                    color = JotaTheme.semantics.warning,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    items(editableItems) { item ->
                        val cmp = remember(item, historyContext, priceWindow) {
                            ProductPriceHistoryMatcher.compare(
                                current = item.identity,
                                currentPriceCents = item.unitPriceCents,
                                currentTimestampMs = receipt.occurredAtEpochMs ?: System.currentTimeMillis(),
                                history = historyContext.history,
                                window = priceWindow,
                                aliases = historyContext.aliases,
                                knownUserBrands = historyContext.knownUserBrands,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    item.rawDescription,
                                    style = JotaTextStyles.body,
                                    color = JotaTheme.neutrals.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val deltaSuffix = if (cmp.status == PriceComparisonStatus.COMPARED &&
                                    cmp.deltaBps != null &&
                                    cmp.trend != PriceTrend.SAME_PRICE
                                ) {
                                    val arrow = if (cmp.trend == PriceTrend.HIGHER) "↑" else "↓"
                                    " · $arrow ${ProductPriceHistoryMatcher.formatDeltaPercentPtBr(cmp.deltaBps!!)}"
                                } else {
                                    ""
                                }
                                Text(
                                    "${formatQuantityMilli(item.quantityMilli, item.isPerKg)} × ${PtBrNormalizer.formatMoneyCents(item.unitPriceCents, masked = hideBalances)}$deltaSuffix",
                                    style = JotaTextStyles.label,
                                    color = when (cmp.trend) {
                                        PriceTrend.HIGHER -> JotaTheme.semantics.expense
                                        PriceTrend.LOWER -> JotaTheme.semantics.income
                                        else -> JotaTheme.neutrals.textSecondary
                                    },
                                )
                            }
                            MoneyText(
                                amountCents = item.lineTotalCents,
                                masked = hideBalances,
                                style = JotaTextStyles.moneyRow,
                                color = JotaTheme.neutrals.textPrimary,
                            )
                            IconButton(
                                onClick = { editableItems = editableItems.filterNot { it === item } },
                                modifier = Modifier
                                    .heightIn(min = JotaSpacing.minTouchTarget)
                                    .widthIn(min = JotaSpacing.minTouchTarget),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = "Remover ${item.rawDescription}",
                                    tint = JotaTheme.semantics.expense,
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Total (${editableItems.size} itens)", style = JotaTextStyles.title, color = JotaTheme.neutrals.textPrimary)
                MoneyText(
                    amountCents = effectiveTotal,
                    masked = hideBalances,
                    style = JotaTextStyles.title,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Voltar", maxLines = 1) }
                Button(
                    onClick = {
                        val subId = if (selectedCategoryId == DefaultPfCategories.ALIMENTACAO.id) {
                            DefaultPfCategories.ALIMENTACAO_MERCADO.id
                        } else {
                            null
                        }
                        onImport(storeName, editableItems, effectiveTotal, selectedCategoryId, subId)
                    },
                    enabled = editableItems.isNotEmpty() && effectiveTotal > 0L,
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Importar cupom", maxLines = 1) }
            }
        }
    }
}

@Composable
private fun CameraPermissionRationale(
    onRequestPermission: () -> Unit,
    onManualEntry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(JotaSpacing.xl),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Filled.ShoppingCart,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = "Permissão de câmera necessária",
            style = JotaTextStyles.headline,
            color = JotaTheme.neutrals.textPrimary,
            modifier = Modifier.padding(top = JotaSpacing.md),
        )
        Text(
            text = "As fotos são processadas localmente no seu aparelho (ML Kit offline). Nenhuma imagem é enviada ou salva na nuvem.",
            style = JotaTextStyles.body,
            color = JotaTheme.neutrals.textSecondary,
            modifier = Modifier.padding(top = JotaSpacing.sm),
        )
        Button(
            onClick = onRequestPermission,
            shape = JotaShapes.control,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = JotaSpacing.lg)
                .heightIn(min = JotaSpacing.minTouchTarget),
        ) {
            Text("Permitir câmera")
        }
        OutlinedButton(
            onClick = onManualEntry,
            shape = JotaShapes.control,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = JotaSpacing.sm)
                .heightIn(min = JotaSpacing.minTouchTarget),
        ) {
            Text("Adicionar item manualmente")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun OcrConfirmationDialog(
    parseResult: OcrPriceParseResult,
    shelfDraft: ShelfLabelDraft?,
    historyContext: PriceHistoryContext,
    selectedWindow: PriceComparisonWindow,
    onWindowChange: (PriceComparisonWindow) -> Unit,
    hideBalances: Boolean,
    onSaveAlias: (String, String, ProductAliasRelation, String?) -> Unit,
    onDismiss: () -> Unit,
    onRetake: () -> Unit,
    onAddToCart: (String, Long, Long, PriceKind, Long, ParsedProductIdentity) -> Unit,
) {
    val initialCandidate = parseResult.suggestedCandidate
        ?: parseResult.candidates.firstOrNull { it.priceKind != PriceKind.STRIKETHROUGH_OLD }
        ?: parseResult.candidates.firstOrNull()

    var selectedCandidate by remember(parseResult) { mutableStateOf(initialCandidate) }
    var priceText by remember(parseResult) {
        mutableStateOf(
            initialCandidate?.let { PtBrNormalizer.formatMoneyCents(it.priceCents, includeSymbol = false) }.orEmpty(),
        )
    }
    var labelText by remember(parseResult, shelfDraft) {
        mutableStateOf(shelfDraft?.productName.orEmpty())
    }
    var brandText by remember(parseResult, shelfDraft) {
        mutableStateOf(shelfDraft?.brand.orEmpty())
    }
    var isWeightMode by remember(parseResult) {
        mutableStateOf(initialCandidate?.priceKind == PriceKind.PER_KG)
    }
    var quantityMilli by remember(parseResult) {
        mutableLongStateOf(
            initialCandidate?.takeIf { it.priceKind == PriceKind.WHOLESALE }?.minQuantityMilli
                ?: ExactMoneyMath.MILLI_SCALE,
        )
    }

    val parsedPriceCents = PtBrNormalizer.parsePositiveMoneyCents(priceText)
    val effectiveKind = selectedCandidate?.priceKind
        ?: if (isWeightMode) PriceKind.PER_KG else PriceKind.REGULAR
    val effectiveMinQty = selectedCandidate?.minQuantityMilli ?: ExactMoneyMath.MILLI_SCALE

    val currentIdentity = remember(labelText, brandText, isWeightMode, historyContext.knownUserBrands) {
        ProductIdentityParser.parse(
            rawLabel = labelText.trim(),
            explicitBrand = brandText.trim().takeIf { it.isNotEmpty() },
            knownUserBrands = historyContext.knownUserBrands,
            isPerKgHint = isWeightMode,
        )
    }
    val measureSummary = currentIdentity.measureSignature.formatCompactPtBr()
    val priceComparison = remember(
        currentIdentity,
        parsedPriceCents,
        selectedWindow,
        historyContext,
    ) {
        if (parsedPriceCents == null || labelText.isBlank()) {
            null
        } else {
            ProductPriceHistoryMatcher.compare(
                current = currentIdentity,
                currentPriceCents = parsedPriceCents,
                currentTimestampMs = System.currentTimeMillis(),
                history = historyContext.history,
                window = selectedWindow,
                aliases = historyContext.aliases,
                knownUserBrands = historyContext.knownUserBrands,
            )
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = JotaTheme.neutrals.bgSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = JotaSpacing.lg)
                .padding(bottom = JotaSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(JotaSpacing.md),
        ) {
            Text(
                text = if (parseResult.requiresUserSelection) {
                    "Escolha o preço correto"
                } else {
                    "Confirmar item"
                },
                style = JotaTextStyles.title,
                color = JotaTheme.neutrals.textPrimary,
            )

            if (parseResult.candidates.isNotEmpty()) {
                Text(
                    text = if (parseResult.requiresUserSelection) {
                        "Detectamos mais de um preço na etiqueta. Toque no correto:"
                    } else {
                        "Preços detectados:"
                    },
                    style = JotaTextStyles.label,
                    color = JotaTheme.neutrals.textSecondary,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    parseResult.candidates.forEach { candidate ->
                        PriceCandidateChip(
                            candidate = candidate,
                            selected = selectedCandidate == candidate,
                            onClick = {
                                selectedCandidate = candidate
                                priceText = PtBrNormalizer.formatMoneyCents(
                                    candidate.priceCents,
                                    includeSymbol = false,
                                )
                                isWeightMode = candidate.priceKind == PriceKind.PER_KG
                                quantityMilli = if (candidate.priceKind == PriceKind.WHOLESALE) {
                                    candidate.minQuantityMilli
                                } else {
                                    ExactMoneyMath.MILLI_SCALE
                                }
                            },
                        )
                    }
                }
            } else {
                Text(
                    text = "Nenhum preço identificado automaticamente. Digite o valor abaixo.",
                    style = JotaTextStyles.label,
                    color = JotaTheme.semantics.warning,
                )
            }

            OutlinedTextField(
                value = priceText,
                onValueChange = {
                    priceText = it
                    selectedCandidate = null
                },
                label = { Text("Preço unitário (R$)") },
                placeholder = { Text("Ex.: 12,99") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = labelText,
                onValueChange = { labelText = it },
                label = { Text("Produto") },
                placeholder = { Text("Ex.: Arroz Branco Tipo 1 5kg") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = brandText,
                    onValueChange = { brandText = it },
                    label = { Text("Marca (opcional)") },
                    placeholder = { Text("Ex.: Camil") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                if (measureSummary.isNotBlank()) {
                    Surface(
                        shape = JotaShapes.pill,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = measureSummary,
                            style = JotaTextStyles.label,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = JotaSpacing.sm, vertical = JotaSpacing.xs),
                        )
                    }
                }
            }

            if (labelText.isNotBlank() && parsedPriceCents != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    PriceComparisonWindow.entries.forEach { window ->
                        FilterChip(
                            selected = selectedWindow == window,
                            onClick = { onWindowChange(window) },
                            label = { Text(window.labelPtBr) },
                        )
                    }
                }
                priceComparison?.let { comparison ->
                    PriceVariationBanner(
                        comparison = comparison,
                        masked = hideBalances,
                        onConfirmSameProduct = comparison.referenceCanonicalKey?.let { refKey ->
                            {
                                onSaveAlias(
                                    currentIdentity.canonicalProductKey,
                                    refKey,
                                    ProductAliasRelation.SAME_PRODUCT,
                                    currentIdentity.brandNorm,
                                )
                            }
                        },
                        onRejectComparison = comparison.referenceCanonicalKey?.let { refKey ->
                            {
                                onSaveAlias(
                                    currentIdentity.canonicalProductKey,
                                    refKey,
                                    ProductAliasRelation.NOT_SAME,
                                    currentIdentity.brandNorm,
                                )
                            }
                        },
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
            ) {
                FilterChip(
                    selected = !isWeightMode,
                    onClick = {
                        isWeightMode = false
                        quantityMilli = ExactMoneyMath.MILLI_SCALE
                    },
                    label = { Text("Unidade (un)") },
                )
                FilterChip(
                    selected = isWeightMode,
                    onClick = {
                        isWeightMode = true
                        if (quantityMilli < GRAM_STEP_MILLI) quantityMilli = GRAM_STEP_MILLI
                    },
                    label = { Text("Peso (kg)") },
                )
            }

            QuantityStepper(
                quantityMilli = quantityMilli,
                unitPriceCents = parsedPriceCents ?: 0L,
                stepMilli = if (isWeightMode) GRAM_STEP_MILLI else ExactMoneyMath.MILLI_SCALE,
                unitLabel = if (isWeightMode) "kg" else "un",
                onQuantityChange = { quantityMilli = it },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onRetake,
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = null,
                        modifier = Modifier.padding(end = JotaSpacing.xs),
                    )
                    Text("Refazer", maxLines = 1)
                }
                Button(
                    onClick = {
                        val cents = parsedPriceCents ?: return@Button
                        val finalLabel = labelText.trim().ifEmpty { "Item" }
                        onAddToCart(
                            finalLabel,
                            cents,
                            quantityMilli,
                            effectiveKind,
                            effectiveMinQty,
                            currentIdentity,
                        )
                    },
                    enabled = parsedPriceCents != null && quantityMilli > 0L,
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .weight(1.4f)
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) {
                    Text("Adicionar", maxLines = 1)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ShoppingCartDialog(
    initialStoreName: String,
    items: List<ShoppingSessionItemEntity>,
    categories: List<CategoryEntity>,
    historyContext: PriceHistoryContext,
    priceWindow: PriceComparisonWindow,
    hideBalances: Boolean,
    onDismiss: () -> Unit,
    onRemoveItem: (String) -> Unit,
    onCancelSession: () -> Unit,
    onFinalize: (String, String, String?) -> Unit,
) {
    var storeName by remember(initialStoreName) { mutableStateOf(initialStoreName) }
    val expenseCategories = remember(categories) {
        categories.filter { it.parentId == null && it.kind == CategoryKind.EXPENSE.name }
    }
    val defaultCatId = remember(expenseCategories) {
        expenseCategories.firstOrNull { it.id == DefaultPfCategories.ALIMENTACAO.id }?.id
            ?: expenseCategories.firstOrNull()?.id
            ?: DefaultPfCategories.ALIMENTACAO.id
    }
    var selectedCategoryId by remember(defaultCatId) { mutableStateOf(defaultCatId) }
    val totalCents = remember(items) { items.sumOf { it.lineTotalCents } }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = JotaTheme.neutrals.bgSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = JotaSpacing.lg)
                .padding(bottom = JotaSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(JotaSpacing.md),
        ) {
            Text(
                text = "Lista em andamento (rascunho)",
                style = JotaTextStyles.title,
                color = JotaTheme.neutrals.textPrimary,
            )
            Text(
                text = "Ainda não lançada no Extrato. Ao finalizar, o total vira uma despesa confirmada.",
                style = JotaTextStyles.label,
                color = JotaTheme.neutrals.textSecondary,
            )

            OutlinedTextField(
                value = storeName,
                onValueChange = { storeName = it },
                label = { Text("Estabelecimento (opcional)") },
                placeholder = { Text("Ex.: Mercado Bairro") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (expenseCategories.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    expenseCategories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategoryId == cat.id,
                            onClick = { selectedCategoryId = cat.id },
                            label = { Text(cat.name) },
                        )
                    }
                }
            }

            if (items.isEmpty()) {
                Text(
                    text = "Nenhum item adicionado ainda.",
                    style = JotaTextStyles.body,
                    color = JotaTheme.neutrals.textSecondary,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(JotaSpacing.xs),
                ) {
                    items(items, key = { it.id }) { item ->
                        val qtyLabel = formatQuantityMilli(item.quantityMilli, item.isPerKg || item.priceKind == PriceKind.PER_KG.name)
                        val itemComparison = remember(item, historyContext, priceWindow) {
                            val parsed = ProductIdentityParser.parse(
                                rawLabel = item.label,
                                explicitBrand = item.brandRaw,
                                knownUserBrands = historyContext.knownUserBrands,
                                isPerKgHint = item.isPerKg || item.priceKind == PriceKind.PER_KG.name,
                            )
                            val dosageUnit = item.dosageUnit?.let { raw -> runCatching { DosageUnit.valueOf(raw) }.getOrNull() }
                            val storedIdentity = if (item.canonicalProductKey.isNotBlank()) {
                                parsed.copy(
                                    canonicalProductKey = item.canonicalProductKey,
                                    measureSignature = ProductMeasureSignature(
                                        dosageMcg = item.dosageMcg,
                                        dosageUnit = dosageUnit,
                                        massMg = item.massMg,
                                        volumeMicroL = item.volumeMicroL,
                                        packCount = item.packCount,
                                        isPerKg = item.isPerKg,
                                    ),
                                )
                            } else {
                                parsed
                            }
                            ProductPriceHistoryMatcher.compare(
                                current = storedIdentity,
                                currentPriceCents = item.unitPriceCents,
                                currentTimestampMs = item.createdAt,
                                history = historyContext.history,
                                window = priceWindow,
                                aliases = historyContext.aliases,
                                knownUserBrands = historyContext.knownUserBrands,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.label,
                                    style = JotaTextStyles.body,
                                    color = JotaTheme.neutrals.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val deltaBadge = if (itemComparison.status != PriceComparisonStatus.NO_HISTORY &&
                                    itemComparison.deltaBps != null &&
                                    itemComparison.trend != PriceTrend.SAME_PRICE
                                ) {
                                    val arrow = if (itemComparison.trend == PriceTrend.HIGHER) "↑" else "↓"
                                    " · $arrow ${ProductPriceHistoryMatcher.formatDeltaPercentPtBr(itemComparison.deltaBps!!)}"
                                } else {
                                    ""
                                }
                                Text(
                                    text = "$qtyLabel × ${PtBrNormalizer.formatMoneyCents(item.unitPriceCents, masked = hideBalances)}$deltaBadge",
                                    style = JotaTextStyles.label.copy(fontFeatureSettings = "tnum"),
                                    color = when (itemComparison.trend) {
                                        PriceTrend.HIGHER -> JotaTheme.semantics.expense
                                        PriceTrend.LOWER -> JotaTheme.semantics.income
                                        else -> JotaTheme.neutrals.textSecondary
                                    },
                                )
                            }
                            MoneyText(
                                amountCents = item.lineTotalCents,
                                masked = hideBalances,
                                style = JotaTextStyles.moneyRow,
                                color = JotaTheme.neutrals.textPrimary,
                            )
                            IconButton(
                                onClick = { onRemoveItem(item.id) },
                                modifier = Modifier
                                    .heightIn(min = JotaSpacing.minTouchTarget)
                                    .widthIn(min = JotaSpacing.minTouchTarget),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = "Remover ${item.label}",
                                    tint = JotaTheme.semantics.expense,
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Subtotal da lista", style = JotaTextStyles.title, color = JotaTheme.neutrals.textPrimary)
                MoneyText(
                    amountCents = totalCents,
                    masked = hideBalances,
                    style = JotaTextStyles.title,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(JotaSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (items.isNotEmpty()) {
                    TextButton(
                        onClick = onCancelSession,
                        modifier = Modifier.heightIn(min = JotaSpacing.minTouchTarget),
                    ) {
                        Text("Cancelar", color = JotaTheme.semantics.expense, maxLines = 1)
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = JotaSpacing.minTouchTarget),
                ) { Text("Voltar", maxLines = 1) }
                Button(
                    onClick = {
                        val subId = if (selectedCategoryId == DefaultPfCategories.ALIMENTACAO.id) {
                            DefaultPfCategories.ALIMENTACAO_MERCADO.id
                        } else {
                            null
                        }
                        onFinalize(storeName, selectedCategoryId, subId)
                    },
                    enabled = items.isNotEmpty() && totalCents > 0L,
                    shape = JotaShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = JotaSpacing.minTouchTarget),
                ) {
                    Text("Finalizar e lançar", maxLines = 1)
                }
            }
        }
    }
}

private fun formatQuantityMilli(quantityMilli: Long, isWeight: Boolean): String {
    return if (!isWeight && quantityMilli % ExactMoneyMath.MILLI_SCALE == 0L) {
        "${quantityMilli / ExactMoneyMath.MILLI_SCALE} un"
    } else {
        val whole = quantityMilli / ExactMoneyMath.MILLI_SCALE
        val frac = (quantityMilli % ExactMoneyMath.MILLI_SCALE).toString().padStart(3, '0')
        "$whole,$frac ${if (isWeight) "kg" else "un"}"
    }
}

private fun Text.toOcrTextBlocks(imageWidth: Double, imageHeight: Double): List<OcrTextBlock> {
    if (imageWidth <= 0.0 || imageHeight <= 0.0) return emptyList()
    return textBlocks.flatMap { block ->
        val lines = block.lines
        if (lines.isNotEmpty()) {
            lines.mapNotNull { line ->
                val box = line.boundingBox ?: block.boundingBox ?: return@mapNotNull null
                val left = (box.left.toDouble() / imageWidth).coerceIn(0.0, 1.0)
                val top = (box.top.toDouble() / imageHeight).coerceIn(0.0, 1.0)
                val right = (box.right.toDouble() / imageWidth).coerceIn(left, 1.0)
                val bottom = (box.bottom.toDouble() / imageHeight).coerceIn(top, 1.0)
                OcrTextBlock(
                    text = line.text,
                    bounds = NormalizedBounds(left = left, top = top, right = right, bottom = bottom),
                )
            }
        } else {
            val box = block.boundingBox ?: return@flatMap emptyList()
            val left = (box.left.toDouble() / imageWidth).coerceIn(0.0, 1.0)
            val top = (box.top.toDouble() / imageHeight).coerceIn(0.0, 1.0)
            val right = (box.right.toDouble() / imageWidth).coerceIn(left, 1.0)
            val bottom = (box.bottom.toDouble() / imageHeight).coerceIn(top, 1.0)
            listOf(
                OcrTextBlock(
                    text = block.text,
                    bounds = NormalizedBounds(left = left, top = top, right = right, bottom = bottom),
                ),
            )
        }
    }
}
