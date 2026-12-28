package com.frameai.pro.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Highlight
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.frameai.pro.core.model.AspectRatioOption
import com.frameai.pro.core.model.CameraMode
import com.frameai.pro.core.model.CapturedPhoto
import com.frameai.pro.core.model.FlashOption
import com.frameai.pro.core.model.GridOption
import com.frameai.pro.core.model.LensOption
import com.frameai.pro.core.model.ProcessingStage
import com.frameai.pro.core.model.TimerOption
import com.frameai.pro.ui.theme.AmberAccent
import com.frameai.pro.ui.theme.GlassBorder
import com.frameai.pro.ui.theme.GlassDark
import com.frameai.pro.ui.theme.MutedWhite
import com.frameai.pro.ui.theme.ObsidianBg

/**
 * Top dark-glass control bar: Flash, HDR, RAW, Aspect Ratio (4:5/3:4/1:1/9:16), Grid, Timer.
 */
@Composable
fun TopControlBar(
    flashOption: FlashOption,
    hdrEnabled: Boolean,
    rawEnabled: Boolean,
    aspectRatio: AspectRatioOption,
    gridOption: GridOption,
    timerOption: TimerOption,
    onCycleFlash: () -> Unit,
    onToggleHdr: () -> Unit,
    onToggleRaw: () -> Unit,
    onCycleAspect: () -> Unit,
    onCycleGrid: () -> Unit,
    onCycleTimer: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(50))
            .background(GlassDark)
            .border(1.dp, GlassBorder, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Flash icon cycle
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .clickable(onClick = onCycleFlash),
            contentAlignment = Alignment.Center
        ) {
            val icon = when (flashOption) {
                FlashOption.OFF -> Icons.Rounded.FlashOff
                FlashOption.AUTO -> Icons.Rounded.FlashAuto
                FlashOption.ON -> Icons.Rounded.FlashOn
                FlashOption.TORCH -> Icons.Rounded.Highlight
            }
            Icon(
                imageVector = icon,
                contentDescription = "Flash",
                tint = if (flashOption != FlashOption.OFF) AmberAccent else Color.White,
                modifier = Modifier.size(19.dp)
            )
        }

        // HDR
        TopTextPill(
            text = "HDR",
            active = hdrEnabled,
            onClick = onToggleHdr
        )

        // RAW
        TopTextPill(
            text = "RAW",
            active = rawEnabled,
            onClick = onToggleRaw
        )

        // Aspect Ratio
        TopTextPill(
            text = aspectRatio.label,
            active = true,
            highlightAmber = false,
            onClick = onCycleAspect
        )

        // Grid
        Box(
            modifier = Modifier
                .height(32.dp)
                .clip(RoundedCornerShape(50))
                .clickable(onClick = onCycleGrid)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.GridOn,
                    contentDescription = "Grid",
                    tint = if (gridOption != GridOption.OFF) AmberAccent else Color.White,
                    modifier = Modifier.size(17.dp)
                )
                if (gridOption != GridOption.OFF) {
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = gridOption.label,
                        color = AmberAccent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Timer
        Box(
            modifier = Modifier
                .height(32.dp)
                .clip(RoundedCornerShape(50))
                .clickable(onClick = onCycleTimer)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Timer,
                    contentDescription = "Timer",
                    tint = if (timerOption != TimerOption.OFF) AmberAccent else Color.White,
                    modifier = Modifier.size(17.dp)
                )
                if (timerOption != TimerOption.OFF) {
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = timerOption.label,
                        color = AmberAccent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun TopTextPill(
    text: String,
    active: Boolean,
    highlightAmber: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (active && highlightAmber) AmberAccent.copy(alpha = 0.2f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = when {
                active && highlightAmber -> AmberAccent
                active -> Color.White
                else -> MutedWhite
            },
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.6.sp
        )
    }
}

/**
 * Lens selector pills (0.5x / 1x / 2x / 3x / M) with smooth live zoom readout.
 */
@Composable
fun LensSelectorBar(
    lenses: List<LensOption>,
    activeLens: LensOption?,
    currentZoomRatio: Float,
    isFront: Boolean,
    onSelectLens: (LensOption) -> Unit,
    modifier: Modifier = Modifier
) {
    if (isFront || lenses.isEmpty()) return
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(GlassDark)
            .border(1.dp, GlassBorder, RoundedCornerShape(50))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        lenses.forEach { lens ->
            val selected = activeLens?.id == lens.id ||
                (!lens.useDirectPhysicalCamera && activeLens?.useDirectPhysicalCamera == false &&
                    kotlin.math.abs(currentZoomRatio - lens.targetZoomRatio) < 0.25f)
            val displayText = if (selected && !lens.isMacro) {
                String.format("%.1fx", currentZoomRatio).replace(".0x", "x")
            } else {
                lens.label
            }

            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (selected) Color(0x45FFFFFF) else Color.Transparent)
                    .clickable { onSelectLens(lens) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = displayText,
                    color = if (selected) AmberAccent else Color.White,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold
                )
            }
        }
    }
}

/**
 * Bottom mode switcher: AI FRAME | PHOTO | PORTRAIT | NIGHT | PRO
 */
@Composable
fun ModeSelectorRow(
    selectedMode: CameraMode,
    onSelectMode: (CameraMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CameraMode.entries.forEach { mode ->
            val active = mode == selectedMode
            Text(
                text = mode.label,
                color = if (active) AmberAccent else MutedWhite,
                fontSize = 12.sp,
                fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Medium,
                letterSpacing = 0.8.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { onSelectMode(mode) }
                    .padding(horizontal = 11.dp, vertical = 6.dp)
            )
        }
    }
}

/**
 * Bottom shutter row: Gallery Thumbnail | Film Looks | Shutter Button | Manual Tune | Flip Lens.
 */
@Composable
fun ShutterControlRow(
    latestPhoto: CapturedPhoto?,
    processingStage: ProcessingStage,
    filtersOpen: Boolean,
    manualOpen: Boolean,
    filterActive: Boolean,
    onGalleryClick: () -> Unit,
    onToggleFilters: () -> Unit,
    onShutterClick: () -> Unit,
    onToggleManual: () -> Unit,
    onFlipCamera: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isBusy = processingStage == ProcessingStage.CAPTURING ||
        processingStage == ProcessingStage.ENHANCING ||
        processingStage == ProcessingStage.SAVING_RAW
    val shutterScale by animateFloatAsState(
        targetValue = if (isBusy) 0.88f else 1f,
        animationSpec = spring(stiffness = 400f),
        label = "shutter_scale"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Gallery thumbnail
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF1D1D22))
                .border(1.5.dp, GlassBorder, RoundedCornerShape(14.dp))
                .clickable(onClick = onGalleryClick),
            contentAlignment = Alignment.Center
        ) {
            if (latestPhoto != null) {
                AsyncImage(
                    model = latestPhoto.uri,
                    contentDescription = "Open gallery",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(text = "0", color = MutedWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Film Looks toggle button
        SmallCircleControl(
            icon = Icons.Rounded.AutoFixHigh,
            contentDescription = "Film looks",
            active = filtersOpen || filterActive,
            onClick = onToggleFilters
        )

        // Tactile iPhone-inspired shutter button
        Box(
            modifier = Modifier
                .size(78.dp)
                .scale(shutterScale)
                .clip(CircleShape)
                .border(4.dp, Color.White, CircleShape)
                .clickable(enabled = !isBusy, onClick = onShutterClick),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(if (isBusy) AmberAccent else Color.White)
            )
        }

        // Pro manual controls toggle button
        SmallCircleControl(
            icon = Icons.Rounded.Tune,
            contentDescription = "Manual controls",
            active = manualOpen,
            onClick = onToggleManual
        )

        // Flip front / back camera
        SmallCircleControl(
            icon = Icons.Rounded.Cameraswitch,
            contentDescription = "Switch camera",
            active = false,
            onClick = onFlipCamera
        )
    }
}

@Composable
private fun SmallCircleControl(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (active) AmberAccent.copy(alpha = 0.24f) else GlassDark)
            .border(1.dp, if (active) AmberAccent else GlassBorder, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) AmberAccent else Color.White,
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * Optional composition grid overlay (3x3, Golden Ratio phi, Diagonal).
 */
@Composable
fun CompositionGridOverlay(
    gridOption: GridOption,
    modifier: Modifier = Modifier
) {
    if (gridOption == GridOption.OFF) return
    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val color = Color.White.copy(alpha = 0.30f)
        when (gridOption) {
            GridOption.RULE_OF_THIRDS -> {
                drawLine(color, Offset(w / 3f, 0f), Offset(w / 3f, h), 1.2f)
                drawLine(color, Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), 1.2f)
                drawLine(color, Offset(0f, h / 3f), Offset(w, h / 3f), 1.2f)
                drawLine(color, Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), 1.2f)
            }
            GridOption.GOLDEN_RATIO -> {
                val phi1 = 0.382f
                val phi2 = 0.618f
                drawLine(AmberAccent.copy(alpha = 0.32f), Offset(w * phi1, 0f), Offset(w * phi1, h), 1.2f)
                drawLine(AmberAccent.copy(alpha = 0.32f), Offset(w * phi2, 0f), Offset(w * phi2, h), 1.2f)
                drawLine(AmberAccent.copy(alpha = 0.32f), Offset(0f, h * phi1), Offset(w, h * phi1), 1.2f)
                drawLine(AmberAccent.copy(alpha = 0.32f), Offset(0f, h * phi2), Offset(w, h * phi2), 1.2f)
            }
            GridOption.DIAGONAL -> {
                drawLine(color, Offset(0f, 0f), Offset(w, h), 1.2f)
                drawLine(color, Offset(w, 0f), Offset(0f, h), 1.2f)
            }
            GridOption.OFF -> Unit
        }
    }
}

/**
 * Animated tap-to-focus reticle.
 */
@Composable
fun FocusReticleOverlay(
    pointNormalized: Pair<Float, Float>?,
    modifier: Modifier = Modifier
) {
    if (pointNormalized == null) return
    Canvas(modifier = modifier.fillMaxSize()) {
        val cx = pointNormalized.first * size.width
        val cy = pointNormalized.second * size.height
        drawCircle(AmberAccent, radius = 34f, center = Offset(cx, cy), style = Stroke(width = 2.5f))
        drawCircle(AmberAccent, radius = 4f, center = Offset(cx, cy))
    }
}
