package com.frameai.pro.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.frameai.pro.camera.LensManager
import com.frameai.pro.core.model.DeviceCapabilities
import com.frameai.pro.core.model.ManualControlsState
import com.frameai.pro.ui.theme.AmberAccent
import com.frameai.pro.ui.theme.GlassBorder
import com.frameai.pro.ui.theme.GlassDark
import com.frameai.pro.ui.theme.MutedWhite
import com.frameai.pro.ui.theme.ObsidianBg
import kotlin.math.roundToInt

/**
 * Interactive Camera2 manual controls panel:
 * ISO, Shutter Speed, Exposure Compensation (EV), White Balance (Kelvin), Focus Distance & Focus Peaking.
 */
@Composable
fun ManualControlsSheet(
    state: ManualControlsState,
    capabilities: DeviceCapabilities,
    onUpdate: ((ManualControlsState) -> ManualControlsState) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("ISO", "SHUTTER", "EV", "WB", "FOCUS")

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(GlassDark)
            .border(1.dp, GlassBorder, RoundedCornerShape(22.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        // Tab selector with live values + Focus Peaking toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { idx, label ->
                val active = selectedTab == idx
                val valueText = when (idx) {
                    0 -> if (state.autoIso) "AUTO" else "${state.iso}"
                    1 -> if (state.autoShutter) "AUTO" else LensManager.formatShutterSpeed(state.shutterSpeedNs)
                    2 -> {
                        val ev = state.evIndex * capabilities.evStep
                        String.format("%+.1f", ev)
                    }
                    3 -> if (state.autoWhiteBalance) "AWB" else "${state.whiteBalanceKelvin}K"
                    else -> if (state.autoFocus) "AF" else "MF ${(state.focusDistanceNormalized * 100).toInt()}%"
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (active) AmberAccent.copy(alpha = 0.2f) else Color.Transparent)
                        .border(
                            1.dp,
                            if (active) AmberAccent else Color.Transparent,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { selectedTab = idx }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = label,
                        color = if (active) AmberAccent else MutedWhite,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp
                    )
                    Text(
                        text = valueText,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.width(6.dp))

            // Real-time Sobel focus peaking toggle
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (state.focusPeakingEnabled) AmberAccent else Color(0x28FFFFFF))
                    .clickable {
                        onUpdate { it.copy(focusPeakingEnabled = !it.focusPeakingEnabled) }
                    }
                    .padding(horizontal = 10.dp, vertical = 9.dp)
            ) {
                Text(
                    text = "PEAK",
                    color = if (state.focusPeakingEnabled) ObsidianBg else Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.6.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Active slider row
        when (selectedTab) {
            0 -> {
                val minIso = capabilities.isoRange.lower.toFloat()
                val maxIso = capabilities.isoRange.upper.coerceAtMost(12800).toFloat()
                ManualSliderRow(
                    isAuto = state.autoIso,
                    onToggleAuto = { onUpdate { it.copy(autoIso = !it.autoIso) } },
                    value = state.iso.toFloat().coerceIn(minIso, maxIso),
                    range = minIso..maxIso,
                    label = "ISO ${state.iso}",
                    onChange = { v -> onUpdate { it.copy(autoIso = false, iso = v.roundToInt()) } }
                )
            }
            1 -> {
                val shutterPresets = listOf(
                    125_000L, 250_000L, 500_000L, 1_000_000L, 2_000_000L,
                    4_000_000L, 8_000_000L, 16_666_666L, 33_333_333L,
                    66_666_666L, 125_000_000L, 250_000_000L, 500_000_000L, 1_000_000_000L
                ).filter { it in capabilities.exposureTimeRangeNs.lower..capabilities.exposureTimeRangeNs.upper }
                    .ifEmpty { listOf(1_000_000L, 8_000_000L, 33_333_333L, 125_000_000L) }

                val currentIdx = shutterPresets.indexOfFirst { it >= state.shutterSpeedNs }
                    .takeIf { it >= 0 } ?: 0
                ManualSliderRow(
                    isAuto = state.autoShutter,
                    onToggleAuto = { onUpdate { it.copy(autoShutter = !it.autoShutter) } },
                    value = currentIdx.toFloat(),
                    range = 0f..(shutterPresets.lastIndex.coerceAtLeast(1)).toFloat(),
                    label = LensManager.formatShutterSpeed(state.shutterSpeedNs),
                    onChange = { idx ->
                        val picked = shutterPresets[idx.roundToInt().coerceIn(0, shutterPresets.lastIndex)]
                        onUpdate { it.copy(autoShutter = false, shutterSpeedNs = picked) }
                    }
                )
            }
            2 -> {
                ManualSliderRow(
                    isAuto = state.evIndex == 0,
                    autoLabel = "0.0",
                    onToggleAuto = { onUpdate { it.copy(evIndex = 0) } },
                    value = state.evIndex.toFloat(),
                    range = capabilities.evRange.lower.toFloat()..capabilities.evRange.upper.toFloat(),
                    label = String.format("%+.1f EV", state.evIndex * capabilities.evStep),
                    onChange = { v -> onUpdate { it.copy(evIndex = v.roundToInt()) } }
                )
            }
            3 -> {
                ManualSliderRow(
                    isAuto = state.autoWhiteBalance,
                    autoLabel = "AWB",
                    onToggleAuto = { onUpdate { it.copy(autoWhiteBalance = !it.autoWhiteBalance) } },
                    value = state.whiteBalanceKelvin.toFloat(),
                    range = 2600f..8500f,
                    label = "${state.whiteBalanceKelvin}K",
                    onChange = { v ->
                        onUpdate { it.copy(autoWhiteBalance = false, whiteBalanceKelvin = (v / 100f).roundToInt() * 100) }
                    }
                )
            }
            4 -> {
                ManualSliderRow(
                    isAuto = state.autoFocus,
                    autoLabel = "AF",
                    onToggleAuto = { onUpdate { it.copy(autoFocus = !it.autoFocus) } },
                    value = state.focusDistanceNormalized,
                    range = 0f..1f,
                    label = if (state.focusDistanceNormalized < 0.08f) "∞" else "${(state.focusDistanceNormalized * 100).toInt()}%",
                    onChange = { v ->
                        onUpdate { it.copy(autoFocus = false, focusDistanceNormalized = v) }
                    }
                )
            }
        }
    }
}

@Composable
private fun ManualSliderRow(
    isAuto: Boolean,
    autoLabel: String = "AUTO",
    onToggleAuto: () -> Unit,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    label: String,
    onChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(if (isAuto) AmberAccent else Color(0x28FFFFFF))
                .clickable(onClick = onToggleAuto)
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Text(
                text = autoLabel,
                color = if (isAuto) ObsidianBg else Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(
                thumbColor = AmberAccent,
                activeTrackColor = AmberAccent,
                inactiveTrackColor = Color(0x40FFFFFF)
            )
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(54.dp)
        )
    }
}
