package com.frameai.pro.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.frameai.pro.ai.ShotFinderStatus
import com.frameai.pro.ai.ShotFinderUiState
import com.frameai.pro.ui.theme.AmberAccent
import com.frameai.pro.ui.theme.EmeraldOk
import com.frameai.pro.ui.theme.GlassBorder
import com.frameai.pro.ui.theme.GlassDark
import com.frameai.pro.ui.theme.ObsidianBg
import kotlin.math.abs

/**
 * Interactive AI Shot Finder HUD overlay:
 *  - Shows exact requested states: "LOOKING..." then "Found a shot"
 *  - Animates glowing corner framing box smoothly over the suggested composition
 *  - Shows "TAKE THE PHOTO" pill button when framing is locked
 *  - Shows cancel chip, alternative shot indicator (swipe hint), and score %
 *  - Renders subtle composition guides after 4 seconds if no strong shot is found
 *  - Renders subtle horizon spirit-level bar
 */
@Composable
fun AiFinderOverlay(
    aiState: ShotFinderUiState,
    horizonRollDeg: Float,
    onTakePhotoClick: () -> Unit,
    onCancelClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeShot = aiState.activeShot
    val showBox = activeShot != null && aiState.status != ShotFinderStatus.LOOKING

    val infiniteTransition = rememberInfiniteTransition(label = "ai_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    // Smoothly interpolate framing rectangle edges
    val left by animateFloatAsState(activeShot?.rect?.left ?: 0.25f, spring(stiffness = 220f), label = "l")
    val top by animateFloatAsState(activeShot?.rect?.top ?: 0.25f, spring(stiffness = 220f), label = "t")
    val right by animateFloatAsState(activeShot?.rect?.right ?: 0.75f, spring(stiffness = 220f), label = "r")
    val bottom by animateFloatAsState(activeShot?.rect?.bottom ?: 0.75f, spring(stiffness = 220f), label = "b")

    Box(modifier = modifier.fillMaxSize()) {
        // Canvas layer: framing box, subtle 4s fallback guides, and horizon level
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // 1. Subtle 4-second composition guides fallback
            if (aiState.showFallbackGuides) {
                val guideColor = Color.White.copy(alpha = 0.16f)
                // Rule of thirds + subtle golden center cross
                drawLine(guideColor, Offset(w / 3f, 0f), Offset(w / 3f, h), strokeWidth = 1f)
                drawLine(guideColor, Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), strokeWidth = 1f)
                drawLine(guideColor, Offset(0f, h / 3f), Offset(w, h / 3f), strokeWidth = 1f)
                drawLine(guideColor, Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), strokeWidth = 1f)
                drawCircle(AmberAccent.copy(alpha = 0.28f), radius = 5f, center = Offset(w / 3f, h / 3f))
                drawCircle(AmberAccent.copy(alpha = 0.28f), radius = 5f, center = Offset(2f * w / 3f, h / 3f))
                drawCircle(AmberAccent.copy(alpha = 0.28f), radius = 5f, center = Offset(w / 3f, 2f * h / 3f))
                drawCircle(AmberAccent.copy(alpha = 0.28f), radius = 5f, center = Offset(2f * w / 3f, 2f * h / 3f))
            }

            // 2. Subtle horizon spirit-level line
            val isLevel = abs(horizonRollDeg) < 1.3f
            val levelColor = if (isLevel) EmeraldOk.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.34f)
            val cy = h * 0.5f
            rotate(degrees = -horizonRollDeg.coerceIn(-25f, 25f), pivot = Offset(w / 2f, cy)) {
                drawLine(levelColor, Offset(w * 0.34f, cy), Offset(w * 0.43f, cy), strokeWidth = if (isLevel) 2.5f else 1.5f)
                drawLine(levelColor, Offset(w * 0.57f, cy), Offset(w * 0.66f, cy), strokeWidth = if (isLevel) 2.5f else 1.5f)
            }

            // 3. Animated AI framing box / crop rectangle
            if (showBox) {
                val boxLeft = left * w
                val boxTop = top * h
                val boxRight = right * w
                val boxBottom = bottom * h
                val boxW = (boxRight - boxLeft).coerceAtLeast(32f)
                val boxH = (boxBottom - boxTop).coerceAtLeast(32f)
                val isLocked = aiState.status == ShotFinderStatus.LOCKED || aiState.status == ShotFinderStatus.CUSTOM_FRAME
                val accent = if (isLocked) AmberAccent else AmberAccent.copy(alpha = pulseAlpha)

                // Soft dim veil outside the suggested frame
                val veil = Color.Black.copy(alpha = if (isLocked) 0.24f else 0.14f)
                drawRect(veil, Offset(0f, 0f), Size(w, boxTop))
                drawRect(veil, Offset(0f, boxBottom), Size(w, h - boxBottom))
                drawRect(veil, Offset(0f, boxTop), Size(boxLeft, boxH))
                drawRect(veil, Offset(boxRight, boxTop), Size(w - boxRight, boxH))

                // Hairline frame border
                drawRoundRect(
                    color = accent.copy(alpha = if (isLocked) 0.55f else 0.35f),
                    topLeft = Offset(boxLeft, boxTop),
                    size = Size(boxW, boxH),
                    cornerRadius = CornerRadius(18f, 18f),
                    style = Stroke(width = 1.6f)
                )

                // Premium pro corner brackets
                val cornerLen = (minOf(boxW, boxH) * 0.16f).coerceIn(24f, 52f)
                val stroke = Stroke(width = 5.5f, cap = StrokeCap.Round)
                val corners = Path().apply {
                    // Top-left
                    moveTo(boxLeft, boxTop + cornerLen); lineTo(boxLeft, boxTop); lineTo(boxLeft + cornerLen, boxTop)
                    // Top-right
                    moveTo(boxRight - cornerLen, boxTop); lineTo(boxRight, boxTop); lineTo(boxRight, boxTop + cornerLen)
                    // Bottom-left
                    moveTo(boxLeft, boxBottom - cornerLen); lineTo(boxLeft, boxBottom); lineTo(boxLeft + cornerLen, boxBottom)
                    // Bottom-right
                    moveTo(boxRight - cornerLen, boxBottom); lineTo(boxRight, boxBottom); lineTo(boxRight, boxBottom - cornerLen)
                }
                drawPath(corners, color = accent, style = stroke)

                // Center crosshair
                val cx = (boxLeft + boxRight) * 0.5f
                val fcy = (boxTop + boxBottom) * 0.5f
                drawLine(accent.copy(alpha = 0.65f), Offset(cx - 10f, fcy), Offset(cx + 10f, fcy), strokeWidth = 2f)
                drawLine(accent.copy(alpha = 0.65f), Offset(cx, fcy - 10f), Offset(cx, fcy + 10f), strokeWidth = 2f)
            }
        }

        // Top AI Status Pill ("LOOKING..." or "Found a shot")
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val isFound = aiState.status == ShotFinderStatus.FOUND ||
                aiState.status == ShotFinderStatus.LOCKED ||
                aiState.status == ShotFinderStatus.CUSTOM_FRAME

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (isFound) AmberAccent.copy(alpha = 0.94f) else GlassDark)
                    .border(1.dp, if (isFound) AmberAccent else GlassBorder, RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(
                            if (isFound) ObsidianBg else AmberAccent.copy(alpha = pulseAlpha)
                        )
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = aiState.statusText,
                    color = if (isFound) ObsidianBg else Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.7.sp
                )
                if (isFound && activeShot != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "• ${activeShot.label} ${activeShot.score.percent}%",
                        color = ObsidianBg.copy(alpha = 0.78f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Secondary hint when multiple shots are available
            if (isFound && aiState.candidates.size > 1) {
                Spacer(modifier = Modifier.padding(top = 4.dp))
                Text(
                    text = "Swipe for shot ${aiState.candidateIndex + 1}/${aiState.candidates.size}",
                    color = Color.White.copy(alpha = 0.76f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // Bottom-center "TAKE THE PHOTO" button + cancel chip when framing is locked
        AnimatedVisibility(
            visible = aiState.status == ShotFinderStatus.LOCKED || aiState.status == ShotFinderStatus.CUSTOM_FRAME,
            enter = fadeIn(tween(220)) + scaleIn(initialScale = 0.88f),
            exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.90f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 18.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Cancel button
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(GlassDark)
                        .border(1.dp, GlassBorder, CircleShape)
                        .clickable(onClick = onCancelClick),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cancel suggestion",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Exact requested CTA label
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(AmberAccent)
                        .clickable(onClick = onTakePhotoClick)
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = ObsidianBg,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "TAKE THE PHOTO",
                        color = ObsidianBg,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp
                    )
                }
            }
        }
    }
}
