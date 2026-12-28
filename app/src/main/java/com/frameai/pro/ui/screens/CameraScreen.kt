package com.frameai.pro.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.frameai.pro.core.model.CameraMode
import com.frameai.pro.gl.CameraGlPreviewView
import com.frameai.pro.ui.components.AiFinderOverlay
import com.frameai.pro.ui.components.CompositionGridOverlay
import com.frameai.pro.ui.components.FilterStrip
import com.frameai.pro.ui.components.FocusReticleOverlay
import com.frameai.pro.ui.components.GallerySheet
import com.frameai.pro.ui.components.LensSelectorBar
import com.frameai.pro.ui.components.ManualControlsSheet
import com.frameai.pro.ui.components.ModeSelectorRow
import com.frameai.pro.ui.components.ShutterControlRow
import com.frameai.pro.ui.components.TopControlBar
import com.frameai.pro.ui.state.CameraViewModel
import com.frameai.pro.ui.theme.AmberAccent
import com.frameai.pro.ui.theme.GlassBorder
import com.frameai.pro.ui.theme.GlassDark
import com.frameai.pro.ui.theme.ObsidianBg

/**
 * Main FrameAI Pro camera screen uniting OpenGL ES 3.0 live 3D LUT preview,
 * AI Shot Finder overlay, gesture controls, manual Pro panel, film strip, and swipe-up gallery.
 */
@Composable
fun CameraScreen(
    viewModel: CameraViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var horizontalAccum by remember { mutableFloatStateOf(0f) }
    var verticalAccum by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(6.dp))

            // 1. Top dark glass bar
            TopControlBar(
                flashOption = state.flashOption,
                hdrEnabled = state.hdrEnabled,
                rawEnabled = state.rawEnabled,
                aspectRatio = state.aspectRatio,
                gridOption = state.gridOption,
                timerOption = state.timerOption,
                onCycleFlash = viewModel::cycleFlash,
                onToggleHdr = viewModel::toggleHdr,
                onToggleRaw = viewModel::toggleRaw,
                onCycleAspect = viewModel::cycleAspectRatio,
                onCycleGrid = viewModel::cycleGrid,
                onCycleTimer = viewModel::cycleTimer
            )

            Spacer(modifier = Modifier.height(10.dp))

            // 2. Viewfinder with real OpenGL ES 3.0 3D LUT preview & AI Shot Finder overlay
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(state.aspectRatio.ratio, matchHeightConstraintsFirst = true)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.Black)
                        // Pinch-to-zoom
                        .pointerInput(Unit) {
                            detectTransformGestures { _, _, zoom, _ ->
                                if (zoom != 1f) viewModel.onPinchZoom(zoom)
                            }
                        }
                        // Tap to focus & create custom AI frame
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { offset ->
                                    val nx = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val ny = (offset.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    viewModel.onViewfinderTap(nx, ny)
                                },
                                // Hold anywhere on preview to compare Before/After original when look is active
                                onLongPress = {
                                    if (!state.selectedLook.isBypass) {
                                        viewModel.setCompareOriginal(true)
                                    }
                                },
                                onPress = {
                                    tryAwaitRelease()
                                    if (state.isComparingOriginal) {
                                        viewModel.setCompareOriginal(false)
                                    }
                                }
                            )
                        }
                        // Swipe horizontally to cycle next AI suggested shot
                        .pointerInput(state.mode) {
                            detectHorizontalDragGestures(
                                onDragStart = { horizontalAccum = 0f },
                                onHorizontalDrag = { _, drag -> horizontalAccum += drag },
                                onDragEnd = {
                                    if (state.mode == CameraMode.AI_FRAME &&
                                        kotlin.math.abs(horizontalAccum) > 90f
                                    ) {
                                        viewModel.swipeNextAiShot()
                                    }
                                    horizontalAccum = 0f
                                }
                            )
                        }
                        // Swipe up to open gallery
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragStart = { verticalAccum = 0f },
                                onVerticalDrag = { _, drag -> verticalAccum += drag },
                                onDragEnd = {
                                    if (verticalAccum < -140f) {
                                        viewModel.setGalleryOpen(true)
                                    }
                                    verticalAccum = 0f
                                }
                            )
                        }
                ) {
                    // Live OpenGL ES 3.0 CameraX preview surface
                    AndroidView(
                        factory = { ctx ->
                            CameraGlPreviewView(ctx).also { view ->
                                viewModel.attachPreviewAndBind(lifecycleOwner, view)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    // Optional rule-of-thirds / golden ratio / diagonal grid
                    CompositionGridOverlay(gridOption = state.gridOption)

                    // AI Shot Finder HUD overlay
                    if (state.mode == CameraMode.AI_FRAME && !state.isFrontCamera) {
                        AiFinderOverlay(
                            aiState = state.shotFinderState,
                            horizonRollDeg = state.horizonRollDeg,
                            onTakePhotoClick = viewModel::triggerCapture,
                            onCancelClick = viewModel::cancelAiSuggestion
                        )
                    }

                    // Tap-to-focus reticle
                    FocusReticleOverlay(pointNormalized = state.focusPointNormalized)

                    // Hold-to-compare badge
                    if (state.isComparingOriginal) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 14.dp)
                                .clip(RoundedCornerShape(50))
                                .background(AmberAccent)
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "ORIGINAL",
                                color = ObsidianBg,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    // Shutter flash feedback
                    if (state.shutterFlashPulse) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.White.copy(alpha = 0.55f))
                        )
                    }

                    // Timer countdown numeral
                    if (state.countdownRemaining > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.35f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = state.countdownRemaining.toString(),
                                color = AmberAccent,
                                fontSize = 96.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    // Subtle status/processing banner
                    val bannerText = state.statusBanner ?: state.processingStage.label
                    androidx.compose.animation.AnimatedVisibility(
                        visible = bannerText != null,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 60.dp)
                    ) {
                        bannerText?.let { msg ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(GlassDark)
                                    .border(1.dp, GlassBorder, RoundedCornerShape(50))
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = msg,
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 3. Expandable Film Looks strip (22+ 3D LUTs)
            AnimatedVisibility(
                visible = state.showFilterStrip,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 }
            ) {
                Column {
                    FilterStrip(
                        selectedLook = state.selectedLook,
                        intensity = state.filterIntensity,
                        isComparing = state.isComparingOriginal,
                        onSelectLook = viewModel::selectFilmLook,
                        onIntensityChange = viewModel::setFilterIntensity,
                        onCompareChange = viewModel::setCompareOriginal
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }

            // 4. Expandable Pro Manual Controls panel
            AnimatedVisibility(
                visible = state.showManualControls,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 }
            ) {
                Column {
                    ManualControlsSheet(
                        state = state.manualControls,
                        capabilities = state.capabilities,
                        onUpdate = viewModel::updateManualControls
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }

            // 5. Optical / logical lens switcher (0.5x / 1x / 2x / 3x / M)
            LensSelectorBar(
                lenses = state.backLenses,
                activeLens = state.activeLens,
                currentZoomRatio = state.currentZoomRatio,
                isFront = state.isFrontCamera,
                onSelectLens = viewModel::selectLens
            )

            Spacer(modifier = Modifier.height(10.dp))

            // 6. Mode selector row
            ModeSelectorRow(
                selectedMode = state.mode,
                onSelectMode = viewModel::selectMode
            )

            Spacer(modifier = Modifier.height(12.dp))

            // 7. Bottom Shutter deck
            ShutterControlRow(
                latestPhoto = state.recentPhotos.firstOrNull(),
                processingStage = state.processingStage,
                filtersOpen = state.showFilterStrip,
                manualOpen = state.showManualControls,
                filterActive = !state.selectedLook.isBypass,
                onGalleryClick = { viewModel.setGalleryOpen(true) },
                onToggleFilters = viewModel::toggleFilterStrip,
                onShutterClick = viewModel::triggerCapture,
                onToggleManual = viewModel::toggleManualControls,
                onFlipCamera = viewModel::toggleFrontBack
            )

            Spacer(modifier = Modifier.height(14.dp))
        }

        // Swipe-up full-screen gallery viewer
        AnimatedVisibility(
            visible = state.showGallerySheet,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut()
        ) {
            GallerySheet(
                photos = state.recentPhotos,
                onClose = { viewModel.setGalleryOpen(false) },
                onDelete = viewModel::deletePhoto
            )
        }
    }
}
