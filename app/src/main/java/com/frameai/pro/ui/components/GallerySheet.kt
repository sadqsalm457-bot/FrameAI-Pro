package com.frameai.pro.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.frameai.pro.core.model.CapturedPhoto
import com.frameai.pro.ui.theme.AmberAccent
import com.frameai.pro.ui.theme.DangerRed
import com.frameai.pro.ui.theme.GlassBorder
import com.frameai.pro.ui.theme.GlassDark
import com.frameai.pro.ui.theme.MutedWhite
import com.frameai.pro.ui.theme.ObsidianBg

/**
 * Swipe-up in-app gallery browser displaying photos saved in DCIM/FrameAI
 * with full EXIF metadata readout and delete control.
 */
@Composable
fun GallerySheet(
    photos: List<CapturedPhoto>,
    onClose: () -> Unit,
    onDelete: (CapturedPhoto) -> Unit,
    modifier: Modifier = Modifier
) {
    var selected by remember(photos) { mutableStateOf(photos.firstOrNull()) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg.copy(alpha = 0.98f))
            .padding(top = 48.dp, bottom = 24.dp)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "DCIM / FrameAI",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${photos.size} photos",
                    color = MutedWhite,
                    fontSize = 11.sp
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                selected?.let { photo ->
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(DangerRed.copy(alpha = 0.16f))
                            .border(1.dp, DangerRed.copy(alpha = 0.5f), CircleShape)
                            .clickable { onDelete(photo) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Delete photo",
                            tint = DangerRed,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(GlassDark)
                        .border(1.dp, GlassBorder, CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close gallery",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Main preview
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF121216)),
            contentAlignment = Alignment.Center
        ) {
            val active = selected
            if (active != null) {
                AsyncImage(
                    model = active.uri,
                    contentDescription = active.displayName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
                if (active.isRaw) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(AmberAccent)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "RAW DNG",
                            color = ObsidianBg,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            } else {
                Text(
                    text = "No photos captured yet",
                    color = MutedWhite,
                    fontSize = 14.sp
                )
            }
        }

        // EXIF Metadata pill row
        selected?.let { photo ->
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(GlassDark)
                    .border(1.dp, GlassBorder, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ExifBadge("RES", if (photo.width > 0) "${photo.width}×${photo.height}" else "DNG")
                ExifBadge("ISO", photo.iso ?: "—")
                ExifBadge("SS", photo.exposureTime ?: "—")
                ExifBadge("AP", photo.fNumber ?: "—")
                ExifBadge("LOOK", photo.filmLook?.take(10) ?: "ORIG")
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Bottom thumbnail strip
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(photos, key = { it.uri.toString() }) { photo ->
                val isSel = selected?.uri == photo.uri
                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(
                            width = if (isSel) 2.5.dp else 1.dp,
                            color = if (isSel) AmberAccent else GlassBorder,
                            shape = RoundedCornerShape(12.dp)
                        )
                        .clickable { selected = photo }
                ) {
                    AsyncImage(
                        model = photo.uri,
                        contentDescription = photo.displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

@Composable
private fun ExifBadge(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, color = MutedWhite, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Text(text = value, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}
