package com.prism.music.custom

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Surface
import com.prism.music.ui.screens.settings.LinkRow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.ui.screens.settings.SliderRow
import com.prism.music.ui.screens.settings.SwitchRow
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import kotlin.math.roundToInt

object CustomSettingsUi {

    @Composable
    fun NamuwikiTranslationSettingRow() {
        val context = LocalContext.current
        val enabled = CustomSettings.rememberNamuwikiLyricsEnabled()
        SwitchRow(
            title = "나무위키 한국어 번역 우선 사용",
            checked = enabled,
            info = "한국어 번역 시 나무위키 곡 문서에서 사람 번역과 비싱크 가사를 우선 조회해 기존 싱크 가사에 병합합니다 (실패 시 기존 번역기로 자동 전환)",
            changed = !enabled,
            onChange = {
                CustomSettings.setNamuwikiLyricsEnabled(context, it)
                CustomTranslationManager.notifyLyricsUpdated()
            },
        )
        if (enabled) {
            var showAuth by remember { mutableStateOf(false) }
            LinkRow(
                title = "나무위키 인증 / 쿠키 갱신",
                info = "나무위키가 보안 확인(사람 인증)을 요구해 번역이 가져와지지 않을 때, 직접 한 번 인증을 통과하면 이후 조회에 그 쿠키를 재사용합니다.",
                action = true,
                onClick = { showAuth = true },
            )
            LinkRow(
                title = "나무위키 캐시 초기화",
                info = "차단/미발견 기록과 저장된 나무위키 가사 캐시를 모두 지우고 다시 조회합니다.",
                action = true,
                onClick = {
                    NamuwikiLyricsProvider.clearAllCaches(context)
                    CustomTranslationManager.notifyLyricsUpdated()
                    android.widget.Toast.makeText(context, "나무위키 캐시를 초기화했습니다", android.widget.Toast.LENGTH_SHORT).show()
                },
            )
            if (showAuth) {
                NamuwikiAuthDialog(onClose = {
                    showAuth = false
                    NamuwikiLyricsProvider.onUserVerified(context)
                    CustomTranslationManager.notifyLyricsUpdated()
                })
            }
        }
    }

    /** 사용자가 직접 namu.wiki 보안 확인을 통과하는 인앱 브라우저 대화상자. 닫을 때 쿠키를 저장합니다. */
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    @Composable
    private fun NamuwikiAuthDialog(onClose: () -> Unit) {
        Dialog(
            onDismissRequest = onClose,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(Modifier.fillMaxSize().padding(12.dp), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("나무위키 인증 (완료 후 닫기)", style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = onClose) { Text("닫기") }
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            val view = android.webkit.WebView(ctx)
                            view.settings.javaScriptEnabled = true
                            view.settings.domStorageEnabled = true
                            val cookies = android.webkit.CookieManager.getInstance()
                            cookies.setAcceptCookie(true)
                            cookies.setAcceptThirdPartyCookies(view, true)
                            view.webViewClient = android.webkit.WebViewClient()
                            view.loadUrl("https://namu.wiki")
                            view
                        },
                        onRelease = { wv ->
                            runCatching { wv.stopLoading() }
                            runCatching { wv.destroy() }
                        },
                    )
                }
            }
        }
    }

    @Composable
    fun TitleTranslationSettingRow() {
        val context = LocalContext.current
        val enabled = CustomSettings.rememberTitleTranslationEnabled()
        SwitchRow(
            title = "곡명 번역 표시",
            checked = enabled,
            info = "플레이어에서 외국어 곡명 바로 아래에 번역된 곡명을 함께 표시합니다",
            onChange = { CustomSettings.setTitleTranslationEnabled(context, it) }
        )
    }

    @Composable
    fun TitleTranslationScaleRow() {
        val context = LocalContext.current
        val enabled = CustomSettings.rememberTitleTranslationEnabled()
        if (enabled) {
            val scale = CustomSettings.rememberTitleTranslationScale()
            SliderRow(
                title = "곡명 번역 글자 크기",
                value = scale,
                range = 0.65f..1.60f,
                valueText = { "${(it * 100).roundToInt()}%" },
                info = "플레이어 곡명 아래 표시되는 번역 곡명의 글자 크기를 조절합니다",
                onSave = { CustomSettings.setTitleTranslationScale(context, it) }
            )
        }
    }

    @Composable
    fun StripTranslationSettingRow() {
        val context = LocalContext.current
        val enabled = CustomSettings.rememberStripTranslationEnabled()
        SwitchRow(
            title = "재생바 위 가사 번역 표시",
            checked = enabled,
            info = "플레이어 재생바 위 가사 바로 아래에 번역어를 함께 표시합니다",
            onChange = { CustomSettings.setStripTranslationEnabled(context, it) }
        )
    }

    @Composable
    fun StripLyricsScaleRow() {
        val context = LocalContext.current
        val scale = CustomSettings.rememberStripLyricsScale()
        SliderRow(
            title = "재생바 원문 가사 크기",
            value = scale,
            range = 0.65f..1.60f,
            valueText = { "${(it * 100).roundToInt()}%" },
            info = "번역문과 독립적으로 플레이어 재생바 위 원문 가사 크기만 조절합니다",
            onSave = { CustomSettings.setStripLyricsScale(context, it) }
        )
    }

    @Composable
    fun StripTranslationScaleRow() {
        val context = LocalContext.current
        val enabled = CustomSettings.rememberStripTranslationEnabled()
        if (enabled) {
            val scale = CustomSettings.rememberStripTransScale()
            SliderRow(
                title = "재생바 번역 가사 크기",
                value = scale,
                range = 0.55f..1.50f,
                valueText = { "${(it * 100).roundToInt()}%" },
                info = "원문과 독립적으로 플레이어 재생바 위 번역 가사 크기만 조절합니다",
                onSave = { CustomSettings.setStripTransScale(context, it) }
            )
        }
    }

    @Composable
    fun FullscreenVideoLyricsScaleRows() {
        val context = LocalContext.current
        val origScale = CustomSettings.rememberFullscreenVideoOrigScale()
        val transScale = CustomSettings.rememberFullscreenVideoTransScale()
        SliderRow(
            title = "전체화면 영상 원문 가사 크기",
            value = origScale,
            range = 0.65f..1.60f,
            valueText = { "${(it * 100).roundToInt()}%" },
            info = "가로 전체화면 뮤직비디오에 표시되는 원문 가사 크기를 독립 조절합니다",
            onSave = { CustomSettings.setFullscreenVideoOrigScale(context, it) }
        )
        SliderRow(
            title = "전체화면 영상 번역 가사 크기",
            value = transScale,
            range = 0.55f..1.50f,
            valueText = { "${(it * 100).roundToInt()}%" },
            info = "가로 전체화면 뮤직비디오에 표시되는 번역 가사 크기를 원문과 독립 조절합니다",
            onSave = { CustomSettings.setFullscreenVideoTransScale(context, it) }
        )
    }

    @Composable
    fun StripTopGapRow() {
        val context = LocalContext.current
        val gapDp = CustomSettings.rememberStripTopGap()
        SliderRow(
            title = "앨범 표지-가사 간격",
            value = gapDp,
            range = 0f..24f,
            valueText = { "${it.roundToInt()}dp" },
            info = "플레이어에서 앨범 표지(제목)와 아래 가사 사이의 여백을 조절합니다",
            onSave = { CustomSettings.setStripTopGap(context, it) }
        )
    }

    @Composable
    fun LyricsTranslationBrightnessRow() {
        val context = LocalContext.current
        val brightness = CustomSettings.rememberLyricsTransBrightness()
        SliderRow(
            title = "번역 가사 명도",
            value = brightness,
            range = CustomSettings.MIN_LYRICS_TRANS_BRIGHTNESS..CustomSettings.MAX_LYRICS_TRANS_BRIGHTNESS,
            valueText = { "${(it * 100).roundToInt()}%" },
            info = "원문 가사 대비 번역 가사의 밝기(명도)를 조절합니다. 100%로 올리면 원문과 같은 밝기로 표시됩니다",
            changed = kotlin.math.abs(brightness - CustomSettings.DEFAULT_LYRICS_TRANS_BRIGHTNESS) > 0.01f,
            onSave = { CustomSettings.setLyricsTransBrightness(context, it) }
        )
    }
}

/**
 * 전체 가사 화면 하단 '가/A' 버튼으로 즉시 원문 크기 · 번역 크기를 독립 조절하는 시트
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsQuickSizeSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val s = LocalAppSettings.current
    val prefs = LocalContainer.current.settings
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val origScale = s.lyrics.scale.coerceIn(0.65f, 1.60f)
    val transScale = s.lyricsExtraSize.coerceIn(0.55f, 1.80f)
    val titleTransEnabled = CustomSettings.rememberTitleTranslationEnabled()
    val titleTransScale = CustomSettings.rememberTitleTranslationScale().coerceIn(0.65f, 1.60f)
    val transBrightness = CustomSettings.rememberLyricsTransBrightness()
        .coerceIn(CustomSettings.MIN_LYRICS_TRANS_BRIGHTNESS, CustomSettings.MAX_LYRICS_TRANS_BRIGHTNESS)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CustomLiquidGlass.glassSheetContainerColor(MaterialTheme.colorScheme.surface),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { CustomLiquidGlass.GlassDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "가사 크기 · 번역 명도 조절",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "원문·번역 크기와 번역 가사 밝기를 독립적으로 조절합니다",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(
                    onClick = {
                        prefs.setLyricsScale(1.0f)
                        prefs.setLyricsExtraSize(1.0f)
                        CustomSettings.setLyricsTransBrightness(context, CustomSettings.DEFAULT_LYRICS_TRANS_BRIGHTNESS)
                        CustomSettings.setTitleTranslationScale(context, CustomSettings.DEFAULT_TITLE_TRANS_SCALE)
                    }
                ) {
                    Text("기본값")
                }
            }

            // 실시간 미리보기 카드
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF14151D))
                    .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Shine bright like a diamond",
                    color = Color.White,
                    fontSize = (22f * origScale).sp,
                    lineHeight = (27f * origScale).sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "다이아몬드처럼 환하게 빛나",
                    color = Color.White.copy(alpha = transBrightness),
                    fontSize = (13.5f * transScale).sp,
                    lineHeight = (17.5f * transScale).sp,
                    textAlign = TextAlign.Center
                )
            }

            // 원문 크기 슬라이더
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("원문 가사 크기", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text("${(origScale * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                Slider(
                    value = origScale,
                    onValueChange = { prefs.setLyricsScale(it) },
                    valueRange = 0.65f..1.60f
                )
            }

            // 번역문 크기 슬라이더
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("번역 가사 크기", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text("${(transScale * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                Slider(
                    value = transScale,
                    onValueChange = { prefs.setLyricsExtraSize(it) },
                    valueRange = 0.55f..1.80f
                )
            }

            // 번역문 명도 슬라이더
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("번역 가사 명도", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text("${(transBrightness * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                Slider(
                    value = transBrightness,
                    onValueChange = { CustomSettings.setLyricsTransBrightness(context, it) },
                    valueRange = CustomSettings.MIN_LYRICS_TRANS_BRIGHTNESS..CustomSettings.MAX_LYRICS_TRANS_BRIGHTNESS
                )
            }

            // 곡명 번역 크기 슬라이더
            if (titleTransEnabled) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("곡명 번역 크기", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text("${(titleTransScale * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = titleTransScale,
                        onValueChange = { CustomSettings.setTitleTranslationScale(context, it) },
                        valueRange = 0.65f..1.60f
                    )
                }
            }
        }
    }
}
