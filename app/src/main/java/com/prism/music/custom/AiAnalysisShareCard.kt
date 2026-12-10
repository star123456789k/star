package com.prism.music.custom

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.prism.music.data.model.Song
import com.prism.music.data.model.hiRes
import com.prism.music.ui.components.recordInto
import com.prism.music.ui.components.shareLayer
import com.prism.music.ui.theme.PrismIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AI 가사 해석 요약 + 감정선 그래프 + 대표 인용구를 고해상도(1080px) PNG 카드로 렌더링하여
 * SNS 공유 또는 갤러리 저장을 지원하는 미리보기 다이얼로그.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiAnalysisShareDialog(
    song: Song,
    result: SongAnalysisResult,
    timeline: LyricSectionTimelineMatcher.MatchedAnalysisTimeline?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cardLayer = rememberGraphicsLayer()
    var busy by remember { mutableStateOf(false) }

    val primary = MaterialTheme.colorScheme.primary
    val nodes = remember(result, timeline) {
        timeline?.emotionNodes?.takeIf { it.size >= 2 }
            ?: result.resolvedEmotionArc().mapIndexed { idx, pt ->
                val count = result.resolvedEmotionArc().size
                val frac = if (count <= 1) 0.5f else idx.toFloat() / (count - 1)
                LyricSectionTimelineMatcher.MatchedEmotionNode(
                    arcIndex = idx,
                    stage = pt.stage,
                    emotion = pt.emotion,
                    intensity = pt.intensity,
                    targetMs = 0L,
                    fractionX = frac,
                    matched = false,
                    sectionIndex = idx,
                )
            }
    }
    val highlightSection = remember(result) {
        result.sections.maxByOrNull { it.intensity }?.takeIf { it.lyricExcerpt.isNotBlank() }
            ?: result.sections.firstOrNull { it.lyricExcerpt.isNotBlank() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "해석 카드 이미지 공유",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    TextButton(onClick = onDismiss) {
                        Text("닫기")
                    }
                }

                // 1080px 고해상도 PNG 캡처 대상 카드
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .recordInto(cardLayer, widthPx = 1080)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Color(0xFF101522),
                                    Color(0xFF182034),
                                    Color(0xFF0D111A),
                                ),
                            ),
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(24.dp))
                        .padding(18.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        // 곡 헤더
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.10f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                val art = hiRes(song.thumbnail, 226)
                                if (art != null) {
                                    AsyncImage(
                                        model = art,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(48.dp),
                                    )
                                } else {
                                    Icon(PrismIcons.Song, null, tint = Color.White.copy(alpha = 0.7f))
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = song.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (song.artistText.isNotBlank()) {
                                    Text(
                                        text = song.artistText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.72f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        // 무드 키워드
                        if (result.moodKeywords.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                result.moodKeywords.take(5).forEach { kw ->
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(primary.copy(alpha = 0.22f))
                                            .border(0.75.dp, primary.copy(alpha = 0.45f), CircleShape)
                                            .padding(horizontal = 9.dp, vertical = 3.dp),
                                    ) {
                                        Text(
                                            text = "#$kw",
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White.copy(alpha = 0.92f),
                                        )
                                    }
                                }
                            }
                        }

                        // 한 줄 요약
                        if (result.oneLineSummary.isNotBlank()) {
                            Text(
                                text = result.oneLineSummary,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                lineHeight = 20.sp,
                                color = Color.White.copy(alpha = 0.94f),
                            )
                        }

                        // 미니 감정선 베지어 곡선
                        if (nodes.size >= 2) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "감정 고조도 흐름",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = primary.copy(alpha = 0.92f),
                                )
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(62.dp),
                                ) {
                                    val padX = 10.dp.toPx()
                                    val padY = 8.dp.toPx()
                                    val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                                    val usableH = (size.height - padY * 2f).coerceAtLeast(1f)
                                    val n = nodes.size
                                    val xs = FloatArray(n) { i -> padX + nodes[i].fractionX.coerceIn(0f, 1f) * usableW }
                                    val ys = FloatArray(n) { i ->
                                        val norm = ((nodes[i].intensity - 1).coerceIn(0, 4)) / 4f
                                        padY + (1f - norm) * usableH
                                    }
                                    val segs = LyricSectionTimelineMatcher.computeMonotoneCubicSegments(xs, ys, padY, size.height - padY)
                                    val path = Path().apply {
                                        moveTo(xs[0], ys[0])
                                        segs.forEach { s -> cubicTo(s.c1x, s.c1y, s.c2x, s.c2y, s.x1, s.y1) }
                                    }
                                    val fill = Path().apply {
                                        addPath(path)
                                        lineTo(xs[n - 1], size.height)
                                        lineTo(xs[0], size.height)
                                        close()
                                    }
                                    drawPath(
                                        path = fill,
                                        brush = Brush.verticalGradient(
                                            listOf(primary.copy(alpha = 0.30f), Color.Transparent),
                                            startY = padY,
                                            endY = size.height,
                                        ),
                                    )
                                    drawPath(
                                        path = path,
                                        color = primary,
                                        style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                                    )
                                    for (i in 0 until n) {
                                        drawCircle(Color(0xFF141A29), radius = 4.dp.toPx(), center = Offset(xs[i], ys[i]))
                                        drawCircle(primary, radius = 2.6.dp.toPx(), center = Offset(xs[i], ys[i]))
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    nodes.forEach { node ->
                                        Text(
                                            text = node.stage,
                                            fontSize = 9.5.sp,
                                            color = Color.White.copy(alpha = 0.76f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }

                        // 대표 가사 인용
                        highlightSection?.let { sec ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.07f))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(2.5.dp)
                                        .height(if (sec.translatedExcerpt.isNotBlank()) 34.dp else 22.dp)
                                        .clip(CircleShape)
                                        .background(primary),
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = sec.lyricExcerpt,
                                        fontSize = 11.5.sp,
                                        fontStyle = FontStyle.Italic,
                                        color = Color.White.copy(alpha = 0.90f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (sec.translatedExcerpt.isNotBlank()) {
                                        Text(
                                            text = sec.translatedExcerpt,
                                            fontSize = 11.sp,
                                            color = primary.copy(alpha = 0.92f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }

                        // 푸터 시그니처
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "AI 가사 해석 카드",
                                fontSize = 10.sp,
                                color = Color.White.copy(alpha = 0.48f),
                            )
                            Text(
                                text = CustomAppIconHelper.getCurrentBrand(context).label,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.62f),
                            )
                        }
                    }
                }

                // 하단 공유 · 저장 액션
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            if (busy) return@OutlinedButton
                            busy = true
                            scope.launch {
                                val saved = saveGraphicsLayerToGallery(
                                    context = context,
                                    layer = cardLayer,
                                    displayName = "analysis_${song.id}_${System.currentTimeMillis()}.png",
                                )
                                busy = false
                                Toast.makeText(
                                    context,
                                    if (saved) "해석 카드를 갤러리에 저장했습니다" else "이미지 저장에 실패했습니다",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("analysis_save_image_button"),
                    ) {
                        Text("갤러리 저장")
                    }
                    Button(
                        onClick = {
                            if (busy) return@Button
                            busy = true
                            scope.launch {
                                val caption = "${song.title} - ${song.artistText}\n${result.oneLineSummary}".trim()
                                val ok = shareLayer(
                                    context = context,
                                    layer = cardLayer,
                                    fileName = "analysis_${song.id}.png",
                                    text = caption,
                                    chooserTitle = "AI 가사 해석 카드 공유",
                                )
                                busy = false
                                if (!ok) {
                                    Toast.makeText(context, "이미지 공유에 실패했습니다", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("analysis_share_image_button"),
                    ) {
                        Text("이미지 공유")
                    }
                }
            }
        }
    }
}

private suspend fun saveGraphicsLayerToGallery(
    context: Context,
    layer: GraphicsLayer,
    displayName: String,
): Boolean = runCatching {
    val bmp = layer.toImageBitmap().asAndroidBitmap()
    withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Prism")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext false
            resolver.openOutputStream(uri)?.use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: return@withContext false
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } else {
            false
        }
    }
}.getOrDefault(false)
