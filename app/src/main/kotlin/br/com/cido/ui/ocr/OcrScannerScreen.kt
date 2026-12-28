package br.com.cido.ui.ocr

import br.com.cido.core.domain.price.ProductNameConfidence
import br.com.cido.core.domain.model.PricingTier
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import br.com.cido.core.data.local.entity.CategoryEntity
import br.com.cido.core.data.local.entity.ShoppingSessionItemEntity
import br.com.cido.core.designsystem.components.MoneyText
import br.com.cido.core.designsystem.components.PriceCandidateChip
import br.com.cido.core.designsystem.components.PriceVariationBanner
import br.com.cido.core.designsystem.components.QuantityStepper
import br.com.cido.core.designsystem.theme.CidoShapes
import br.com.cido.core.designsystem.theme.CidoSpacing
import br.com.cido.core.designsystem.theme.CidoTextStyles
import br.com.cido.core.designsystem.theme.CidoTheme
import br.com.cido.core.domain.catalog.DefaultPfCategories
import br.com.cido.core.domain.model.CategoryKind
import br.com.cido.core.domain.model.ExactMoneyMath
import br.com.cido.core.domain.model.NormalizedBounds
import br.com.cido.core.domain.model.OcrPriceCandidate
import br.com.cido.core.domain.model.OcrPriceParseResult
import br.com.cido.core.domain.model.OcrPricePreference
import br.com.cido.core.domain.model.OcrTextBlock
import br.com.cido.core.domain.model.PriceKind
import br.com.cido.core.domain.normalize.PtBrNormalizer
import br.com.cido.core.domain.ocr.OcrPriceCandidateParser
import br.com.cido.core.domain.price.BarcodeClassification
import br.com.cido.core.domain.price.BarcodeClassifier
import br.com.cido.core.domain.price.DosageUnit
import br.com.cido.core.domain.price.HistoricalProductPrice
import br.com.cido.core.domain.price.OcrShelfLabelParser
import br.com.cido.core.domain.price.ParsedProductIdentity
import br.com.cido.core.domain.price.PriceComparisonStatus
import br.com.cido.core.domain.price.PriceComparisonWindow
import br.com.cido.core.domain.price.PriceTrend
import br.com.cido.core.domain.price.ProductAliasRelation
import br.com.cido.core.domain.price.ProductIdentityParser
import br.com.cido.core.domain.price.ProductMeasureSignature
import br.com.cido.core.domain.price.ProductPriceHistoryMatcher
import br.com.cido.core.domain.price.ShelfLabelDraft
import br.com.cido.core.domain.receipt.FullReceiptItemParser
import br.com.cido.core.domain.receipt.NfceQrCodeParser
import br.com.cido.core.domain.receipt.ParsedFullReceipt
import br.com.cido.core.domain.receipt.ParsedNfceQrCode
import br.com.cido.core.domain.receipt.ParsedReceiptLineItem
import br.com.cido.core.domain.receipt.ReceiptMultiPhotoStitcher
import br.com.cido.core.domain.receipt.StitchWarning
import br.com.cido.core.domain.receipt.StitchedReceiptResult
import br.com.cido.core.domain.receipt.StitchedReceiptSegment
import br.com.cido.ui.state.CidoUiFormatters
import br.com.cido.ui.state.MarketScannerViewModel
import br.com.cido.ui.state.PriceHistoryContext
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
 * [br.com.cido.core.data.local.entity.ShoppingSessionEntity].
 */
@Composable
fun OcrScannerScreen(
    viewModel: MarketScannerViewModel,
    ocrPreference: OcrPricePreference,
    defaultPriceWindow: PriceComparisonWindow = PriceComparisonWindow.LAST_PURCHASE,
    hideBalances: Boolean = false,
    initialReceipt: Boolean = false,
    receiptTargetTxId: String? = null,
    onSelectReceiptTargetTxId: (String?) -> Unit = {},
    onCart: () -> Unit,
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

    val categories by viewModel.categories.collectAsStateWithLifecycle(initialValue = emptyList())
    val openSession by viewModel.openShoppingSession.collectAsStateWithLifecycle(initialValue = null)
    val sessionItemsFlow = remember(openSession?.id) {
        openSession?.id?.let { viewModel.observeShoppingItems(it) } ?: flowOf(emptyList())
    }
    val sessionItems by sessionItemsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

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
    val shelfBarcodeScanner = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(
                    Barcode.FORMAT_EAN_13,
                    Barcode.FORMAT_EAN_8,
                    Barcode.FORMAT_UPC_A,
                )
                .build(),
        )
    }
    var purchase by remember { mutableStateOf<br.com.cido.core.data.repository.Purchase?>(null) }
    LaunchedEffect(receiptTargetTxId) {
        purchase = receiptTargetTxId?.let { viewModel.loadPurchase(it) }
    }
    var scannerMode by remember {
        mutableStateOf(if (receiptTargetTxId != null || initialReceipt) ScannerMode.FULL_RECEIPT else ScannerMode.SHELF_LABEL)
    }
    var cameraProviderRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var isZoom2x by remember { mutableStateOf(false) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var isProcessing by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var parseResult by remember { mutableStateOf<OcrPriceParseResult?>(null) }
    var shelfDraft by remember { mutableStateOf<ShelfLabelDraft?>(null) }
    var detectedEanGtin by remember { mutableStateOf<String?>(null) }
    var detectedStoreInternalCode by remember { mutableStateOf<String?>(null) }
    var historyContext by remember { mutableStateOf(PriceHistoryContext()) }
    var selectedPriceWindow by remember(defaultPriceWindow) { mutableStateOf(defaultPriceWindow) }
    var showConfirmationSheet by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    var localFeedback by remember { mutableStateOf<String?>(null) }
    var receiptSegments by remember { mutableStateOf<List<StitchedReceiptSegment>>(emptyList()) }
    var stitchedReceiptResult by remember { mutableStateOf<StitchedReceiptResult?>(null) }
    var capturingNextSegment by remember { mutableStateOf(false) }
    var parsedFullReceipt by remember { mutableStateOf<ParsedFullReceipt?>(null) }
    var parsedNfceQr by remember { mutableStateOf<ParsedNfceQrCode?>(null) }
    var showReceiptReviewSheet by remember { mutableStateOf(false) }

    fun resetReceiptStitching() {
        receiptSegments = emptyList()
        stitchedReceiptResult = null
        capturingNextSegment = false
    }

    LaunchedEffect(localFeedback) {
        if (localFeedback != null) {
            delay(2_800L)
            localFeedback = null
        }
    }

    LaunchedEffect(Unit) {
        historyContext = viewModel.loadPriceHistoryContext()
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { cameraProviderRef?.unbindAll() }
            textRecognizer.close()
            qrScanner.close()
            shelfBarcodeScanner.close()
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
                            val segmentReceipt = FullReceiptItemParser.parse(
                                rawText = ocrTextResult.orEmpty(),
                                knownUserBrands = historyContext.knownUserBrands,
                            )
                            val activeSegments = if (capturingNextSegment && receiptSegments.isNotEmpty()) {
                                receiptSegments + StitchedReceiptSegment(
                                    segmentIndex = receiptSegments.size + 1,
                                    receipt = segmentReceipt,
                                )
                            } else {
                                listOf(StitchedReceiptSegment(segmentIndex = 1, receipt = segmentReceipt))
                            }
                            scope.launch {
                                try {
                                    val stitched = ReceiptMultiPhotoStitcher.stitch(activeSegments)
                                    val (enriched, _) = viewModel.enrichReceiptForStore(
                                        storeName = purchase?.session?.storeName ?: stitched.receipt.storeName,
                                        receipt = stitched.receipt,
                                    )
                                    val hasNewData = segmentReceipt.items.isNotEmpty() ||
                                        segmentReceipt.declaredTotalCents != null ||
                                        qrResult != null
                                    if (hasNewData) {
                                        receiptSegments = activeSegments
                                        stitchedReceiptResult = stitched.copy(receipt = enriched)
                                        parsedFullReceipt = enriched
                                        parsedNfceQr = qrResult ?: if (capturingNextSegment) parsedNfceQr else null
                                        capturingNextSegment = false
                                        showReceiptReviewSheet = true
                                    } else {
                                        errorMessage = if (capturingNextSegment) {
                                            "Nenhum item novo ou rodapé detectado neste trecho. Tente novamente."
                                        } else {
                                            "Nenhum item ou QR Code NFC-e detectado. Aproxime o cupom."
                                        }
                                    }
                                } finally {
                                    isProcessing = false
                                }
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
                        var visionTextResult: Text? = null
                        var detectedBarcodes: List<BarcodeClassification> = emptyList()
                        var pendingTasks = 2

                        fun finishShelfScan() {
                            pendingTasks--
                            if (pendingTasks > 0) return
                            val visionText = visionTextResult
                            val blocks = visionText?.toOcrTextBlocks(uprightWidth, uprightHeight).orEmpty()
                            val parsed = OcrPriceCandidateParser.parse(
                                blocks = blocks,
                                preference = ocrPreference,
                                roi = SHELF_ROI,
                            )
                            val anchorBounds = parsed.suggestedCandidate?.bounds
                                ?: parsed.candidates.firstOrNull()?.bounds
                            val rawDraft = OcrShelfLabelParser.parse(
                                blocks = blocks,
                                knownUserBrands = historyContext.knownUserBrands,
                                selectedPriceKind = parsed.suggestedCandidate?.priceKind,
                                roi = SHELF_ROI,
                                anchorBounds = anchorBounds,
                            )
                            val candidatesFromText = if (detectedBarcodes.isEmpty()) {
                                BarcodeClassifier.extractGs1BarcodesFromText(visionText?.text.orEmpty())
                            } else {
                                emptyList()
                            }
                            val allClassified = detectedBarcodes + candidatesFromText
                            val gtinHit = allClassified.filterIsInstance<BarcodeClassification.GlobalGtin>().firstOrNull()
                            val scaleHit = allClassified.filterIsInstance<BarcodeClassification.ScaleVariableBarcode>().firstOrNull()

                            scope.launch {
                                try {
                                    var resolvedDraft = rawDraft
                                    var ean: String? = null
                                    var internalCode: String? = null
                                    when {
                                        gtinHit != null -> {
                                            ean = gtinHit.storageCode
                                            val fromCatalog = viewModel.resolveShelfGtinDraft(
                                                classified = gtinHit,
                                                rawDraft = rawDraft,
                                                knownUserBrands = historyContext.knownUserBrands,
                                            )
                                            if (fromCatalog != null) resolvedDraft = fromCatalog
                                        }
                                        scaleHit != null -> {
                                            val code = scaleHit.itemCode4.trimStart('0').ifEmpty { "0" }
                                            internalCode = code
                                            val learned = viewModel.resolveShelfScaleProduct(openSession?.storeName, code)
                                            if (learned != null) {
                                                val learnedIdentity = ProductIdentityParser.parse(
                                                    rawLabel = learned.displayTitle,
                                                    explicitBrand = learned.brandDisplay,
                                                    knownUserBrands = historyContext.knownUserBrands,
                                                    isPerKgHint = learned.isPerKg,
                                                )
                                                resolvedDraft = ShelfLabelDraft(
                                                    productName = learned.displayTitle,
                                                    brand = learned.brandDisplay,
                                                    identity = learnedIdentity,
                                                )
                                            }
                                        }
                                    }
                                    parseResult = parsed
                                    shelfDraft = resolvedDraft
                                    detectedEanGtin = ean
                                    detectedStoreInternalCode = internalCode
                                    showConfirmationSheet = true
                                    if (parsed.candidates.isEmpty()) {
                                        errorMessage = "Nenhum preço detectado. Digite o valor ou refaça a foto."
                                    }
                                } finally {
                                    isProcessing = false
                                }
                            }
                        }

                        textRecognizer.process(inputImage)
                            .addOnSuccessListener(mainExecutor) { visionText ->
                                visionTextResult = visionText
                            }
                            .addOnFailureListener(mainExecutor) {
                                errorMessage = "Falha no OCR local. Tente aproximar a etiqueta."
                            }
                            .addOnCompleteListener(mainExecutor) { finishShelfScan() }

                        shelfBarcodeScanner.process(inputImage)
                            .addOnSuccessListener(mainExecutor) { barcodes ->
                                detectedBarcodes = barcodes.mapNotNull { barcode ->
                                    barcode.rawValue?.let(BarcodeClassifier::classify)
                                }.filter {
                                    it is BarcodeClassification.GlobalGtin ||
                                        it is BarcodeClassification.ScaleVariableBarcode
                                }
                            }
                            .addOnCompleteListener(mainExecutor) { finishShelfScan() }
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
        color = CidoTheme.neutrals.bgCanvas,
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
                    .background(CidoTheme.neutrals.bgSurface)
                    .padding(horizontal = CidoSpacing.sm, vertical = CidoSpacing.xs),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .heightIn(min = CidoSpacing.minTouchTarget)
                        .widthIn(min = CidoSpacing.minTouchTarget),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Fechar scanner")
                }
                Text(
                    text = if (scannerMode == ScannerMode.SHELF_LABEL) "Etiqueta" else "Nota fiscal",
                    style = CidoTextStyles.title,
                    color = CidoTheme.neutrals.textPrimary,
                )
                IconButton(
                    onClick = {
                        parseResult = OcrPriceParseResult(
                            candidates = emptyList(),
                            suggestedCandidate = null,
                            requiresUserSelection = false,
                        )
                        shelfDraft = null
                        detectedEanGtin = null
                        detectedStoreInternalCode = null
                        showConfirmationSheet = true
                    },
                    modifier = Modifier
                        .heightIn(min = CidoSpacing.minTouchTarget)
                        .widthIn(min = CidoSpacing.minTouchTarget),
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
                            .padding(CidoSpacing.md),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm)) {
                            ScannerMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = scannerMode == mode,
                                    onClick = {
                                        if (scannerMode != mode) {
                                            resetReceiptStitching()
                                        }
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
                            shape = CidoShapes.pill,
                            color = CidoTheme.neutrals.bgSurface.copy(alpha = 0.9f),
                        ) {
                            Text(
                                text = if (scannerMode == ScannerMode.SHELF_LABEL) {
                                    "Centralize a etiqueta na mira e toque para focar"
                                } else if (capturingNextSegment) {
                                    "Trecho ${receiptSegments.size + 1} · enquadre os próximos itens ou o rodapé"
                                } else {
                                    "Enquadre os itens ou o QR Code do cupom NFC-e"
                                },
                                style = CidoTextStyles.label,
                                color = CidoTheme.neutrals.textPrimary,
                                modifier = Modifier.padding(horizontal = CidoSpacing.md, vertical = CidoSpacing.xs),
                            )
                        }
                        errorMessage?.let { msg ->
                            Surface(
                                shape = CidoShapes.control,
                                color = CidoTheme.semantics.warningContainer,
                            ) {
                                Text(
                                    text = msg,
                                    style = CidoTextStyles.label,
                                    color = CidoTheme.semantics.warning,
                                    modifier = Modifier.padding(horizontal = CidoSpacing.md, vertical = CidoSpacing.xs),
                                )
                            }
                        }
                    }

                    // Capture button overlay
                    Button(
                        onClick = ::captureAndAnalyze,
                        enabled = !isProcessing,
                        shape = CidoShapes.pill,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = CidoSpacing.lg)
                            .heightIn(min = 56.dp),
                    ) {
                        if (isProcessing) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier
                                    .padding(end = CidoSpacing.sm)
                                    .size(18.dp),
                            )
                            Text(
                                if (scannerMode == ScannerMode.SHELF_LABEL) "Lendo etiqueta..." else "Lendo cupom...",
                            )
                        } else {
                            Text(
                                if (scannerMode == ScannerMode.SHELF_LABEL) {
                                    "Capturar etiqueta"
                                } else if (capturingNextSegment) {
                                    "Capturar trecho ${receiptSegments.size + 1}"
                                } else {
                                    "Ler cupom / QR"
                                },
                            )
                        }
                    }
                } else {
                    CameraPermissionRationale(
                        onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                        onManualEntry = {
                            parseResult = OcrPriceParseResult(emptyList(), null, false)
                            shelfDraft = null
                            detectedEanGtin = null
                            detectedStoreInternalCode = null
                            showConfirmationSheet = true
                        },
                    )
                }
            }

            localFeedback?.let { feedback ->
                Surface(
                    color = CidoTheme.semantics.incomeContainer,
                    border = BorderStroke(1.dp, CidoTheme.semantics.income),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = feedback,
                        style = CidoTextStyles.label,
                        color = CidoTheme.semantics.income,
                        modifier = Modifier.padding(horizontal = CidoSpacing.lg, vertical = CidoSpacing.sm),
                    )
                }
            }

            // Persistent bottom cart bar bound to real Room ShoppingSession
            Surface(
                color = CidoTheme.neutrals.bgSurface,
                border = BorderStroke(1.dp, CidoTheme.neutrals.borderHairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = CidoSpacing.lg, vertical = CidoSpacing.md)
                        .clickable { onCart() },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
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
                                text = "${sessionItems.size} ${if (sessionItems.size == 1) "item" else "itens"} no cupom",
                                style = CidoTextStyles.label,
                                color = CidoTheme.neutrals.textSecondary,
                            )
                            MoneyText(
                                amountCents = totalCents,
                                masked = hideBalances,
                                style = CidoTextStyles.moneyRow,
                                color = CidoTheme.neutrals.textPrimary,
                            )
                        }
                    }
                    Button(
                        onClick = { onCart() },
                        enabled = sessionItems.isNotEmpty(),
                        shape = CidoShapes.control,
                        modifier = Modifier.heightIn(min = CidoSpacing.minTouchTarget),
                    ) {
                        Text("Revisar")
                    }
                }
            }
        }
    }

    if (showConfirmationSheet && parseResult != null) {
        OcrConfirmationDialog(
            viewModel = viewModel,
            parseResult = parseResult!!,
            shelfDraft = shelfDraft,
            detectedEanGtin = detectedEanGtin,
            detectedStoreInternalCode = detectedStoreInternalCode,
            historyContext = historyContext,
            selectedWindow = selectedPriceWindow,
            onWindowChange = { selectedPriceWindow = it },
            hideBalances = hideBalances,
            onSaveAlias = { sourceKey, targetKey, relation, brandNorm ->
                scope.launch {
                    viewModel.saveProductAlias(sourceKey, targetKey, relation, brandNorm)
                    historyContext = viewModel.loadPriceHistoryContext()
                }
            },
            onDismiss = { showConfirmationSheet = false },
            onRetake = {
                showConfirmationSheet = false
                shelfDraft = null
                detectedEanGtin = null
                detectedStoreInternalCode = null
                errorMessage = null
            },
            onAddToCart = { label, unitPriceCents, quantityMilli, priceKind, minQtyMilli, identity ->
                val eanToSave = detectedEanGtin
                val internalToSave = detectedStoreInternalCode
                showConfirmationSheet = false
                detectedEanGtin = null
                detectedStoreInternalCode = null
                scope.launch {
                    val sessionId = viewModel.getOrCreateOpenShoppingSession(openSession?.storeName)
                    viewModel.addShoppingSessionItem(
                        sessionId = sessionId,
                        label = label,
                        unitPriceCents = unitPriceCents,
                        quantityMilli = quantityMilli,
                        priceKind = priceKind,
                        minQtyMilli = minQtyMilli,
                        candidates = parseResult?.candidates.orEmpty(),
                        identity = identity,
                        originalKey = shelfDraft?.identity?.canonicalProductKey,
                        nameEdited = shelfDraft?.let { label != it.productName || identity.brandRaw != it.identity.brandRaw } == true,
                        eanGtin = eanToSave,
                        storeInternalCode = internalToSave,
                    )
                    historyContext = viewModel.loadPriceHistoryContext()
                    localFeedback = "\"$label\" no cupom. Leia outra etiqueta ou toque em Revisar."
                }
            },
        )
    }

    if (showReceiptReviewSheet && parsedFullReceipt != null) {
        val target = purchase
        if (target != null) {
            br.com.cido.ui.extrato.ReconciliationDialog(
                purchase = target,
                original = parsedFullReceipt!!,
                key = parsedNfceQr?.accessKey,
                masked = hideBalances,
                onApplyReceipt = viewModel::applyReceiptToPurchase,
                close = {
                    showReceiptReviewSheet = false
                    resetReceiptStitching()
                },
                applied = {
                    resetReceiptStitching()
                    onDismiss()
                },
                stitchWarnings = stitchedReceiptResult?.warnings.orEmpty(),
                onCaptureNextSegment = {
                    showReceiptReviewSheet = false
                    capturingNextSegment = true
                    errorMessage = null
                },
            )
        } else FullReceiptReviewSheet(
            viewModel = viewModel,
            choose = { selectedPurchase ->
                purchase = selectedPurchase
                onSelectReceiptTargetTxId(selectedPurchase.session.transactionId)
            },
            receipt = parsedFullReceipt!!,
            stitchedResult = stitchedReceiptResult,
            qrCode = parsedNfceQr,
            categories = categories,
            historyContext = historyContext,
            priceWindow = selectedPriceWindow,
            hideBalances = hideBalances,
            onAddNextSegment = {
                showReceiptReviewSheet = false
                capturingNextSegment = true
                errorMessage = null
            },
            onDismiss = {
                showReceiptReviewSheet = false
                resetReceiptStitching()
            },
            onImport = { storeName, items, totalCents, catId, subId ->
                showReceiptReviewSheet = false
                val receiptSnapshot = parsedFullReceipt?.takeIf { it.items == items }
                val accessKeySnapshot = parsedNfceQr?.accessKey
                val occurredAtSnapshot = parsedFullReceipt?.occurredAtEpochMs
                resetReceiptStitching()
                scope.launch {
                    val ok = viewModel.importFullReceiptItems(
                        storeName = storeName,
                        items = items,
                        totalCents = totalCents,
                        categoryId = catId,
                        subcategoryId = subId,
                        receipt = receiptSnapshot,
                        nfceAccessKey = accessKeySnapshot,
                        occurredAtEpochMs = occurredAtSnapshot,
                    )
                    if (ok) {
                        historyContext = viewModel.loadPriceHistoryContext()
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
    viewModel: MarketScannerViewModel,
    choose: (br.com.cido.core.data.repository.Purchase) -> Unit,
    receipt: ParsedFullReceipt,
    stitchedResult: StitchedReceiptResult?,
    qrCode: ParsedNfceQrCode?,
    categories: List<CategoryEntity>,
    historyContext: PriceHistoryContext,
    priceWindow: PriceComparisonWindow,
    hideBalances: Boolean,
    onAddNextSegment: () -> Unit,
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
    val effectiveTotal = if (editableItems == receipt.items) {
        receipt.payableTotalCents ?: qrCode?.totalValueCents ?: computedTotal
    } else computedTotal

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CidoTheme.neutrals.bgSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CidoSpacing.lg)
                .padding(bottom = CidoSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
        ) {
            Text("Revisar Cupom / NFC-e", style = CidoTextStyles.title, color = CidoTheme.neutrals.textPrimary)

            var choosing by remember { mutableStateOf(false) }
            if (receipt.items.isNotEmpty()) {
                TextButton(onClick = { choosing = true }) { Text("Conferir compra existente") }
            }
            if (choosing) {
                val scope = rememberCoroutineScope()
                var sessions by remember { mutableStateOf<List<br.com.cido.core.data.local.entity.ShoppingSessionEntity>>(emptyList()) }
                LaunchedEffect(Unit) { sessions = viewModel.recentPurchases() }
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { choosing = false },
                    title = { Text("Compras recentes") },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            if (sessions.isEmpty()) Text("Nenhuma compra encontrada.")
                            sessions.forEach { session ->
                                TextButton(onClick = {
                                    scope.launch { session.transactionId?.let { viewModel.loadPurchase(it) }?.let(choose) }
                                }) {
                                    Text(CidoUiFormatters.formatShortDatePtBr(session.startedAt) + " · " +
                                        session.storeName.orEmpty() + " · " +
                                        PtBrNormalizer.formatMoneyCents(session.totalCents, masked = hideBalances))
                                }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { choosing = false }) { Text("Voltar") } },
                )
            }
            if (qrCode != null) {
                Surface(
                    shape = CidoShapes.control,
                    color = CidoTheme.semantics.incomeContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(CidoSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            "QR NFC-e validado (${qrCode.ufSigla} · ${qrCode.yearMonth})",
                            style = CidoTextStyles.label,
                            color = CidoTheme.semantics.income,
                        )
                        Text(
                            "Chave: ${qrCode.accessKey.take(12)}...${qrCode.accessKey.takeLast(8)}",
                            style = CidoTextStyles.monoMeta,
                            color = CidoTheme.neutrals.textPrimary,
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
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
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
                    style = CidoTextStyles.label,
                    color = CidoTheme.semantics.warning,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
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
                                    style = CidoTextStyles.body,
                                    color = CidoTheme.neutrals.textPrimary,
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
                                    style = CidoTextStyles.label,
                                    color = when (cmp.trend) {
                                        PriceTrend.HIGHER -> CidoTheme.semantics.expense
                                        PriceTrend.LOWER -> CidoTheme.semantics.income
                                        else -> CidoTheme.neutrals.textSecondary
                                    },
                                )
                            }
                            MoneyText(
                                amountCents = item.lineTotalCents,
                                masked = hideBalances,
                                style = CidoTextStyles.moneyRow,
                                color = CidoTheme.neutrals.textPrimary,
                            )
                            IconButton(
                                onClick = { editableItems = editableItems.filterNot { it === item } },
                                modifier = Modifier
                                    .heightIn(min = CidoSpacing.minTouchTarget)
                                    .widthIn(min = CidoSpacing.minTouchTarget),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = "Remover ${item.rawDescription}",
                                    tint = CidoTheme.semantics.expense,
                                )
                            }
                        }
                    }
                }
            }

            stitchedResult?.warnings.orEmpty().forEach { warning: StitchWarning ->
                Surface(
                    shape = CidoShapes.control,
                    color = CidoTheme.semantics.warningContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = warning.message,
                        style = CidoTextStyles.label,
                        color = CidoTheme.semantics.warning,
                        modifier = Modifier.padding(CidoSpacing.sm),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Total (${editableItems.size} itens)", style = CidoTextStyles.title, color = CidoTheme.neutrals.textPrimary)
                val hasTotalWarning = !receipt.isTotalReconciled && receipt.declaredTotalCents != null
                MoneyText(
                    amountCents = effectiveTotal,
                    masked = hideBalances,
                    style = CidoTextStyles.title,
                    color = if (hasTotalWarning) CidoTheme.semantics.expense else MaterialTheme.colorScheme.primary,
                )
            }

            OutlinedButton(
                onClick = onAddNextSegment,
                shape = CidoShapes.control,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = CidoSpacing.minTouchTarget),
            ) { Text("+ Fotografar próximo trecho", maxLines = 1) }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = CidoSpacing.minTouchTarget),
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
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = CidoSpacing.minTouchTarget),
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
            .padding(CidoSpacing.xl),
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
            style = CidoTextStyles.headline,
            color = CidoTheme.neutrals.textPrimary,
            modifier = Modifier.padding(top = CidoSpacing.md),
        )
        Text(
            text = "As fotos são processadas localmente no seu aparelho (ML Kit offline). Nenhuma imagem é enviada ou salva na nuvem.",
            style = CidoTextStyles.body,
            color = CidoTheme.neutrals.textSecondary,
            modifier = Modifier.padding(top = CidoSpacing.sm),
        )
        Button(
            onClick = onRequestPermission,
            shape = CidoShapes.control,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = CidoSpacing.lg)
                .heightIn(min = CidoSpacing.minTouchTarget),
        ) {
            Text("Permitir câmera")
        }
        OutlinedButton(
            onClick = onManualEntry,
            shape = CidoShapes.control,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = CidoSpacing.sm)
                .heightIn(min = CidoSpacing.minTouchTarget),
        ) {
            Text("Adicionar item manualmente")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun OcrConfirmationDialog(
    viewModel: MarketScannerViewModel,
    parseResult: OcrPriceParseResult,
    shelfDraft: ShelfLabelDraft?,
    detectedEanGtin: String?,
    detectedStoreInternalCode: String?,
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
    var confirmed by remember(parseResult) { mutableStateOf(false) }
    LaunchedEffect(shelfDraft) {
        val draft = shelfDraft ?: return@LaunchedEffect
        val learned = viewModel.learnedProduct(draft.identity.canonicalProductKey) ?: return@LaunchedEffect
        if (labelText == draft.productName && brandText == draft.brand.orEmpty()) {
            labelText = learned.displayTitle
            brandText = learned.brandDisplay.orEmpty()
            confirmed = true
        }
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
        selectedCandidate,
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
                tier = selectedCandidate?.pricingTier ?: PricingTier.RETAIL,
                minQtyMilli = effectiveMinQty,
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
        containerColor = CidoTheme.neutrals.bgSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = CidoSpacing.lg)
                .padding(bottom = CidoSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(CidoSpacing.md),
        ) {
            Text(
                text = if (parseResult.requiresUserSelection) {
                    "Escolha o preço correto"
                } else {
                    "Confirmar item"
                },
                style = CidoTextStyles.title,
                color = CidoTheme.neutrals.textPrimary,
            )

            val barcodeBadge = when {
                detectedEanGtin != null -> "EAN $detectedEanGtin"
                detectedStoreInternalCode != null -> "Balança · cód. $detectedStoreInternalCode"
                else -> null
            }
            if (barcodeBadge != null) {
                Surface(
                    shape = CidoShapes.pill,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = barcodeBadge,
                        style = CidoTextStyles.label,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = CidoSpacing.sm, vertical = CidoSpacing.xs),
                    )
                }
            }

            if (parseResult.candidates.isNotEmpty()) {
                Text(
                    text = if (parseResult.requiresUserSelection) {
                        "Detectamos mais de um preço na etiqueta. Toque no correto:"
                    } else {
                        "Preços detectados:"
                    },
                    style = CidoTextStyles.label,
                    color = CidoTheme.neutrals.textSecondary,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                ) {
                    parseResult.candidates.forEach { candidate ->
                        Column {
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
                            if (candidate.priceKind != PriceKind.STRIKETHROUGH_OLD && labelText.isNotBlank()) {
                                val reference = remember(candidate, currentIdentity, historyContext, selectedWindow) {
                                    ProductPriceHistoryMatcher.compare(
                                        current = currentIdentity,
                                        currentPriceCents = candidate.priceCents,
                                        currentTimestampMs = System.currentTimeMillis(),
                                        history = historyContext.history,
                                        window = selectedWindow,
                                        aliases = historyContext.aliases,
                                        knownUserBrands = historyContext.knownUserBrands,
                                        tier = candidate.pricingTier,
                                        minQtyMilli = candidate.minQuantityMilli,
                                    ).referencePriceCents
                                }
                                candidate.programName?.let { Text(it, style = CidoTextStyles.label) }
                                reference?.let {
                                    Text("Referência " + PtBrNormalizer.formatMoneyCents(it, masked = hideBalances),
                                        style = CidoTextStyles.label)
                                }
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "Nenhum preço identificado automaticamente. Digite o valor abaixo.",
                    style = CidoTextStyles.label,
                    color = CidoTheme.semantics.warning,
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

            if (ProductNameConfidence.evaluate(labelText, brandText, confirmed) == ProductNameConfidence.LOW_CONFIDENCE) {
                Text("Revisar nome", color = CidoTheme.semantics.warning, style = CidoTextStyles.label)
            }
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
                horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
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
                        shape = CidoShapes.pill,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = measureSummary,
                            style = CidoTextStyles.label,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = CidoSpacing.sm, vertical = CidoSpacing.xs),
                        )
                    }
                }
            }

            if (labelText.isNotBlank() && parsedPriceCents != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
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
                horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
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
                horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onRetake,
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = null,
                        modifier = Modifier.padding(end = CidoSpacing.xs),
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
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .weight(1.4f)
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) {
                    Text("Adicionar", maxLines = 1)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ShoppingCartDialog(
    initialStoreName: String,
    items: List<ShoppingSessionItemEntity>,
    categories: List<CategoryEntity>,
    historyContext: PriceHistoryContext,
    priceWindow: PriceComparisonWindow,
    hideBalances: Boolean,
    onDismiss: () -> Unit,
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
        containerColor = CidoTheme.neutrals.bgSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CidoSpacing.lg)
                .verticalScroll(rememberScrollState())
                .padding(bottom = CidoSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(CidoSpacing.md),
        ) {
            Text(
                text = "Conferir compra",
                style = CidoTextStyles.title,
                color = CidoTheme.neutrals.textPrimary,
            )
            Text(
                text = "Ao finalizar, o total será lançado no Extrato.",
                style = CidoTextStyles.label,
                color = CidoTheme.neutrals.textSecondary,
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
                var expanded by remember { mutableStateOf(false) }
                val selected = expenseCategories.firstOrNull { it.id == selectedCategoryId }
                OutlinedButton({ expanded = !expanded }) {
                    Text("Categoria · " + selected?.name.orEmpty() + if (expanded) " ▴" else " ▾")
                }
                if (expanded) FlowRow(horizontalArrangement = Arrangement.spacedBy(CidoSpacing.xs)) {
                    expenseCategories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategoryId == cat.id,
                            onClick = { selectedCategoryId = cat.id; expanded = false },
                            label = { Text(cat.name) },
                        )
                    }
                }
            }

            if (items.isEmpty()) {
                Text(
                    text = "Nenhum item adicionado ainda.",
                    style = CidoTextStyles.body,
                    color = CidoTheme.neutrals.textSecondary,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(CidoSpacing.xs),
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
                                tier = PricingTier.entries.firstOrNull { it.name == item.priceKind } ?: PricingTier.RETAIL,
                                minQtyMilli = item.minQtyMilli,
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
                                    style = CidoTextStyles.body,
                                    color = CidoTheme.neutrals.textPrimary,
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
                                    style = CidoTextStyles.label.copy(fontFeatureSettings = "tnum"),
                                    color = when (itemComparison.trend) {
                                        PriceTrend.HIGHER -> CidoTheme.semantics.expense
                                        PriceTrend.LOWER -> CidoTheme.semantics.income
                                        else -> CidoTheme.neutrals.textSecondary
                                    },
                                )
                            }
                            MoneyText(
                                amountCents = item.lineTotalCents,
                                masked = hideBalances,
                                style = CidoTextStyles.moneyRow,
                                color = CidoTheme.neutrals.textPrimary,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Subtotal da lista", style = CidoTextStyles.title, color = CidoTheme.neutrals.textPrimary)
                MoneyText(
                    amountCents = totalCents,
                    masked = hideBalances,
                    style = CidoTextStyles.title,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CidoSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = CidoSpacing.minTouchTarget),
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
                    shape = CidoShapes.control,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = CidoSpacing.minTouchTarget),
                ) {
                    Text("Finalizar e lançar", maxLines = 1)
                }
            }
        }
    }
}

private fun formatQuantityMilli(quantityMilli: Long, isWeight: Boolean) =
    br.com.cido.core.domain.price.formatQuantity(quantityMilli, isWeight)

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
