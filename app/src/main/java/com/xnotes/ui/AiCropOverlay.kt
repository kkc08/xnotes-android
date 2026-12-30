package com.xnotes.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import com.xnotes.platform.ImageClipboard
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlin.math.max
import kotlin.math.min

/**
 * Full-screen in-app frame cropper triggered by the toolbar's AI button.
 * Lets the user drag a selection box over any question/diagram and tap "Ask AI".
 */
@Composable
internal fun AiCropOverlay(
    frame: Bitmap,
    onConfirm: (Bitmap) -> Unit,
    onCancel: () -> Unit,
) {
    val palette = LocalPalette.current
    val accent = palette.accent.toComposeColor()
    val onAccent = palette.onAccent.toComposeColor()

    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var startPt by remember { mutableStateOf<Offset?>(null) }
    var endPt by remember { mutableStateOf<Offset?>(null) }

    val boxLeft: Float
    val boxTop: Float
    val boxRight: Float
    val boxBottom: Float
    if (startPt != null && endPt != null) {
        boxLeft = min(startPt!!.x, endPt!!.x).coerceIn(0f, viewSize.width.toFloat())
        boxTop = min(startPt!!.y, endPt!!.y).coerceIn(0f, viewSize.height.toFloat())
        boxRight = max(startPt!!.x, endPt!!.x).coerceIn(0f, viewSize.width.toFloat())
        boxBottom = max(startPt!!.y, endPt!!.y).coerceIn(0f, viewSize.height.toFloat())
    } else {
        boxLeft = viewSize.width * 0.15f
        boxTop = viewSize.height * 0.25f
        boxRight = viewSize.width * 0.85f
        boxBottom = viewSize.height * 0.60f
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { viewSize = it }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset ->
                        startPt = offset
                        endPt = offset
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        endPt = change.position
                    },
                )
            },
    ) {
        Image(
            bitmap = frame.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )

        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val l = boxLeft
            val t = boxTop
            val r = boxRight
            val b = boxBottom
            val scrim = Color.Black.copy(alpha = 0.55f)
            drawRect(scrim, Offset(0f, 0f), Size(w, t))
            drawRect(scrim, Offset(0f, b), Size(w, (h - b).coerceAtLeast(0f)))
            drawRect(scrim, Offset(0f, t), Size(l, (b - t).coerceAtLeast(0f)))
            drawRect(scrim, Offset(r, t), Size((w - r).coerceAtLeast(0f), (b - t).coerceAtLeast(0f)))
            drawRect(
                color = accent,
                topLeft = Offset(l, t),
                size = Size((r - l).coerceAtLeast(1f), (b - t).coerceAtLeast(1f)),
                style = Stroke(width = 3.dp.toPx()),
            )
        }

        Text(
            text = "Drag to crop question for NVIDIA AI",
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 36.dp)
                .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 6.dp),
        )

        val context = LocalContext.current
        fun cropCurrentRegion(): Bitmap {
            val vw = viewSize.width.coerceAtLeast(1).toFloat()
            val vh = viewSize.height.coerceAtLeast(1).toFloat()
            val scale = min(vw / frame.width.toFloat(), vh / frame.height.toFloat()).coerceAtLeast(0.0001f)
            val offX = (vw - frame.width * scale) / 2f
            val offY = (vh - frame.height * scale) / 2f
            val cx = ((boxLeft - offX) / scale).toInt().coerceIn(0, frame.width - 1)
            val cy = ((boxTop - offY) / scale).toInt().coerceIn(0, frame.height - 1)
            val cr = ((boxRight - offX) / scale).toInt().coerceIn(cx + 1, frame.width)
            val cb = ((boxBottom - offY) / scale).toInt().coerceIn(cy + 1, frame.height)
            val cw = (cr - cx).coerceIn(1, frame.width - cx)
            val ch = (cb - cy).coerceIn(1, frame.height - cy)
            return Bitmap.createBitmap(frame, cx, cy, cw, ch)
        }

        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 28.dp)
                .background(palette.menuBg.toComposeColor().copy(alpha = 0.95f), RoundedCornerShape(20.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = onCancel,
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("Cancel", color = palette.text.toComposeColor())
            }
            OutlinedButton(
                onClick = {
                    ImageClipboard.copy(context, cropCurrentRegion())
                    onCancel()
                },
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("Copy", color = palette.text.toComposeColor(), fontWeight = FontWeight.Medium)
            }
            Button(
                onClick = {
                    onConfirm(cropCurrentRegion())
                },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = onAccent),
            ) {
                Icon(XnotesIcons.aiSparkle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Ask AI", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
