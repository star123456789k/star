package com.prism.music.ui.tour

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.prism.music.R
import com.prism.music.Strings
import com.prism.music.data.model.Song
import com.prism.music.tr
import com.prism.music.ui.Routes
import com.prism.music.ui.components.PrismButton
import com.prism.music.ui.components.PrismTextButton
import com.prism.music.ui.screens.settings.SettingsPageId
import com.prism.music.ui.theme.AppCorners
import com.prism.music.ui.theme.PrismIcons

/*
 * First steps: comprehensive 15-step guided onboarding combining live interactive spotlight actions
 * with friendly, detailed feature cards covering both core playback and every custom capability.
 */
object FirstSteps {
    const val COUNT = 15
    /** The step on the Settings tab, which opens Theme & colors ([redirect]). */
    const val LOOKS_STEP = 13

    /** Where the Settings step lands: Settings → Theme & colors. */
    val looksRoute: String get() = Routes.settings(SettingsPageId.THEME_COLORS.key)

    /** The closing card's "Open the Guide". */
    val guideRoute: String get() = Routes.GUIDE

    /** In the "tour" prefs file, beside the What's new pager's "seen_version". */
    internal const val PREF = "first_steps"
    internal const val DUE = 1
    internal const val DONE = 2

    private fun prefs(context: Context) = context.getSharedPreferences("tour", Context.MODE_PRIVATE)

    /** First steps is still to come (a new install that hasn't finished or skipped it). Snapshot state. */
    var pending by mutableStateOf(false)
        private set

    /** The closing card is up (First steps was finished, not skipped). Kept here so a rotation keeps it. */
    var closing by mutableStateOf(false)

    /** The first Quick pick on Home, told by Home while a coach tour runs. */
    var quickPick: Song? = null
        internal set

    /** The First steps tour running, if it is. */
    private var current: CoachRun? = null

    fun load(context: Context, returning: Boolean) {
        val p = prefs(context)
        if (!p.contains(PREF) && !returning && Tour.seenVersion(context) == 0) {
            p.edit().putInt(PREF, DUE).apply()
            Tour.markSeen(context)
        }
        pending = p.getInt(PREF, 0) == DUE
    }

    /** Finished or skipped: never again automatically. */
    fun markDone(context: Context) {
        prefs(context).edit().putInt(PREF, DONE).apply()
        pending = false
    }

    fun offersWait(pending: Boolean = this.pending): Boolean = pending

    fun holidayWaits(pending: Boolean = this.pending, closing: Boolean = this.closing, newInstallSession: Boolean): Boolean =
        pending || closing || newInstallSession

    fun start(context: Context, loadPick: () -> Unit): CoachRun? {
        val app = context.applicationContext
        closing = false
        val run = Coach.start(steps { loadPick() }) { end ->
            current = null
            markDone(app)
            if (end == CoachEnd.FINISHED) closing = true
        }
        current = run
        return run
    }

    /** Settings tapped during the Settings step opens Theme & colors. */
    fun redirect(route: String?): String? {
        val run = current ?: return null
        if (Coach.run !== run || run.index != LOOKS_STEP) return null
        return if (route == Routes.SETTINGS) looksRoute else null
    }

    /** 14 detailed, friendly steps covering core actions + every custom feature. */
    fun steps(loadPick: (TourState) -> Unit): List<CoachStep> {
        val appName = Strings.applyBrand("Prism")
        var startSong: String? = null
        var startPlaying = false
        var likedSong: String? = null
        var likedBefore = false

        return listOf(
            // 1. 환영 & 첫걸음 소개
            CoachStep(
                anchor = null,
                category = "시작하기",
                icon = PrismIcons.Spatial,
                title = "${appName}에 오신 것을 환영해요",
                caption = "처음 오신 분도 모든 핵심 기능을 편하게 익힐 수 있도록 주요 조작과 커스텀 기능을 차근차근 안내해 드릴게요.",
                tips = listOf(
                    "로그인하지 않아도 검색·스트리밍·가사·AI 기능을 바로 사용할 수 있어요.",
                    "강조된 버튼을 직접 눌러보거나 '다음'을 눌러 편하게 읽어 내려가세요.",
                    "언제든 우측 상단 '건너뛰기'로 닫고 설정 → 백업 및 정보 → 가이드에서 다시 볼 수 있어요.",
                ),
                done = { false },
                prep = { s ->
                    setPlayerOpen(false)
                    if (s.route != Routes.HOME) tab(Routes.HOME)
                },
                allowNextImmediately = true,
                nextLabel = "안내 시작",
            ),

            // 2. 홈에서 노래 바로 재생하기 (인터랙티브)
            CoachStep(
                anchor = TourAnchor.QUICK_PICK,
                category = "기본 재생",
                icon = PrismIcons.Play,
                title = "홈에서 첫 노래 재생하기",
                caption = tr(R.string.first_steps_play),
                detail = "홈에는 지금 들을 만한 빠른 선곡, 인기 추천, 데일리 믹스가 자동으로 채워져요.",
                tips = listOf(
                    "강조된 노래를 직접 눌러 재생하거나 '다음'을 눌러 계속할 수 있어요.",
                    "홈의 추천 카드를 좌우로 넘겨 다양한 선곡을 빠르게 탐색해 보세요.",
                ),
                done = { s ->
                    if (!s.playing) startPlaying = false
                    s.playing && s.song != null && (s.song.id != startSong || !startPlaying)
                },
                prep = { s ->
                    startSong = s.song?.id; startPlaying = s.playing
                    setPlayerOpen(false)
                    if (s.route != Routes.HOME) tab(Routes.HOME)
                },
                allowNextImmediately = true,
            ),

            // 3. 미니플레이어 & 전체 플레이어 (인터랙티브)
            CoachStep(
                anchor = TourAnchor.MINI_PLAYER,
                category = "플레이어",
                icon = PrismIcons.PlayCircle,
                title = "미니플레이어로 전체 화면 열기",
                caption = tr(R.string.first_steps_player),
                detail = "화면 아래 떠 있는 미니플레이어는 어떤 탭에서도 음악을 제어하고 전체 화면으로 바로 열어줘요.",
                tips = listOf(
                    "전체 플레이어에서 앨범 커버를 좌우로 스와이프하면 이전·다음 곡으로 넘어가요.",
                    "커버 양옆을 두 번 탭하면 10초 앞뒤로 빠르게 이동할 수 있어요.",
                    "제목은 좌상단, 아티스트는 우하단에 깔끔하게 배치되어 한눈에 들어와요.",
                ),
                done = { it.playerOpen },
                prep = { s -> setPlayerOpen(false); if (s.song == null) loadPick(s) },
                allowNextImmediately = true,
            ),

            // 4. 실시간 가사 · 동영상 자막 싱크 & 보컬 반응 (인터랙티브)
            CoachStep(
                anchor = TourAnchor.PLAYER_LYRICS,
                category = "실시간 가사",
                icon = PrismIcons.Lyrics,
                title = "노래를 따라가는 가사 & 동영상 자막",
                caption = tr(R.string.first_steps_lyrics),
                detail = "싱크 가사가 노래 진행에 맞춰 부드럽게 강조되며, 동영상 내부에 공식 자막이 들어있다면 타임스탬프를 가져와 노래방 가사처럼 보여줘요.",
                tips = listOf(
                    "원하는 가사 줄을 탭하면 그 구간으로 즉시 점프해요.",
                    "동영상 자막 가사도 일반 가사처럼 실시간 AI 번역과 보컬 성량 반응이 그대로 적용돼요.",
                    "가사 설정에서 보컬 성량 연동 반응과 가로 모드 가사를 취향대로 켤 수 있어요.",
                ),
                done = { it.lyricsOpen },
                passOver = { it.songHasLyrics == false },
                prep = { s -> if (s.song == null) loadPick(s); setPlayerOpen(true) },
                allowNextImmediately = true,
            ),

            // 5. AI 가사·곡명 번역 & AI 곡 종합 해석
            CoachStep(
                anchor = null,
                category = "AI 기능",
                icon = PrismIcons.Translate,
                title = "AI 가사·곡명 번역 & 곡 종합 해석",
                caption = "영어·일본어 등 외국어 곡명과 가사를 문맥에 맞는 자연스러운 한국어로 자동 번역해 드려요.",
                tips = listOf(
                    "플레이어 상단·옵션에서 'AI 곡 해석'을 열면 곡의 배경, 감정선, 가사 핵심 의미를 요약해 줘요.",
                    "플레이리스트 화면에서 AI 일괄 사전분석을 돌리면 여러 곡의 번역·분위기·해석을 미리 준비해 둘 수 있어요.",
                    "가사·곡명 번역, AI 곡 해석, 60종 분위기 정밀 분류가 하나의 AI API 설정으로 연결돼요.",
                ),
                done = { false },
                prep = { s -> if (s.song == null) loadPick(s); setPlayerOpen(true) },
                allowNextImmediately = true,
            ),

            // 6. AI API 키 연동 가이드
            CoachStep(
                anchor = null,
                category = "AI API 설정",
                icon = PrismIcons.Settings,
                title = "AI API 키 연동으로 AI 기능 열기",
                caption = "Google Gemini 또는 OpenAI 호환 API 키를 한 번만 입력해 두면, 고품질 AI 번역·곡 종합 해석·정밀 분위기 분석이 모두 활성화돼요.",
                tips = listOf(
                    "설정 경로: 설정 → 가사 및 노래 → 번역 엔진에서 'AI 번역'을 선택하세요.",
                    "Google Gemini(AIzaSy...)와 OpenAI 호환 API(sk-... · Base URL·모델·커스텀 프롬프트)를 모두 지원해요.",
                    "API 키를 입력한 뒤 '연결 테스트' 버튼으로 정상 동작 여부를 바로 확인할 수 있어요.",
                    "API 키를 넣지 않아도 기본 Google 웹 번역과 로컬 가사 분석으로 바로 감상할 수 있어요.",
                ),
                done = { false },
                prep = { s -> if (s.song == null) loadPick(s); setPlayerOpen(true) },
                allowNextImmediately = true,
            ),

            // 6. 60종 곡 자동 분위기 이펙트
            CoachStep(
                anchor = null,
                category = "분위기 이펙트",
                icon = PrismIcons.Spatial,
                title = "60종 곡 자동 분위기 이펙트",
                caption = "AI와 가사·감성 엔진이 곡의 분위기를 읽어 비·눈·벚꽃·유성우·윤슬·촛불·도시비·크리스탈 등 60종 이펙트를 자동 매칭해요.",
                tips = listOf(
                    "플레이어 옵션에서 곡 자동 분위기 이펙트를 간편하게 켜고 끌 수 있어요.",
                    "가사가 없는 연주곡은 앱의 강조 색상에 맞춘 전용 이펙트로 자연스럽게 채워져요.",
                    "설정 → 재생 화면에서 '전역 표시'를 켜면 홈·보관함·검색 배경까지 은은하게 이어져요.",
                ),
                done = { false },
                prep = { s -> if (s.song == null) loadPick(s); setPlayerOpen(true) },
                allowNextImmediately = true,
            ),

            // 7. 클래식 비주얼라이저 & 서브우퍼 저음 햅틱
            CoachStep(
                anchor = null,
                category = "사운드 · 감각",
                icon = PrismIcons.Equalizer,
                title = "클래식 비주얼라이저 & 서브우퍼 저음 햅틱",
                caption = "눈과 손끝으로 음악의 리듬을 함께 느껴보세요.",
                tips = listOf(
                    "비주얼라이저는 강조 색상으로 통일된 간결한 클래식(Auto) 스타일로 깔끔하게 반응해요.",
                    "서브우퍼 저음 햅틱을 켜면 베이스·드럼 비트에 맞춰 기기가 섬세하게 진동해요.",
                    "블루투스 이어폰을 쓸 때는 햅틱 싱크 미세 조절로 소리와 진동 타이밍을 딱 맞출 수 있어요.",
                ),
                done = { false },
                prep = { s -> if (s.song == null) loadPick(s); setPlayerOpen(true) },
                allowNextImmediately = true,
            ),

            // 8. 좋아요 저장 (인터랙티브)
            CoachStep(
                anchor = TourAnchor.PLAYER_LIKE,
                category = "내 음악 저장",
                icon = PrismIcons.Heart,
                title = "마음에 드는 곡은 하트로 저장",
                caption = tr(R.string.first_steps_like),
                detail = "좋아요를 누른 곡은 보관함의 '좋아요 표시한 음악'에 차곡차곡 모이고 추천 품질도 더 정교해져요.",
                tips = listOf(
                    "강조된 하트 버튼을 직접 눌러보거나 '다음'으로 넘어갈 수 있어요.",
                ),
                done = { s ->
                    if (!s.songLiked) likedBefore = false
                    s.songLiked && (!likedBefore || s.song?.id != likedSong)
                },
                prep = { s ->
                    likedSong = s.song?.id; likedBefore = s.songLiked
                    if (s.song == null) loadPick(s)
                    setPlayerOpen(true)
                },
                allowNextImmediately = true,
            ),

            // 9. 보관함 & 분위기별 모음 (인터랙티브)
            CoachStep(
                anchor = TourAnchor.LIBRARY_TAB,
                category = "내 보관함",
                icon = PrismIcons.Library,
                title = "보관함 & 60종 분위기별 모음",
                caption = "보관함 탭에서 좋아요, 재생목록, 다운로드 곡과 '분위기별 모음'을 한눈에 관리해요.",
                tips = listOf(
                    "들은 곡들이 비·밤하늘·벚꽃·윤슬·촛불 등 분위기별로 자동 분류되어 기분에 맞는 곡만 골라 들을 수 있어요.",
                    "재생목록 안에서는 아티스트명·곡명·최근 추가 순으로 편하게 정렬할 수 있어요.",
                ),
                done = { it.route == Routes.LIBRARY },
                prep = { setPlayerOpen(false) },
                allowNextImmediately = true,
            ),

            // 10. 다이나믹 아일랜드 플로팅 가사 & 화면 가장자리 링
            CoachStep(
                anchor = null,
                category = "오버레이",
                icon = PrismIcons.Lyrics,
                title = "플로팅 가사 & 화면 가장자리 링",
                caption = "앱을 내려놓고 다른 작업을 할 때도 실시간 가사와 분위기 연출을 계속 즐길 수 있어요.",
                tips = listOf(
                    "다이나믹 아일랜드 플로팅 가사: 상단 캡슐에 실시간 가사·번역·분위기 입자가 떠 있어요.",
                    "전역 가장자리 링: 화면 테두리를 따라 음악과 분위기에 반응하는 은은한 빛의 링이 흐릅니다.",
                    "설정 → 가사 및 번역 / 재생 화면에서 권한 허용 후 바로 켤 수 있어요.",
                ),
                done = { false },
                prep = { setPlayerOpen(false) },
                allowNextImmediately = true,
            ),

            // 11. 검색 · 아티스트 인기곡 재생수 · 음악 인식
            CoachStep(
                anchor = null,
                category = "탐색 · 발견",
                icon = PrismIcons.Search,
                title = "검색 · 아티스트 재생수 · 음악 인식",
                caption = "원하는 음악을 빠르게 찾고, 아티스트의 대표곡 인기까지 바로 확인해 보세요.",
                tips = listOf(
                    "아티스트 페이지의 인기곡 목록에서는 각 곡의 누적 음원 재생수가 함께 표시돼요.",
                    "주변에서 흘러나오는 노래가 궁금할 때는 검색의 음악 인식 버튼으로 바로 찾아보세요.",
                ),
                done = { false },
                prep = { setPlayerOpen(false) },
                allowNextImmediately = true,
            ),

            // 12. 리퀴드 글래스 · 앱 이름 & 아이콘 커스텀
            CoachStep(
                anchor = null,
                category = "디자인 커스텀",
                icon = PrismIcons.Palette,
                title = "리퀴드 글래스 · 앱 이름 & 아이콘 선택",
                caption = "앱의 질감부터 이름과 아이콘까지 내 취향에 꼭 맞게 꾸며 보세요.",
                tips = listOf(
                    "리퀴드 글래스: 카드·바텀시트·미니플레이어에 투명하고 입체적인 유리 질감을 적용해요.",
                    "앱 이름 & 아이콘: Prism 또는 YT Music 중 원하는 이름(전체 문구 자동 반영)과 아이콘 2종을 고를 수 있어요.",
                    "알림 바 아이콘도 깔끔한 공식 스타일 디자인으로 통일되어 있어요.",
                ),
                done = { false },
                prep = { setPlayerOpen(false) },
                allowNextImmediately = true,
            ),

            // 13. 설정 & 통합 검색 (인터랙티브)
            CoachStep(
                anchor = TourAnchor.SETTINGS_TAB,
                category = "설정 · 검색",
                icon = PrismIcons.Settings,
                title = "설정 열기 & 모든 기능 통합 검색",
                caption = tr(R.string.first_steps_looks),
                detail = "설정에 들어가면 하단 미니플레이어가 자동으로 숨겨져 더 넓고 쾌적하게 옵션을 탐색할 수 있어요.",
                tips = listOf(
                    "설정 상단 검색창에 '분위기', '햅틱', '플로팅', '리퀴드', '번역' 등을 입력하면 커스텀 기능도 바로 찾아요.",
                ),
                done = { it.route == looksRoute || it.route == Routes.SETTINGS },
                prep = { s -> setPlayerOpen(false); if (!settingsTabShown(s) && s.route != Routes.HOME) tab(Routes.HOME) },
                allowNextImmediately = true,
            ),

            // 14. 백업·복원 · 자동 업데이트 & 재생 진단
            CoachStep(
                anchor = null,
                category = "백업 · 업데이트",
                icon = PrismIcons.Refresh,
                title = "원클릭 백업 · 자동 업데이트 · 재생 진단",
                caption = "기기를 바꾸거나 새 버전이 나와도 안심하고 음악을 계속 즐길 수 있어요.",
                tips = listOf(
                    "백업 및 복원: 모든 커스텀 설정과 번역·분위기·AI 해석 캐시까지 파일 하나로 보관해요.",
                    "자동 업데이트 알림: 새 버전이 출시되면 홈 화면에 알림 배너가 뜨고 앱 안에서 바로 업데이트할 수 있어요.",
                    "재생이 잘 되고 있나요?: 스트리밍이나 네트워크 문제가 생기면 설정 → 백업 및 정보에서 즉시 진단해 보세요.",
                ),
                done = { false },
                prep = { setPlayerOpen(false) },
                allowNextImmediately = true,
                nextLabel = "첫걸음 마침",
            ),
        )
    }

    /** The bar shows a Settings tab; without one, Home's profile picture is [TourAnchor.SETTINGS_TAB]. */
    fun settingsTabShown(s: TourState): Boolean = com.prism.music.data.prefs.NavTab.SETTINGS in s.settings.navTabs

    /** The first of [picks] Home actually shows: "Hide explicit" leaves explicit songs off its rows. */
    fun firstShown(mode: com.prism.music.data.prefs.ExplicitContent, picks: List<Song>): Song? =
        com.prism.music.data.ExplicitFilter.shown(mode, picks).firstOrNull()

    /** Home tells the first Quick pick while a coach tour runs (one line there). */
    @Composable
    fun QuickPick(song: Song?) {
        SideEffect { quickPick = song }
    }
}

const val FIRST_STEPS_CLOSING_TAG = "firstSteps:closing"
const val FIRST_STEPS_GUIDE_TAG = "firstSteps:guide"
const val FIRST_STEPS_DONE_TAG = "firstSteps:done"

/** The closing card after First steps: friendly wrap-up with quick entry to the full Guide or Home. */
@Composable
fun FirstStepsClosing(onGuide: () -> Unit, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val scheme = MaterialTheme.colorScheme
    val shape = AppCorners.ExtraLargeShape
    val text = tr(R.string.first_steps_closing)
    Box(
        Modifier.fillMaxSize().background(Color(0xBD09080E))
            .pointerInput(Unit) { detectTapGestures {} }
            .testTag(FIRST_STEPS_CLOSING_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(horizontal = 24.dp).widthIn(max = 396.dp).fillMaxWidth()
                .shadow(20.dp, shape)
                .clip(shape)
                .background(scheme.surfaceContainerHigh)
                .border(1.dp, scheme.outlineVariant.copy(alpha = 0.35f), shape)
                .padding(horizontal = 22.dp, vertical = 24.dp)
                .semantics { paneTitle = text },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(60.dp).clip(CircleShape).background(scheme.primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(PrismIcons.Spatial, null, tint = scheme.primary, modifier = Modifier.size(30.dp))
            }
            Text(
                "준비 완료!",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = scheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(AppCorners.MediumShape)
                    .background(scheme.surfaceContainerLowest.copy(alpha = 0.7f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ClosingTipRow(PrismIcons.Spatial, "60종 자동 분위기 이펙트 · 리퀴드 글래스")
                ClosingTipRow(PrismIcons.Translate, "AI 가사·곡명 번역 · AI 곡 종합 해석")
                ClosingTipRow(PrismIcons.Lyrics, "플로팅 가사 · 가장자리 링 · 서브우퍼 햅틱")
            }
            Spacer(Modifier.height(2.dp))
            PrismButton(
                onClick = onDone,
                modifier = Modifier.fillMaxWidth().testTag(FIRST_STEPS_DONE_TAG),
                shape = AppCorners.MediumShape,
            ) { Text("음악 들으러 가기") }
            PrismTextButton(
                onClick = onGuide,
                modifier = Modifier.fillMaxWidth().testTag(FIRST_STEPS_GUIDE_TAG),
            ) { Text(tr(R.string.first_steps_open_guide), color = scheme.primary) }
        }
    }
}

@Composable
private fun ClosingTipRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    val scheme = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = scheme.primary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = scheme.onSurface)
    }
}
