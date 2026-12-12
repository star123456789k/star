package com.prism.music.custom

import android.content.Context
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prism.music.data.SongVersions
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.model.Song
import com.prism.music.data.prefs.PerformancePart
import com.prism.music.ui.components.rememberArtPalette
import com.prism.music.ui.player.FrameRate120Gate
import com.prism.music.ui.player.onDark
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalIsDark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI

enum class MoodEffectTheme(
    val label: String,
    val emoji: String,
    val sampleKeywords: String,
    val primaryColorInt: Int,
    val secondaryColorInt: Int,
) {
    RAIN("비", "🌧️", "비, 빗소리, 장마, 우산, 소나기, 雨, rain", 0xFF60A5FA.toInt(), 0xFFBAE6FD.toInt()),
    SNOW("눈", "❄️", "첫눈, 함박눈, 눈송이, 雪, 粉雪, snow", 0xFFBAE6FD.toInt(), 0xFFFFFFFF.toInt()),
    NIGHT_SKY("밤하늘", "🌌", "밤하늘, 은하수, 별빛, 유성, 달빛, 夜空, 星空, starry", 0xFF818CF8.toInt(), 0xFFC4B5FD.toInt()),
    CHERRY_BLOSSOM("벚꽃", "🌸", "벚꽃, 꽃잎, 꽃비, 사쿠라, 桜, 花びら, sakura", 0xFFF9A8D4.toInt(), 0xFFF472B6.toInt()),
    OCEAN("바다", "🌊", "바다, 파도, 해변, 수평선, 심해, 海, 波, ocean", 0xFF0EA5E9.toInt(), 0xFF67E8F9.toInt()),
    SPRING("봄", "🌿", "봄바람, 봄날, 새싹, 꽃바람, 春, 春風, spring", 0xFF4ADE80.toInt(), 0xFFFDE68A.toInt()),
    SUMMER("여름", "☀️", "여름, 한여름, 태양, 해바라기, 청량, 夏, summer", 0xFFFACC15.toInt(), 0xFFFB923C.toInt()),
    AUTUMN("가을", "🍁", "가을, 낙엽, 단풍, 코스모스, 秋, 紅葉, autumn", 0xFFF97316.toInt(), 0xFFFBBF24.toInt()),
    WINTER("겨울", "🧊", "겨울, 한겨울, 입김, 서리, 빙하, 冬, winter", 0xFF38BDF8.toInt(), 0xFFA5F3FC.toInt()),
    BREAKUP("이별", "💧", "이별, 그리움, 눈물, 외로움, 슬픔, 別れ, 涙, goodbye", 0xFF3B82F6.toInt(), 0xFF93C5FD.toInt()),
    LOVE("사랑", "💗", "사랑, 설렘, 고백, 두근, 로맨스, 愛, 恋, love", 0xFFF43F5E.toInt(), 0xFFF9A8D4.toInt()),
    FIRE("불꽃", "🔥", "불꽃, 타올라, 화염, 불타, 열정, 炎, fire, flame", 0xFFEF4444.toInt(), 0xFFFACC15.toInt()),
    SUNSET("노을", "🌅", "노을, 석양, 황혼, 해질녘, 夕焼け, 黄昏, sunset", 0xFFF97316.toInt(), 0xFFEC4899.toInt()),
    FIREFLY("반딧불", "✨", "반딧불, 숲속, 초원, 여름밤, 마법, 蛍, firefly", 0xFFBEF264.toInt(), 0xFFFDE047.toInt()),
    NEON_CITY("도시·네온", "🌃", "네온, 야경, 도시, 빌딩, 가로등, ネオン, neon, city", 0xFF06B6D4.toInt(), 0xFFEC4899.toInt()),
    DREAM("꿈·몽환", "☁️", "꿈, 몽환, 환상, 날개, 夢, 雲, dream, daydream", 0xFFA78BFA.toInt(), 0xFF7DD3FC.toInt()),
    FIREWORKS("불꽃놀이", "🎆", "불꽃놀이, 축제, 파티, 팡파레, 폭죽, 花火, fireworks", 0xFFFDE047.toInt(), 0xFFFB7185.toInt()),
    STORM("폭풍·번개", "⚡", "폭풍, 번개, 천둥, 태풍, 벼락, 嵐, 雷, storm", 0xFF38BDF8.toInt(), 0xFFE2E8F0.toInt()),
    FOREST("숲·자연", "🌲", "숲, 나무, 나뭇잎, 초록, 들판, 森, 木々, 木漏れ日, forest", 0xFF22C55E.toInt(), 0xFFA3E635.toInt()),
    AURORA("오로라", "🌠", "오로라, 극광, 북극, 빛의 커튼, オーロラ, 極光, aurora", 0xFF34D399.toInt(), 0xFFA78BFA.toInt()),
    SPACE("우주·성운", "🪐", "우주, 행성, 궤도, 무중력, 블랙홀, 宇宙, 惑星, space, cosmos", 0xFFC084FC.toInt(), 0xFF22D3EE.toInt()),
    MOONLIGHT("달빛·만월", "🌕", "보름달, 초승달, 달빛, 월광, 은빛, 満月, 月光, moonlight", 0xFFE2E8F0.toInt(), 0xFF818CF8.toInt()),
    DAWN("새벽·여명", "🌄", "새벽, 여명, 첫빛, 일출, 아침안개, 夜明け, 朝焼け, dawn", 0xFFFDBA74.toInt(), 0xFFF472B6.toInt()),
    NOSTALGIA("추억·레트로", "🎞️", "추억, 사진, 필름, 기억, 아날로그, 思い出, レトロ, retro", 0xFFF59E0B.toInt(), 0xFFFDE68A.toInt()),
    CYBER("사이버·신스", "💠", "사이버, 글리치, 디지털, 매트릭스, サイバー, cyber, glitch", 0xFF00F5D4.toInt(), 0xFFF43F5E.toInt()),
    CLUB("클럽·파티", "🪩", "춤, 댄스, 리듬, 비트, 미러볼, 클럽, ダンス, dance, disco", 0xFFEC4899.toInt(), 0xFF22D3EE.toInt()),
    ROSE("장미·유혹", "🌹", "장미, 가시, 매혹, 유혹, 벨벳, 루비, 薔薇, rose, crimson", 0xFFE11D48.toInt(), 0xFFFB7185.toInt()),
    DESERT("사막·모래바람", "🏜️", "사막, 모래, 신기루, 오아시스, 砂漠, 砂, desert, sand, mirage", 0xFFD97706.toInt(), 0xFFFDE68A.toInt()),
    // 신규 14종 분위기 테마 (총 42종)
    LANTERN("풍등·등불", "🏮", "등불, 풍등, 소원, 촛불, 호롱불, ランタン, 灯り, lantern", 0xFFF59E0B.toInt(), 0xFFFEF08A.toInt()),
    BUTTERFLY("나비·환상", "🦋", "나비, 호접몽, 날갯짓, 팔랑, 蝶, ちょう, butterfly", 0xFF60A5FA.toInt(), 0xFFC084FC.toInt()),
    GOLD_LUXURY("골드·찬란", "👑", "황금, 다이아, 보석, 왕관, 영광, 輝き, 黄金, gold, diamond", 0xFFFBBF24.toInt(), 0xFFFEF3C7.toInt()),
    RAINBOW("무지개·프리즘", "🌈", "무지개, 프리즘, 일곱빛깔, 스펙트럼, 虹, rainbow, prism", 0xFF38BDF8.toInt(), 0xFFF472B6.toInt()),
    BLOOD_MOON("붉은 달·다크", "🩸", "월식, 블러드문, 핏빛, 그림자, 뱀파이어, 紅い月, 闇, eclipse", 0xFFDC2626.toInt(), 0xFFFB7185.toInt()),
    CLOUD_SKY("푸른 하늘·구름", "🌤️", "파란 하늘, 흰구름, 비행운, 청명, 青空, 白い雲, blue sky", 0xFF38BDF8.toInt(), 0xFFE0F2FE.toInt()),
    COFFEE_CAFE("카페·로파이", "☕", "커피, 라떼, 카페, 에스프레소, 비오는 창가, 珈琲, 喫茶店, coffee", 0xFFD97706.toInt(), 0xFFFDE68A.toInt()),
    MIDNIGHT_DRIVE("새벽 드라이브", "🚗", "드라이브, 고속도로, 헤드라이트, 백미러, ドライブ, 夜道, highway", 0xFFF59E0B.toInt(), 0xFFEF4444.toInt()),
    ANIME_MAGIC("마법·판타지", "🪄", "마법, 마법진, 주문, 요정, 신비, 魔法, 呪文, magic, spell", 0xFFA855F7.toInt(), 0xFF22D3EE.toInt()),
    CHERRY_WINE("와인·재즈바", "🍷", "와인, 샴페인, 재즈, 칵테일, 위스키, ワイン, ジャズ, jazz, wine", 0xFFBE123C.toInt(), 0xFFFCD34D.toInt()),
    WATER_RIPPLE("호수·물결", "🪷", "호수, 연못, 잔물결, 반영, 연꽃, 湖, 波紋, ripple, lake", 0xFF14B8A6.toInt(), 0xFFBAE6FD.toInt()),
    UNDERWATER("심해·아쿠아리움", "🪼", "수족관, 아쿠아리움, 해파리, 물고기, 深海, クラゲ, aquarium, jellyfish", 0xFF0284C7.toInt(), 0xFF38BDF8.toInt()),
    SUNFLOWER("해바라기·들꽃", "🌻", "해바라기, 민들레, 들꽃, 꽃밭, 햇살, ひまわり, 花畑, sunflower", 0xFFFACC15.toInt(), 0xFF84CC16.toInt()),
    SNOWY_NIGHT("눈 오는 밤·성탄", "🎄", "크리스마스, 성탄절, 캐롤, 트리, 산타, 종소리, 聖夜, イブ, christmas", 0xFFF59E0B.toInt(), 0xFFEF4444.toInt()),
    // 신규 18종 분위기 테마 (총 60종)
    METEOR_SHOWER("유성우", "☄️", "유성우, 별똥별, 유성, 소원빌기, 流星群, 流れ星, meteor, shooting star", 0xFF60A5FA.toInt(), 0xFFF8FAFC.toInt()),
    BLIZZARD("눈보라", "🌬️", "눈보라, 폭설, 설원, 혹한, 吹雪, 銀世界, blizzard, snowstorm", 0xFFBAE6FD.toInt(), 0xFFF0F9FF.toInt()),
    MIST_FOG("새벽 안개", "🌫️", "안개, 물안개, 새벽안개, 흐린날, 霧, 朝霧, mist, fog, haze", 0xFFCBD5E1.toInt(), 0xFF94A3B8.toInt()),
    CANDLELIGHT("촛불·온기", "🕯️", "촛불, 벽난로, 온기, 촛농, 따스함, ろうそく, 暖炉, candle, fireplace", 0xFFF59E0B.toInt(), 0xFFFDE68A.toInt()),
    DANDELION("민들레 홀씨", "🌼", "민들레, 홀씨, 솜털, 바람결, たんぽぽ, 綿毛, dandelion, seeds", 0xFFFEFCE8.toInt(), 0xFFFDE047.toInt()),
    CITY_RAIN("도시의 빗속", "☔", "밤비, 빗길, 네온비, 가로등 비, 雨の街, 夜雨, city rain, rainy night", 0xFF22D3EE.toInt(), 0xFFF472B6.toInt()),
    SUN_GLINT("윤슬·물빛", "💎", "윤슬, 물빛, 반짝이는 물결, 햇살 파도, きらめき, 水面, sun glint, shimmer", 0xFF38BDF8.toInt(), 0xFFFEF9C3.toInt()),
    COSMIC_DUST("은하수·성단", "✨", "은하수, 성운, 성간, 별먼지, 天の川, 星屑, milky way, stardust", 0xFFA78BFA.toInt(), 0xFFF9A8D4.toInt()),
    CRYSTAL_PRISM("크리스탈 프리즘", "🔮", "크리스탈, 수정, 유리구슬, 굴절, 結晶, ガラス, crystal, prism glass", 0xFFE0F2FE.toInt(), 0xFFC4B5FD.toInt()),
    GOLDEN_HOUR("골든아워", "🌇", "골든아워, 오후 햇살, 창가 햇빛, 주황빛, 夕日, 木漏れ日, golden hour, sunlight", 0xFFFBBF24.toInt(), 0xFFFB923C.toInt()),
    PAPER_PLANE("종이비행기", "✈️", "종이비행기, 여행, 떠나자, 비행기, 紙飛行機, 旅立ち, paper plane, journey", 0xFF60A5FA.toInt(), 0xFFF8FAFC.toInt()),
    VINYL_LOUNGE("바이닐 라운지", "💿", "바이닐, LP, 턴테이블, 레코드, 어쿠스틱, レコード, 蓄音機, vinyl, turntable", 0xFFD97706.toInt(), 0xFFFCD34D.toInt()),
    THUNDER_CLOUD("먹구름", "⛈️", "먹구름, 흐린 하늘, 소나기 전, 우울한 구름, 暗雲, 曇り空, dark clouds, overcast", 0xFF64748B.toInt(), 0xFFA5B4FC.toInt()),
    WISTERIA("등나무 꽃비", "🪻", "등나무, 라벤더, 보라꽃, 제비꽃, 藤の花, ラベンダー, wisteria, lavender", 0xFFC084FC.toInt(), 0xFFE9D5FF.toInt()),
    BAMBOO_WIND("대나무 숲", "🎋", "대나무, 댓잎, 산들바람, 정원, 竹林, そよ風, bamboo, breeze", 0xFF34D399.toInt(), 0xFF6EE7B7.toInt()),
    FIRE_SPARKS("불꽃 스파크", "⚡", "스파크, 불티, 전율, 폭발, 질주, 火花, 閃光, sparks, ignite, electric", 0xFFFB923C.toInt(), 0xFFFEF08A.toInt()),
    PASTEL_CLOUDS("파스텔 구름", "🫧", "솜사탕, 파스텔, 분홍구름, 포근한, 綿あめ, パステル, pastel, cotton candy", 0xFFF9A8D4.toInt(), 0xFF93C5FD.toInt()),
    MIDNIGHT_OCEAN("달빛 밤바다", "🌙", "밤바다, 새벽바다, 달빛 파도, 고요한 바다, 夜の海, 月の海, midnight sea, dark ocean", 0xFF3B82F6.toInt(), 0xFFCBD5E1.toInt());

    companion object {
        fun fromKey(raw: String?): MoodEffectTheme? {
            if (raw.isNullOrBlank()) return null
            val norm = raw.trim().uppercase()
            return entries.firstOrNull { it.name == norm || it.label == raw.trim() }
        }
    }
}

data class MoodMatchResult(
    val theme: MoodEffectTheme,
    val keyword: String,
    val source: String,
    val reason: String = "",
)

data class MoodCollectionEntry(
    val songId: String,
    val theme: MoodEffectTheme,
    val title: String,
    val artistText: String,
    val thumbnail: String?,
    val durationSec: Int,
    val keyword: String,
    val source: String,
    val updatedAt: Long,
)

/**
 * AI 가사 분석 + 다국어 키워드·후렴 가중·감성 분류 기반 60종 곡 분위기 자동 매칭 이펙트 엔진.
 */
object CustomMoodEffects {
    const val CACHE_DIR_NAME = "ai_mood_effect_cache"
    private const val CACHE_VERSION = "v4"
    private const val RESOLVED_INDEX_FILE = "resolved_moods.json"

    /** 재생 화면 분위기 이펙트가 현재 실제로 보이고 있는지(0f..1f) — 베이스 모드 흰 빛 대체용. */
    @Volatile
    var activeVisualPresence: Float = 0f

    private val _activeMoodFlow = MutableStateFlow<MoodMatchResult?>(null)
    val activeMoodFlow: StateFlow<MoodMatchResult?> = _activeMoodFlow

    private val _noLyricsAccentFlow = MutableStateFlow(false)
    val noLyricsAccentFlow: StateFlow<Boolean> = _noLyricsAccentFlow

    private val _moodCollectionsVersion = MutableStateFlow(0)
    val moodCollectionsVersion: StateFlow<Int> = _moodCollectionsVersion

    private val overlayPauseCount = java.util.concurrent.atomic.AtomicInteger(0)
    private val _overlayPausedFlow = MutableStateFlow(false)
    /** 읽기용 모달 시트(AI 해석·댓글·옵션)가 화면을 덮은 동안 배경 이펙트·비주얼라이저 루프를 일시 정지합니다. */
    val overlayPausedFlow: StateFlow<Boolean> = _overlayPausedFlow

    fun pushOverlayPause() {
        val count = overlayPauseCount.incrementAndGet()
        if (count > 0) _overlayPausedFlow.value = true
    }

    fun popOverlayPause() {
        val count = overlayPauseCount.decrementAndGet().coerceAtLeast(0)
        if (count == 0) {
            overlayPauseCount.set(0)
            _overlayPausedFlow.value = false
        }
    }

    private val indexLock = Any()
    private val resolvedIndex = LinkedHashMap<String, MoodCollectionEntry>()
    @Volatile private var indexLoaded = false
    @Volatile private var legacySynced = false

    @Volatile
    var resolvedSongId: String? = null

    @Volatile
    var resolvedOverride: String = ""

    fun markResolved(songId: String?, overrideKey: String) {
        resolvedSongId = songId
        resolvedOverride = overrideKey
    }

    fun clearActiveMood() {
        resolvedSongId = null
        resolvedOverride = ""
        _activeMoodFlow.value = null
        _noLyricsAccentFlow.value = false
    }

    fun setNoLyricsAccentMode(active: Boolean) {
        _noLyricsAccentFlow.value = active
    }

    private val memCache = object : LinkedHashMap<String, MoodMatchResult>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MoodMatchResult>?) = size > 96
    }
    private val inFlightLocks = ConcurrentHashMap<String, Mutex>()

    private data class KeywordRule(
        val theme: MoodEffectTheme,
        val strongWords: List<String>,
        val normalWords: List<String>,
        val specificityBonus: Int = 0,
    )

    private val KEYWORD_RULES = listOf(
        KeywordRule(
            MoodEffectTheme.SNOWY_NIGHT,
            strongWords = listOf("크리스마스", "성탄절", "화이트 크리스마스", "징글벨", "산타클로스", "크리스마스 이브", "クリスマス", "聖夜", "ジングルベル", "christmas", "xmas", "silent night", "santa"),
            normalWords = listOf("트리", "캐롤", "선물", "이브", "종소리", "눈 오는 밤", "winter wonderland", "carol", "mistletoe"),
        ),
        KeywordRule(
            MoodEffectTheme.CHERRY_BLOSSOM,
            strongWords = listOf("벚꽃", "사쿠라", "꽃비", "桜", "さくら", "sakura", "cherry blossom", "cherry blossoms"),
            normalWords = listOf("꽃잎", "흩날리", "꽃잎이", "花びら", "petal", "petals"),
        ),
        KeywordRule(
            MoodEffectTheme.FIREWORKS,
            strongWords = listOf("불꽃놀이", "폭죽", "팡파레", "花火", "打ち上げ花火", "firework", "fireworks"),
            normalWords = listOf("축제", "페스티벌", "파티", "祭り", "festival", "celebration"),
        ),
        KeywordRule(
            MoodEffectTheme.BUTTERFLY,
            strongWords = listOf("나비", "호접몽", "나비처럼", "나비가", "날갯짓", "蝶々", "胡蝶", "butterfly", "butterflies", "monarch"),
            normalWords = listOf("번데기", "팔랑", "날개짓", "蝶", "ちょう", "flutter", "wings"),
        ),
        KeywordRule(
            MoodEffectTheme.LANTERN,
            strongWords = listOf("풍등", "등불", "청사초롱", "촛불", "초롱불", "ランタン", "灯篭", "提灯", "sky lantern", "lantern", "lanterns"),
            normalWords = listOf("등불이", "작은 불빛", "소원을 빌", "candlelight", "candle", "wishing light"),
        ),
        KeywordRule(
            MoodEffectTheme.ANIME_MAGIC,
            strongWords = listOf("마법", "마법진", "마법처럼", "주문", "마녀", "판타지", "아르카나", "魔法", "呪文", "魔力", "magic", "magical", "arcane", "witchcraft"),
            normalWords = listOf("기적", "요술", "신비한", "마력", "spell", "enchant", "wizard", "sorcery"),
        ),
        KeywordRule(
            MoodEffectTheme.BLOOD_MOON,
            strongWords = listOf("붉은 달", "블러드문", "월식", "개기월식", "뱀파이어", "핏빛", "紅い月", "ブラッドムーン", "月食", "blood moon", "eclipse", "vampire"),
            normalWords = listOf("그림자", "어둠 속", "심연", "붉은 밤", "影", "闇", "crimson moon", "shadow", "darkness"),
        ),
        KeywordRule(
            MoodEffectTheme.RAINBOW,
            strongWords = listOf("무지개", "프리즘", "일곱빛깔", "오색", "스펙트럼", "虹", "虹色", "プリズム", "rainbow", "prism", "over the rainbow"),
            normalWords = listOf("무지갯빛", "다채로운", "일곱 색", "multicolor", "spectrum"),
        ),
        KeywordRule(
            MoodEffectTheme.GOLD_LUXURY,
            strongWords = listOf("다이아몬드", "황금", "왕관", "크라운", "황금빛", "골드", "찬란", "ダイヤモンド", "黄金", "王冠", "diamond", "diamonds", "golden", "crown", "luxury"),
            normalWords = listOf("보석", "반짝이는 금", "티아라", "빛나", "gold", "jewel", "treasure", "shine bright"),
        ),
        KeywordRule(
            MoodEffectTheme.COFFEE_CAFE,
            strongWords = listOf("아메리카노", "에스프레소", "카푸치노", "카페라떼", "카페", "커피", "원두", "티타임", "珈琲", "コーヒー", "カフェ", "coffee", "espresso", "cafe", "latte", "cappuccino"),
            normalWords = listOf("라떼", "홍차", "찻잔", "로파이", "따뜻한 잔", "喫茶", "tea time", "lo-fi", "lofi"),
        ),
        KeywordRule(
            MoodEffectTheme.MIDNIGHT_DRIVE,
            strongWords = listOf("새벽 드라이브", "드라이브", "고속도로", "헤드라이트", "백미러", "차창", "와이퍼", "深夜ドライブ", "高速道路", "midnight drive", "highway", "headlight", "headlights"),
            normalWords = listOf("핸들", "액셀", "밤길", "아스팔트", "ドライブ", "夜道", "driving", "rearview", "cruising"),
        ),
        KeywordRule(
            MoodEffectTheme.CHERRY_WINE,
            strongWords = listOf("와인", "샴페인", "재즈", "칵테일", "위스키", "버건디", "체리와인", "ワイン", "シャンパン", "ジャズ", "cherry wine", "champagne", "whiskey", "cocktail", "jazz"),
            normalWords = listOf("바텐더", "취해", "건배", "라운지", "벨벳 밤", "bar", "lounge", "tipsy", "red wine"),
        ),
        KeywordRule(
            MoodEffectTheme.UNDERWATER,
            strongWords = listOf("아쿠아리움", "수족관", "해파리", "심해", "산호초", "인어", "물고기", "水族館", "クラゲ", "深海", "aquarium", "jellyfish", "underwater", "coral", "mermaid"),
            normalWords = listOf("바닷속", "잠수", "유영", "숨을 참", "deep sea", "submerged", "dolphin"),
        ),
        KeywordRule(
            MoodEffectTheme.WATER_RIPPLE,
            strongWords = listOf("물결", "잔물결", "파문", "호수", "연못", "연꽃", "윤슬", "수면", "波紋", "湖", "水面", "ripple", "ripples", "lake", "pond", "lotus"),
            normalWords = listOf("강물", "흐르는 물", "비친 모습", "맑은 물", "river", "stream", "reflection"),
        ),
        KeywordRule(
            MoodEffectTheme.CLOUD_SKY,
            strongWords = listOf("파란 하늘", "푸른 하늘", "뭉게구름", "비행운", "비행기", "구름 위", "청명", "青空", "ひこうき雲", "入道雲", "blue sky", "clear sky", "contrail", "above the clouds"),
            normalWords = listOf("하늘을 보", "흰 구름", "맑은 하늘", "구름", "雲", "空", "sky", "clouds", "airplane"),
        ),
        KeywordRule(
            MoodEffectTheme.SUNFLOWER,
            strongWords = listOf("해바라기", "민들레", "코스모스", "들꽃", "꽃밭", "유채꽃", "ひまわり", "たんぽぽ", "花畑", "sunflower", "dandelion", "wildflower", "meadow"),
            normalWords = listOf("꽃이 피", "들판", "노란 꽃", "화원", "blooming", "flower field", "daisy"),
        ),
        KeywordRule(
            MoodEffectTheme.AURORA,
            strongWords = listOf("오로라", "극광", "빛의 커튼", "オーロラ", "極光", "aurora", "northern lights"),
            normalWords = listOf("북극", "영롱한 빛", "극지방", "polar"),
        ),
        KeywordRule(
            MoodEffectTheme.SPACE,
            strongWords = listOf("은하계", "블랙홀", "무중력", "우주선", "행성", "성운", "코스모스", "宇宙", "惑星", "星雲", "cosmos", "spaceship", "planet", "nebula", "zero gravity"),
            normalWords = listOf("우주", "궤도", "소행성", "space", "universe", "orbit", "gravity", "astronaut"),
        ),
        KeywordRule(
            MoodEffectTheme.MOONLIGHT,
            strongWords = listOf("보름달", "초승달", "달빛", "월광", "満月", "三日月", "月明かり", "月光", "moonlight", "full moon", "crescent"),
            normalWords = listOf("달님", "은빛 달", "둥근 달", "月", "moon", "lunar"),
        ),
        KeywordRule(
            MoodEffectTheme.CYBER,
            strongWords = listOf("사이버", "글리치", "매트릭스", "신스웨이브", "홀로그램", "サイバー", "グリッチ", "cyberpunk", "cyber", "glitch", "matrix", "hologram"),
            normalWords = listOf("디지털", "가상세계", "시뮬레이션", "인공지능", "デジタル", "digital", "virtual", "synthwave"),
        ),
        KeywordRule(
            MoodEffectTheme.CLUB,
            strongWords = listOf("미러볼", "댄스플로어", "스테이지", "클럽", "디스코", "ディスコ", "クラブ", "disco", "dance floor", "nightclub", "spotlight"),
            normalWords = listOf("춤춰", "춤을 춰", "댄스", "리듬", "그루브", "비트", "ダンス", "踊", "dance", "club", "groove", "rhythm"),
        ),
        KeywordRule(
            MoodEffectTheme.ROSE,
            strongWords = listOf("장미", "장미꽃", "붉은 장미", "장미 가시", "薔薇", "バラ", "rose", "roses", "crimson rose", "scarlet"),
            normalWords = listOf("가시", "매혹", "유혹", "벨벳", "루비", "붉게 물든", "velvet", "thorn", "ruby", "crimson"),
        ),
        KeywordRule(
            MoodEffectTheme.DESERT,
            strongWords = listOf("사막", "신기루", "오아시스", "모래바람", "모래언덕", "砂漠", "蜃気楼", "desert", "mirage", "oasis", "sandstorm"),
            normalWords = listOf("모래", "황야", "열기", "협곡", "砂", "sand", "dune", "canyon"),
        ),
        KeywordRule(
            MoodEffectTheme.FOREST,
            strongWords = listOf("나무들", "숲속", "울창한 숲", "나뭇잎", "피톤치드", "木々", "木漏れ日", "深い森", "forest", "woodland", "canopy"),
            normalWords = listOf("숲", "나무", "초록빛", "풀잎", "산책길", "森", "緑", "木の葉", "woods", "trees", "nature", "leaves"),
        ),
        KeywordRule(
            MoodEffectTheme.DAWN,
            strongWords = listOf("새벽녁", "여명", "동트기", "해돋이", "일출", "아침안개", "이른 아침", "夜明け", "朝焼け", "黎明", "dawn", "sunrise", "daybreak", "first light"),
            normalWords = listOf("새벽", "첫빛", "동이 트", "이슬", "아침 햇살", "morning mist", "early morning"),
        ),
        KeywordRule(
            MoodEffectTheme.NOSTALGIA,
            strongWords = listOf("추억", "필름카메라", "폴라로이드", "카세트테이프", "옛 사진", "아날로그", "思い出", "懐かしい", "レトロ", "nostalgia", "polaroid", "vintage", "retro"),
            normalWords = listOf("어린시절", "옛날", "기억", "앨범", "필름", "흑백", "memory", "memories", "film", "photograph", "yesterday"),
        ),
        KeywordRule(
            MoodEffectTheme.STORM,
            strongWords = listOf("천둥", "번개", "벼락", "폭풍", "태풍", "폭우", "雷", "稲妻", "嵐", "thunder", "lightning", "thunderstorm"),
            normalWords = listOf("바람이 몰아", "소용돌이", "storm", "tempest", "hurricane"),
        ),
        KeywordRule(
            MoodEffectTheme.RAIN,
            strongWords = listOf("빗소리", "빗물", "소나기", "장마", "우산", "이슬비", "가랑비", "雨音", "梅雨", "傘", "raindrop", "raindrops", "drizzle"),
            normalWords = listOf("비가 ", "비가내", "비 내리", "비에 젖", "비처럼", "아메", "雨", "rain", "rainy", "pouring"),
        ),
        KeywordRule(
            MoodEffectTheme.SNOW,
            strongWords = listOf("첫눈", "함박눈", "눈꽃", "눈송이", "설원", "눈이 내", "눈사람", "粉雪", "吹雪", "snowfall", "snowflake", "snowflakes"),
            normalWords = listOf("하얀 눈", "흰 눈", "설경", "雪", "ゆき", "snow", "snowing", "snowy"),
        ),
        KeywordRule(
            MoodEffectTheme.NIGHT_SKY,
            strongWords = listOf("밤하늘", "은하수", "별똥별", "유성", "별빛", "별자리", "夜空", "星空", "銀河", "流れ星", "night sky", "starlight", "milky way"),
            normalWords = listOf("새벽별", "밤의 별", "어둔 하늘", "별이 빛", "星", "starry", "stars", "galaxy", "constellation"),
        ),
        KeywordRule(
            MoodEffectTheme.OCEAN,
            strongWords = listOf("바닷가", "파도", "해변", "수평선", "백사장", "바닷물", "모래사장", "砂浜", "海辺", "波音", "ocean", "waves", "seashore"),
            normalWords = listOf("바다", "항해", "푸른 물", "海", "波", "sea", "beach", "tide", "surf"),
        ),
        KeywordRule(
            MoodEffectTheme.SUNSET,
            strongWords = listOf("노을", "석양", "황혼", "해질녘", "붉은 하늘", "夕焼け", "夕暮れ", "黄昏", "sunset", "twilight", "dusk"),
            normalWords = listOf("저녁놀", "해가 지", "저무는", "golden hour", "horizon"),
        ),
        KeywordRule(
            MoodEffectTheme.FIREFLY,
            strongWords = listOf("반딧불", "반딧불이", "개똥벌레", "蛍", "ほたる", "firefly", "fireflies"),
            normalWords = listOf("반짝이는 숲", "요정", "마법 같은", "동화 속", "fairytale", "enchanted", "glowing"),
        ),
        KeywordRule(
            MoodEffectTheme.NEON_CITY,
            strongWords = listOf("네온", "네온사인", "야경", "가로등", "미드나잇", "ネオン", "夜景", "都会", "neon", "skyline", "city lights"),
            normalWords = listOf("도시", "빌딩", "새벽 거리", "전광판", "街灯", "midnight", "downtown"),
        ),
        KeywordRule(
            MoodEffectTheme.SPRING,
            strongWords = listOf("봄바람", "봄날", "새봄", "꽃바람", "새싹", "春風", "春の日", "springtime"),
            normalWords = listOf("봄이 ", "봄은 ", "봄의 ", "따스한", "꽃봉오리", "산들바람", "春", "spring", "breeze", "bloom"),
        ),
        KeywordRule(
            MoodEffectTheme.SUMMER,
            strongWords = listOf("한여름", "뜨거운 태양", "여름밤", "여름날", "아이스", "真夏", "summertime"),
            normalWords = listOf("여름", "태양", "햇살", "청량", "선풍기", "夏", "太陽", "summer", "sunshine", "sunny"),
        ),
        KeywordRule(
            MoodEffectTheme.AUTUMN,
            strongWords = listOf("가을", "낙엽", "단풍", "갈대", "은행나무", "紅葉", "落ち葉", "枯葉", "autumn", "fall leaves"),
            normalWords = listOf("쓸쓸한 바람", "낙엽이", "붉은 잎", "秋", "あき", "september", "october"),
        ),
        KeywordRule(
            MoodEffectTheme.WINTER,
            strongWords = listOf("한겨울", "입김", "빙하", "고드름", "서리", "겨울밤", "真冬", "frost"),
            normalWords = listOf("겨울", "추위", "얼음", "시린", "찬 바람", "冬", "ふゆ", "winter", "december", "freezing"),
        ),
        KeywordRule(
            MoodEffectTheme.FIRE,
            strongWords = listOf("화염", "불길", "불꽃", "타올라", "불태워", "잿더미", "炎", "燃え", "inferno", "wildfire"),
            normalWords = listOf("불타", "뜨겁게", "열정", "불씨", "火花", "fire", "flame", "burn", "burning", "blaze"),
        ),
        KeywordRule(
            MoodEffectTheme.BREAKUP,
            strongWords = listOf("이별", "헤어짐", "헤어져", "이별하", "실연", "미련", "別れ", "失恋", "heartbreak", "breakup"),
            normalWords = listOf("눈물", "그리움", "그리워", "외로움", "혼자", "떠나간", "슬픔", "안녕", "涙", "寂しい", "lonely", "tears", "goodbye", "miss you"),
        ),
        KeywordRule(
            MoodEffectTheme.LOVE,
            strongWords = listOf("사랑해", "사랑하", "첫사랑", "고백", "로맨스", "심장박동", "愛してる", "大好き", "恋心", "fall in love"),
            normalWords = listOf("사랑", "설렘", "두근거", "연인", "키스", "포옹", "마음속", "愛", "恋", "好き", "love", "darling", "romance", "heartbeat", "sweetheart"),
        ),
        KeywordRule(
            MoodEffectTheme.DREAM,
            strongWords = listOf("몽환", "백일몽", "꿈결", "꿈속", "유영", "幻想", "夢の中", "daydream", "floating"),
            normalWords = listOf("꿈", "환상", "날개", "하늘을 날", "천사", "夢", "翼", "dream", "fantasy", "angel"),
        ),
        // 신규 18종 분위기 테마 키워드 규칙 (구체적 이미지에 specificityBonus 부여)
        KeywordRule(
            MoodEffectTheme.METEOR_SHOWER,
            strongWords = listOf("유성우", "별똥별", "유성", "떨어지는 별", "流星群", "流れ星", "meteor", "shooting star", "falling star"),
            normalWords = listOf("소원을 빌", "별이 떨어", "별이 쏟아", "밤하늘을 가르", "願い事", "comet", "wish upon"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.BLIZZARD,
            strongWords = listOf("눈보라", "폭설", "설원", "혹한", "눈폭풍", "吹雪", "大雪", "blizzard", "snowstorm", "whiteout"),
            normalWords = listOf("얼어붙", "매서운 바람", "눈이 몰아", "凍える", "frozen wind", "freezing snow"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.MIST_FOG,
            strongWords = listOf("물안개", "새벽안개", "안개 속", "안개가 낀", "짙은 안개", "朝霧", "濃霧", "mist", "foggy", "haze"),
            normalWords = listOf("안개", "뿌연", "희미한", "흐릿한", "霧", "霞", "fog", "blurry", "veil"),
            specificityBonus = 1,
        ),
        KeywordRule(
            MoodEffectTheme.CANDLELIGHT,
            strongWords = listOf("촛불", "벽난로", "촛농", "양초", "장작불", "ろうそく", "キャンドル", "暖炉", "candlelight", "fireplace"),
            normalWords = listOf("온기", "따스한 빛", "작은 불빛", "포근한 밤", "灯火", "candle", "hearth", "warm glow"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.DANDELION,
            strongWords = listOf("민들레", "홀씨", "민들레 홀씨", "たんぽぽ", "綿毛", "dandelion", "dandelion seeds"),
            normalWords = listOf("솜털", "바람에 날려", "흩날려 가", "피어나는 들꽃", "ふわり", "fluff", "drifting seed"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.CITY_RAIN,
            strongWords = listOf("밤비", "빗길", "네온 비", "비 오는 밤거리", "젖은 아스팔트", "雨の街", "夜雨", "city rain", "rainy night", "wet street"),
            normalWords = listOf("가로등 아래 비", "우산 속 거리", "창밖 빗물", "네온사인 비", "ネオンと雨", "rainy city", "puddle"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.SUN_GLINT,
            strongWords = listOf("윤슬", "물빛", "반짝이는 물결", "수면 위 햇살", "水面", "きらめき", "sun glint", "water shimmer", "sparkling water"),
            normalWords = listOf("빛나는 바다", "햇살이 부서", "잔잔히 빛나", "波光", "glittering sea", "sunlit waves"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.COSMIC_DUST,
            strongWords = listOf("은하수", "성간", "별먼지", "은하", "성단", "天の川", "星屑", "銀河", "milky way", "stardust", "nebula"),
            normalWords = listOf("수억 개의 별", "별빛이 쏟아", "우주의 먼지", "星々", "galaxy", "constellation", "starlight"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.CRYSTAL_PRISM,
            strongWords = listOf("크리스탈", "유리구슬", "수정", "프리즘 빛", "유리조각", "クリスタル", "結晶", "ガラス玉", "crystal", "prism", "glass shard"),
            normalWords = listOf("투명한 빛", "굴절", "반짝이는 유리", "透明", "refract", "shimmering glass", "diamond light"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.GOLDEN_HOUR,
            strongWords = listOf("골든아워", "오후 햇살", "창가 햇빛", "황금빛 노을", "golden hour", "afternoon sun", "amber light"),
            normalWords = listOf("따스한 햇살", "주황빛 하늘", "늦은 오후", "긴 그림자", "夕陽", "日差し", "warm sunlight", "sunbeam"),
            specificityBonus = 1,
        ),
        KeywordRule(
            MoodEffectTheme.PAPER_PLANE,
            strongWords = listOf("종이비행기", "비행기 표", "여행을 떠나", "紙飛行機", "paper plane", "paper airplane"),
            normalWords = listOf("떠나자", "여행", "공항", "하늘을 날아", "멀리 날아", "旅立ち", "飛行機", "journey", "take flight", "wanderlust"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.VINYL_LOUNGE,
            strongWords = listOf("바이닐", "턴테이블", "LP판", "레코드판", "축음기", "レコード", "ターンテーブル", "vinyl", "turntable", "gramophone"),
            normalWords = listOf("LP", "레코드", "어쿠스틱", "재즈 라운지", "지지직", "바늘이 돌", "analog", "lofi", "lo-fi", "cassette"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.THUNDER_CLOUD,
            strongWords = listOf("먹구름", "비구름", "소나기 전", "어두운 구름", "暗雲", "雨雲", "thundercloud", "dark clouds", "overcast"),
            normalWords = listOf("흐린 하늘", "잿빛 하늘", "우중충", "먹먹한 하늘", "曇り空", "heavy sky", "grey clouds", "gloomy"),
            specificityBonus = 1,
        ),
        KeywordRule(
            MoodEffectTheme.WISTERIA,
            strongWords = listOf("등나무", "라벤더", "보라꽃", "제비꽃", "라일락", "藤の花", "ラベンダー", "ライラック", "wisteria", "lavender", "lilac"),
            normalWords = listOf("보랏빛 꽃", "연보라", "꽃향기", "紫の花", "violet petals", "purple bloom"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.BAMBOO_WIND,
            strongWords = listOf("대나무", "댓잎", "대숲", "산들바람", "竹林", "笹の葉", "bamboo", "bamboo forest"),
            normalWords = listOf("청량한 바람", "초록 바람", "풀잎 소리", "솔바람", "そよ風", "青葉", "gentle breeze", "rustling leaves"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.FIRE_SPARKS,
            strongWords = listOf("스파크", "불티", "불꽃이 튀", "전율", "폭발해", "火花", "閃光", "sparks", "ignite", "wildfire", "electric shock"),
            normalWords = listOf("질주", "터져버려", "심장이 터", "아드레날린", "번쩍", "燃え上がれ", "overdrive", "adrenaline", "explosion", "voltage"),
            specificityBonus = 1,
        ),
        KeywordRule(
            MoodEffectTheme.PASTEL_CLOUDS,
            strongWords = listOf("솜사탕", "파스텔", "분홍 구름", "마시멜로", "綿あめ", "パステル", "cotton candy", "pastel clouds", "marshmallow"),
            normalWords = listOf("포근한 구름", "달콤한 하늘", "핑크빛 하늘", "몽실몽실", "ふわふわ", "fluffy clouds", "sweet sky", "soft pink"),
            specificityBonus = 2,
        ),
        KeywordRule(
            MoodEffectTheme.MIDNIGHT_OCEAN,
            strongWords = listOf("밤바다", "새벽바다", "달빛 바다", "검은 바다", "夜の海", "月の海", "midnight ocean", "midnight sea", "dark ocean"),
            normalWords = listOf("고요한 파도", "어두운 수평선", "밤의 파도", "밤 해변", "夜の波", "moonlit sea", "night waves"),
            specificityBonus = 2,
        ),
    )

    fun updateActiveMood(result: MoodMatchResult?) {
        _activeMoodFlow.value = result
    }

    fun clearMemoryCache() {
        synchronized(memCache) { memCache.clear() }
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        return md.digest(input.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun cacheDir(context: Context): File = File(context.filesDir, CACHE_DIR_NAME).apply { mkdirs() }

    private fun cacheKey(songId: String, config: AiConfig): String =
        "${CACHE_VERSION}_${md5(songId)}_${md5("${config.provider.name}_${config.model}_${config.endpoint}").take(10)}"

    private fun cleanLyricTexts(lines: List<LyricLine>): List<String> = lines.mapNotNull { line ->
        if (line.isGap) return@mapNotNull null
        val t = line.text.trim()
        if (t.isBlank() || (t.startsWith("[") && t.endsWith("]"))) null else t
    }

    fun hasActualLyrics(lines: List<LyricLine>): Boolean = cleanLyricTexts(lines).isNotEmpty()

    fun getCachedAiMatch(context: Context, songId: String): MoodMatchResult? {
        val appCtx = context.applicationContext
        val config = AiTranslationConfigStore.getConfig(appCtx)
        val key = cacheKey(songId, config)
        synchronized(memCache) { memCache[key]?.let { return it } }
        val dir = cacheDir(appCtx)
        val exactFile = File(dir, "$key.json")
        if (exactFile.exists()) {
            parseAiCacheFile(exactFile)?.let { res ->
                synchronized(memCache) { memCache[key] = res }
                return res
            }
        }
        // 모델/프로바이더 변경 후에도 같은 곡의 기존 AI 분석 캐시 파일을 재사용
        val prefix = "${CACHE_VERSION}_${md5(songId)}_"
        val altFiles = dir.listFiles { f -> f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        for (f in altFiles) {
            parseAiCacheFile(f)?.let { res ->
                synchronized(memCache) { memCache[key] = res }
                return res
            }
        }
        // 백업 복원 직후 등 resolvedIndex에만 남아있는 AI 판별 결과 폴백
        ensureIndexLoaded(appCtx)
        val indexed = synchronized(indexLock) { resolvedIndex[songId] }
        if (indexed != null && indexed.source.contains("AI", ignoreCase = true)) {
            val res = MoodMatchResult(
                theme = indexed.theme,
                keyword = indexed.keyword.ifBlank { indexed.theme.label },
                source = indexed.source,
                reason = "",
            )
            synchronized(memCache) { memCache[key] = res }
            return res
        }
        return null
    }

    private fun parseAiCacheFile(file: File): MoodMatchResult? = runCatching {
        val obj = JSONObject(file.readText(Charsets.UTF_8))
        val theme = MoodEffectTheme.fromKey(obj.optString("theme")) ?: return@runCatching null
        val keyword = obj.optString("keyword", theme.label).trim().ifBlank { theme.label }
        val reason = obj.optString("reason", "").trim()
        MoodMatchResult(theme = theme, keyword = keyword, source = "AI 분석", reason = reason)
    }.getOrNull()

    private fun saveAiMatch(context: Context, key: String, song: Song, result: MoodMatchResult) {
        synchronized(memCache) { memCache[key] = result }
        val shown = SongVersions.shownOf(song)
        runCatching {
            val obj = JSONObject().apply {
                put("songId", song.id)
                put("theme", result.theme.name)
                put("keyword", result.keyword)
                put("reason", result.reason)
                put("title", shown.title)
                put("artistText", shown.artistText)
                put("thumbnail", shown.thumbnail ?: song.thumbnail ?: "")
                put("durationSec", song.durationSec)
                put("savedAt", System.currentTimeMillis())
            }
            File(cacheDir(context), "$key.json").writeText(obj.toString(), Charsets.UTF_8)
        }
        recordResolvedMood(context, song, result)
    }

    private fun ensureIndexLoaded(context: Context) {
        if (indexLoaded) return
        synchronized(indexLock) {
            if (indexLoaded) return
            resolvedIndex.clear()
            val file = File(cacheDir(context), RESOLVED_INDEX_FILE)
            if (file.exists()) {
                runCatching {
                    val arr = JSONArray(file.readText(Charsets.UTF_8))
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val songId = o.optString("songId").trim()
                        val theme = MoodEffectTheme.fromKey(o.optString("theme")) ?: continue
                        if (songId.isBlank()) continue
                        resolvedIndex[songId] = MoodCollectionEntry(
                            songId = songId,
                            theme = theme,
                            title = o.optString("title"),
                            artistText = o.optString("artistText"),
                            thumbnail = o.optString("thumbnail").takeIf { it.isNotBlank() },
                            durationSec = o.optInt("durationSec", 0),
                            keyword = o.optString("keyword", theme.label),
                            source = o.optString("source", "자동 판별"),
                            updatedAt = o.optLong("updatedAt", 0L),
                        )
                    }
                }
            }
            indexLoaded = true
        }
    }

    private fun writeIndexLocked(context: Context) {
        runCatching {
            val arr = JSONArray()
            for (e in resolvedIndex.values) {
                arr.put(JSONObject().apply {
                    put("songId", e.songId)
                    put("theme", e.theme.name)
                    put("title", e.title)
                    put("artistText", e.artistText)
                    put("thumbnail", e.thumbnail ?: "")
                    put("durationSec", e.durationSec)
                    put("keyword", e.keyword)
                    put("source", e.source)
                    put("updatedAt", e.updatedAt)
                })
            }
            File(cacheDir(context.applicationContext), RESOLVED_INDEX_FILE)
                .writeText(arr.toString(), Charsets.UTF_8)
        }
    }

    fun flushToDisk(context: Context) {
        val appCtx = context.applicationContext
        ensureIndexLoaded(appCtx)
        val dir = cacheDir(appCtx)
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("${CACHE_VERSION}_") && f.name.endsWith(".json") }
        synchronized(indexLock) {
            // 아직 resolvedIndex에 반영되지 않았더라도 자체 메타데이터를 지닌 v3_*.json 항목을 함께 병합해 백업 보장
            files?.forEach { f ->
                runCatching {
                    val obj = JSONObject(f.readText(Charsets.UTF_8))
                    val songId = obj.optString("songId").trim()
                    val title = obj.optString("title").trim()
                    val theme = MoodEffectTheme.fromKey(obj.optString("theme")) ?: return@runCatching
                    if (songId.isNotBlank() && songId !in resolvedIndex && title.isNotBlank()) {
                        resolvedIndex[songId] = MoodCollectionEntry(
                            songId = songId,
                            theme = theme,
                            title = title,
                            artistText = obj.optString("artistText"),
                            thumbnail = obj.optString("thumbnail").takeIf { it.isNotBlank() },
                            durationSec = obj.optInt("durationSec", 0),
                            keyword = obj.optString("keyword", theme.label).trim().ifBlank { theme.label },
                            source = "AI 분석",
                            updatedAt = obj.optLong("savedAt", f.lastModified()),
                        )
                    }
                }
            }
            writeIndexLocked(appCtx)
        }
    }

    fun reloadFromDisk(context: Context) {
        val appCtx = context.applicationContext
        synchronized(indexLock) {
            resolvedIndex.clear()
            indexLoaded = false
            legacySynced = false
        }
        ensureIndexLoaded(appCtx)
        _moodCollectionsVersion.value = _moodCollectionsVersion.value + 1
    }

    fun recordResolvedMood(context: Context, song: Song, result: MoodMatchResult) {
        if (result.source == "직접 고정 선택") return
        val appCtx = context.applicationContext
        ensureIndexLoaded(appCtx)
        val shown = SongVersions.shownOf(song)
        val now = System.currentTimeMillis()
        var changed = false
        synchronized(indexLock) {
            val existing = resolvedIndex[song.id]
            val incomingIsAi = result.source.contains("AI", ignoreCase = true)
            val existingIsAi = existing?.source?.contains("AI", ignoreCase = true) == true
            if (existing != null && existingIsAi && !incomingIsAi) {
                return
            }
            val next = MoodCollectionEntry(
                songId = song.id,
                theme = result.theme,
                title = shown.title,
                artistText = shown.artistText,
                thumbnail = shown.thumbnail ?: song.thumbnail,
                durationSec = song.durationSec.takeIf { it > 0 } ?: (existing?.durationSec ?: 0),
                keyword = result.keyword,
                source = result.source,
                updatedAt = now,
            )
            val metaChanged = existing == null ||
                existing.theme != next.theme ||
                existing.source != next.source ||
                existing.title != next.title ||
                existing.thumbnail != next.thumbnail
            resolvedIndex[song.id] = next
            if (metaChanged) {
                writeIndexLocked(appCtx)
                changed = true
            }
        }
        if (changed) {
            _moodCollectionsVersion.value = _moodCollectionsVersion.value + 1
        }
    }

    fun removeResolvedMood(context: Context, songId: String) {
        val appCtx = context.applicationContext
        ensureIndexLoaded(appCtx)
        val removed = synchronized(indexLock) {
            val prev = resolvedIndex.remove(songId)
            if (prev != null) writeIndexLocked(appCtx)
            prev != null
        }
        if (removed) {
            _moodCollectionsVersion.value = _moodCollectionsVersion.value + 1
        }
    }

    fun getMoodCollectionSummaries(context: Context): List<Pair<MoodEffectTheme, List<MoodCollectionEntry>>> {
        val appCtx = context.applicationContext
        ensureIndexLoaded(appCtx)
        val snapshot = synchronized(indexLock) { resolvedIndex.values.toList() }
        if (snapshot.isEmpty()) return emptyList()
        return snapshot
            .groupBy { it.theme }
            .entries
            .map { (theme, list) -> theme to list.sortedByDescending { it.updatedAt } }
            .sortedWith(
                compareByDescending<Pair<MoodEffectTheme, List<MoodCollectionEntry>>> { it.second.size }
                    .thenByDescending { it.second.firstOrNull()?.updatedAt ?: 0L },
            )
    }

    fun getSongsForMood(context: Context, theme: MoodEffectTheme): List<MoodCollectionEntry> {
        val appCtx = context.applicationContext
        ensureIndexLoaded(appCtx)
        return synchronized(indexLock) {
            resolvedIndex.values.filter { it.theme == theme }.sortedByDescending { it.updatedAt }
        }
    }

    /**
     * 주어진 곡 ID 목록에 대해 로컬에 이미 캐시된 무드 테마(resolvedIndex 또는 AI 분석 캐시)를 읽기 전용으로 조회합니다.
     * 네트워크 요청이나 AI API 호출을 절대 수행하지 않습니다.
     */
    fun getCachedMoodThemesForSongs(context: Context, songIds: Collection<String>): Map<String, MoodEffectTheme> {
        if (songIds.isEmpty()) return emptyMap()
        val appCtx = context.applicationContext
        ensureIndexLoaded(appCtx)
        val result = LinkedHashMap<String, MoodEffectTheme>(songIds.size)
        val missing = ArrayList<String>()
        synchronized(indexLock) {
            for (id in songIds) {
                if (id.isBlank()) continue
                val entry = resolvedIndex[id]
                if (entry != null) {
                    result[id] = entry.theme
                } else {
                    missing.add(id)
                }
            }
        }
        for (id in missing) {
            getCachedAiMatch(appCtx, id)?.let { result[id] = it.theme }
        }
        return result
    }

    suspend fun syncExistingAiCaches(context: Context, knownSongs: Collection<Song>) = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        ensureIndexLoaded(appCtx)
        if (legacySynced && knownSongs.isEmpty()) return@withContext
        val dir = cacheDir(appCtx)
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("${CACHE_VERSION}_") && f.name.endsWith(".json") }
            ?.takeIf { it.isNotEmpty() } ?: run {
            legacySynced = true
            return@withContext
        }

        data class CachedDiskMood(
            val songId: String?,
            val theme: MoodEffectTheme,
            val keyword: String,
            val savedAt: Long,
            val title: String?,
            val artistText: String,
            val thumbnail: String?,
            val durationSec: Int,
        )
        val byMd5 = HashMap<String, CachedDiskMood>(files.size)
        for (f in files) {
            val parts = f.nameWithoutExtension.split('_')
            val hash = parts.getOrNull(1)?.takeIf { it.length == 32 } ?: continue
            runCatching {
                val obj = JSONObject(f.readText(Charsets.UTF_8))
                val theme = MoodEffectTheme.fromKey(obj.optString("theme")) ?: return@runCatching
                val keyword = obj.optString("keyword", theme.label).trim().ifBlank { theme.label }
                val savedAt = obj.optLong("savedAt", f.lastModified())
                val songId = obj.optString("songId").trim().takeIf { it.isNotBlank() }
                val title = obj.optString("title").trim().takeIf { it.isNotBlank() }
                val artistText = obj.optString("artistText")
                val thumbnail = obj.optString("thumbnail").trim().takeIf { it.isNotBlank() }
                val durationSec = obj.optInt("durationSec", 0)
                val prev = byMd5[hash]
                if (prev == null || savedAt > prev.savedAt) {
                    byMd5[hash] = CachedDiskMood(songId, theme, keyword, savedAt, title, artistText, thumbnail, durationSec)
                }
            }
        }
        if (byMd5.isEmpty()) {
            legacySynced = true
            return@withContext
        }

        val songMap = HashMap<String, Song>(knownSongs.size)
        for (s in knownSongs) {
            songMap.putIfAbsent(s.id, s)
        }

        var added = false
        synchronized(indexLock) {
            for ((songMd5, cached) in byMd5) {
                val directId = cached.songId
                if (directId != null && directId !in resolvedIndex) {
                    val song = songMap[directId]
                    if (song != null) {
                        val shown = SongVersions.shownOf(song)
                        resolvedIndex[song.id] = MoodCollectionEntry(
                            songId = song.id,
                            theme = cached.theme,
                            title = shown.title,
                            artistText = shown.artistText,
                            thumbnail = shown.thumbnail ?: song.thumbnail,
                            durationSec = song.durationSec,
                            keyword = cached.keyword,
                            source = "AI 분석",
                            updatedAt = cached.savedAt,
                        )
                        added = true
                    } else if (!cached.title.isNullOrBlank()) {
                        resolvedIndex[directId] = MoodCollectionEntry(
                            songId = directId,
                            theme = cached.theme,
                            title = cached.title,
                            artistText = cached.artistText,
                            thumbnail = cached.thumbnail,
                            durationSec = cached.durationSec,
                            keyword = cached.keyword,
                            source = "AI 분석",
                            updatedAt = cached.savedAt,
                        )
                        added = true
                    }
                    continue
                }
                val matched = songMap.values.firstOrNull { md5(it.id) == songMd5 }
                if (matched != null && matched.id !in resolvedIndex) {
                    val shown = SongVersions.shownOf(matched)
                    resolvedIndex[matched.id] = MoodCollectionEntry(
                        songId = matched.id,
                        theme = cached.theme,
                        title = shown.title,
                        artistText = shown.artistText,
                        thumbnail = shown.thumbnail ?: matched.thumbnail,
                        durationSec = matched.durationSec,
                        keyword = cached.keyword,
                        source = "AI 분석",
                        updatedAt = cached.savedAt,
                    )
                    added = true
                }
            }
            if (added) {
                writeIndexLocked(appCtx)
            }
            legacySynced = true
        }
        if (added) {
            _moodCollectionsVersion.value = _moodCollectionsVersion.value + 1
        }
    }

    private fun isAsciiWordKeyword(word: String): Boolean {
        for (i in word.indices) {
            if (word[i].code > 127) return false
        }
        return word.any { it in 'a'..'z' || it in 'A'..'Z' }
    }

    private fun isAsciiLetterAt(text: String, idx: Int): Boolean {
        if (idx < 0 || idx >= text.length) return false
        val ch = text[idx]
        return ch in 'a'..'z' || ch in 'A'..'Z'
    }

    private fun containsKeyword(haystack: String, needle: String): Boolean {
        if (haystack.isEmpty() || needle.isEmpty()) return false
        if (!isAsciiWordKeyword(needle)) return needle in haystack
        var idx = 0
        while (true) {
            val found = haystack.indexOf(needle, idx)
            if (found < 0) return false
            val end = found + needle.length
            if (!isAsciiLetterAt(haystack, found - 1) && !isAsciiLetterAt(haystack, end)) {
                return true
            }
            idx = found + 1
        }
    }

    private fun countKeywordOccurrences(haystack: String, needle: String): Int {
        if (haystack.isEmpty() || needle.isEmpty()) return 0
        val asciiWord = isAsciiWordKeyword(needle)
        var count = 0
        var idx = 0
        while (count < 6) {
            val found = haystack.indexOf(needle, idx)
            if (found < 0) break
            val end = found + needle.length
            if (!asciiWord || (!isAsciiLetterAt(haystack, found - 1) && !isAsciiLetterAt(haystack, end))) {
                count++
                idx = end
            } else {
                idx = found + 1
            }
        }
        return count
    }

    /** 한국어 짧은 형태소 오탐 방지(예: '비밀'→'비', '이별'→'별', '눈물'→'눈') */
    private val KOREAN_FALSE_POSITIVES: Map<String, List<String>> = mapOf(
        "비" to listOf("비밀", "비교", "준비", "신비", "소비", "경비", "낭비", "비율", "비슷", "비웃", "비명", "비행", "비추", "비춰", "비켜"),
        "눈" to listOf("눈물", "눈빛", "눈동자", "눈감", "눈을 감", "눈을 떠", "눈앞", "눈치", "눈길", "눈시울", "두 눈"),
        "별" to listOf("이별", "특별", "구별", "작별", "별거", "별로", "별일"),
        "봄" to listOf("돌아봄", "바라봄", "올려봄", "내려봄"),
    )

    private fun countSafeOccurrences(haystack: String, needle: String, maxCount: Int): Int {
        if (haystack.isEmpty() || needle.isEmpty()) return 0
        val asciiWord = isAsciiWordKeyword(needle)
        val fpList = KOREAN_FALSE_POSITIVES[needle]
        var count = 0
        var idx = 0
        while (count < maxCount) {
            val found = haystack.indexOf(needle, idx)
            if (found < 0) break
            val end = found + needle.length
            val boundaryOk = !asciiWord || (!isAsciiLetterAt(haystack, found - 1) && !isAsciiLetterAt(haystack, end))
            val notFalsePositive = fpList == null || fpList.none { fp ->
                val startCheck = (found - fp.length).coerceAtLeast(0)
                val endCheck = (end + fp.length).coerceAtMost(haystack.length)
                val window = haystack.substring(startCheck, endCheck)
                val fpIdx = window.indexOf(fp)
                fpIdx >= 0 && (startCheck + fpIdx) <= found && (startCheck + fpIdx + fp.length) >= end
            }
            if (boundaryOk && notFalsePositive) {
                count++
                idx = end
            } else {
                idx = found + 1
            }
        }
        return count
    }

    /**
     * 직설적 자연/사물 키워드가 없는 가사 곡을 위한 2단계 감성·에너지 시맨틱 분류기.
     * 가사가 있는 곡이라면 곡의 정서(따스함·그리움·에너지·몽환·청량·레트로·고독·찬란함)에 꼭 맞는 테마를 선택한다.
     */
    private fun inferSemanticMoodFallback(
        titleBlock: String,
        aiBlock: String,
        lyricsBlock: String,
    ): MoodMatchResult? {
        val allText = "$titleBlock $aiBlock $lyricsBlock"
        if (allText.trim().length < 18) return null

        data class SentimentBucket(
            val theme: MoodEffectTheme,
            val label: String,
            val cues: List<String>,
        )

        val buckets = listOf(
            SentimentBucket(
                MoodEffectTheme.FIRE_SPARKS,
                "강렬한 에너지",
                listOf("fight", "run", "faster", "wild", "power", "crazy", "boom", "burn", "loud", "higher", "미쳐", "달려", "터져", "뜨거워", "강렬", "멈추지", "질주", "소리쳐", "燃え", "走れ"),
            ),
            SentimentBucket(
                MoodEffectTheme.CITY_RAIN,
                "쓸쓸한 밤 감성",
                listOf("alone", "cry", "sorry", "hurt", "empty", "cold", "pain", "gone", "leave", "forget", "아파", "미안", "지워", "차가운", "혼자", "공허", "슬퍼", "울어", "切ない", "痛い"),
            ),
            SentimentBucket(
                MoodEffectTheme.CANDLELIGHT,
                "따스한 위로",
                listOf("warm", "hold", "stay", "home", "hug", "gentle", "soft", "safe", "beside", "always", "따뜻", "안아", "곁에", "위로", "포근", "지켜줄", "괜찮아", "머물러", "優しい", "そばに"),
            ),
            SentimentBucket(
                MoodEffectTheme.GOLDEN_HOUR,
                "설레는 빛",
                listOf("smile", "laugh", "happy", "bright", "shine", "beautiful", "today", "together", "hand", "웃어", "행복", "빛나", "아름다", "함께", "손을 잡", "눈부셔", "설레", "笑顔", "幸せ"),
            ),
            SentimentBucket(
                MoodEffectTheme.COSMIC_DUST,
                "몽환적 울림",
                listOf("forever", "eternal", "infinity", "fade", "echo", "silence", "slow", "deep", "wonder", "영원", "아득", "깊은", "고요", "울려", "스며", "시간을 멈", "永遠", "響く"),
            ),
            SentimentBucket(
                MoodEffectTheme.VINYL_LOUNGE,
                "아날로그 여운",
                listOf("memory", "yesterday", "old", "time", "story", "letter", "song", "melody", "guitar", "기억", "어제", "시간", "편지", "노래", "멜로디", "계절", "그때", "記憶", "季節"),
            ),
            SentimentBucket(
                MoodEffectTheme.PAPER_PLANE,
                "자유로운 비행",
                listOf("free", "fly", "road", "way", "tomorrow", "new", "world", "far", "step", "자유", "내일", "세상", "멀리", "발걸음", "길 위", "새로운", "향해", "明日", "世界"),
            ),
            SentimentBucket(
                MoodEffectTheme.PASTEL_CLOUDS,
                "포근한 설렘",
                listOf("sweet", "cute", "pink", "candy", "sugar", "heart", "crush", "kiss", "달콤", "두근", "부드러", "향기", "좋아해", "설레는", "甘い", "ときめき"),
            ),
            SentimentBucket(
                MoodEffectTheme.MIDNIGHT_OCEAN,
                "깊은 밤의 여운",
                listOf("night", "midnight", "dark", "shadow", "secret", "breathe", "sleep", "quiet", "밤", "새벽", "어둠", "그림자", "숨결", "고요한", "잠들", "夜", "静か"),
            ),
            SentimentBucket(
                MoodEffectTheme.CRYSTAL_PRISM,
                "투명한 울림",
                listOf("clear", "pure", "glass", "mirror", "light", "voice", "true", "miracle", "투명", "거울", "목소리", "기적", "순수", "반짝", "奇跡", "光"),
            ),
        )

        var bestBucket: SentimentBucket? = null
        var bestHits = 0
        for (b in buckets) {
            var hits = 0
            for (cue in b.cues) {
                val c = countSafeOccurrences(allText, cue, 4)
                if (c > 0) hits += c
            }
            if (hits > bestHits) {
                bestHits = hits
                bestBucket = b
            }
        }
        val chosen = bestBucket?.takeIf { bestHits >= 2 } ?: run {
            // 최소 단서조차 적은 짧은 가사라도 결정론적·부드러운 감성 테마 매핑
            val fallbackPool = arrayOf(
                MoodEffectTheme.CRYSTAL_PRISM,
                MoodEffectTheme.GOLDEN_HOUR,
                MoodEffectTheme.COSMIC_DUST,
                MoodEffectTheme.CANDLELIGHT,
                MoodEffectTheme.SUN_GLINT,
                MoodEffectTheme.PASTEL_CLOUDS,
            )
            val idx = ((titleBlock.hashCode() and 0x7FFFFFFF) % fallbackPool.size)
            return MoodMatchResult(
                theme = fallbackPool[idx],
                keyword = fallbackPool[idx].label,
                source = "감성 분위기 추론",
            )
        }
        return MoodMatchResult(
            theme = chosen.theme,
            keyword = chosen.label,
            source = "가사 감성 분석",
        )
    }

    fun matchByKeywords(
        context: Context,
        song: Song,
        lyricsLines: List<LyricLine>,
        translatedTitle: String? = null,
        translatedLyrics: List<String>? = null,
    ): MoodMatchResult? {
        val rawTitle = song.title.lowercase()
        val transTitle = translatedTitle.orEmpty().lowercase()
        val cachedAi = runCatching { AiSongAnalyzer.getCached(context, song.id, lyricsLines) }.getOrNull()
        val aiKeywordsBlock = buildString {
            cachedAi?.moodKeywords?.forEach { append(' ').append(it) }
            cachedAi?.oneLineSummary?.let { append(' ').append(it) }
            cachedAi?.narrativeFrame?.setting?.let { append(' ').append(it) }
        }.lowercase()

        val rawLines = cleanLyricTexts(lyricsLines).take(140)
        val allLyricLines = (rawLines + translatedLyrics.orEmpty().take(140)).map { it.lowercase() }
        val lyricsBlock = allLyricLines.joinToString("\n")

        if (rawTitle.isBlank() && transTitle.isBlank() && aiKeywordsBlock.isBlank() && lyricsBlock.isBlank()) return null

        // 후렴구(2회 이상 반복되는 가사 줄) + 도입/엔딩 핵심 줄 추출
        val lineFreq = HashMap<String, Int>()
        for (line in allLyricLines) {
            val norm = line.trim()
            if (norm.length >= 6) lineFreq[norm] = (lineFreq[norm] ?: 0) + 1
        }
        val chorusBlock = lineFreq.entries
            .filter { it.value >= 2 }
            .joinToString("\n") { it.key }
        val framingBlock = if (allLyricLines.size >= 8) {
            (allLyricLines.take(4) + allLyricLines.takeLast(4)).joinToString("\n")
        } else ""

        var bestTheme: MoodEffectTheme? = null
        var bestScore = 0f
        var bestKeyword = ""
        var bestFromAi = false

        for (rule in KEYWORD_RULES) {
            var score = 0f
            var matchedKw = ""
            var hitInAi = false

            for (w in rule.strongWords) {
                val wl = w.lowercase()
                if (countSafeOccurrences(rawTitle, wl, 1) > 0) {
                    score += 10f
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (transTitle.isNotEmpty() && countSafeOccurrences(transTitle, wl, 1) > 0) {
                    score += 9f
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (aiKeywordsBlock.isNotEmpty() && countSafeOccurrences(aiKeywordsBlock, wl, 1) > 0) {
                    score += 8f
                    hitInAi = true
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (lyricsBlock.isNotEmpty()) {
                    val count = countSafeOccurrences(lyricsBlock, wl, 5)
                    if (count > 0) {
                        score += 4.2f * count
                        if (chorusBlock.isNotEmpty() && countSafeOccurrences(chorusBlock, wl, 2) > 0) {
                            score += 4.5f // 후렴구 핵심 이미지 가산
                        }
                        if (framingBlock.isNotEmpty() && countSafeOccurrences(framingBlock, wl, 1) > 0) {
                            score += 1.5f // 도입/엔딩 가산
                        }
                        if (matchedKw.isEmpty()) matchedKw = w.trim()
                    }
                }
            }
            for (w in rule.normalWords) {
                val wl = w.lowercase()
                if (countSafeOccurrences(rawTitle, wl, 1) > 0) {
                    score += 5f
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (transTitle.isNotEmpty() && countSafeOccurrences(transTitle, wl, 1) > 0) {
                    score += 4.5f
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (aiKeywordsBlock.isNotEmpty() && countSafeOccurrences(aiKeywordsBlock, wl, 1) > 0) {
                    score += 4.2f
                    hitInAi = true
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (lyricsBlock.isNotEmpty()) {
                    val count = countSafeOccurrences(lyricsBlock, wl, 5)
                    if (count > 0) {
                        score += 2.0f * count
                        if (chorusBlock.isNotEmpty() && countSafeOccurrences(chorusBlock, wl, 2) > 0) {
                            score += 2.2f
                        }
                        if (matchedKw.isEmpty()) matchedKw = w.trim()
                    }
                }
            }

            if (score >= 4.0f) {
                val adjustedScore = score + rule.specificityBonus * 0.85f
                if (adjustedScore > bestScore) {
                    bestScore = adjustedScore
                    bestTheme = rule.theme
                    bestKeyword = matchedKw.ifBlank { rule.theme.label }
                    bestFromAi = hitInAi
                }
            }
        }

        val chosen = bestTheme
        if (chosen != null) {
            val src = if (bestFromAi) "AI · 가사 키워드" else "가사 · 제목 키워드"
            return MoodMatchResult(
                theme = chosen,
                keyword = bestKeyword,
                source = src,
            )
        }
        // 가사가 있는 곡인데 직설적 자연 키워드가 없는 경우 2단계 감성 시맨틱 분류로 매칭
        if (rawLines.isNotEmpty()) {
            return inferSemanticMoodFallback("$rawTitle $transTitle", aiKeywordsBlock, lyricsBlock)
        }
        return null
    }

    internal fun sampleRepresentativeLyrics(
        cleaned: List<String>,
        maxLines: Int = 56,
        maxChars: Int = 1800,
    ): String {
        if (cleaned.isEmpty()) return ""
        val estimated = cleaned.sumOf { it.length + 5 }
        if (cleaned.size <= maxLines && estimated <= maxChars) {
            return buildString(estimated + 16) {
                cleaned.forEachIndexed { idx, line -> appendLine("${idx + 1}. $line") }
            }
        }
        val headCount = (maxLines * 0.40).toInt().coerceAtLeast(8)
        val tailCount = (maxLines * 0.25).toInt().coerceAtLeast(6)
        val midCount = (maxLines - headCount - tailCount).coerceAtLeast(6)
        val headRange = 0 until headCount.coerceAtMost(cleaned.size)
        val tailStart = (cleaned.size - tailCount).coerceAtLeast(headRange.last + 1)
        val tailRange = tailStart until cleaned.size
        val midSpan = (tailStart - (headRange.last + 1)).coerceAtLeast(0)
        val midStart = headRange.last + 1 + ((midSpan - midCount).coerceAtLeast(0) / 2)
        val midRange = midStart until (midStart + midCount).coerceAtMost(tailStart)

        fun appendBudget(sb: StringBuilder, range: IntRange, budget: Int) {
            var used = 0
            for (idx in range) {
                val entry = "${idx + 1}. ${cleaned[idx]}\n"
                if (used + entry.length > budget && used > 0) break
                sb.append(entry)
                used += entry.length
            }
        }
        return buildString(maxChars + 64) {
            appendBudget(this, headRange, (maxChars * 0.40).toInt())
            if (midRange.first <= midRange.last) {
                appendLine("...")
                appendBudget(this, midRange, (maxChars * 0.35).toInt())
            }
            if (tailRange.first <= tailRange.last) {
                appendLine("...")
                val tailBudget = (maxChars * 0.25).toInt()
                val picked = ArrayList<Int>(tailRange.count())
                var used = 0
                for (idx in tailRange.last downTo tailRange.first) {
                    val len = "${idx + 1}. ${cleaned[idx]}\n".length
                    if (used + len > tailBudget && picked.isNotEmpty()) break
                    picked.add(idx)
                    used += len
                }
                picked.reverse()
                for (idx in picked) {
                    appendLine("${idx + 1}. ${cleaned[idx]}")
                }
            }
        }
    }

    suspend fun classifyWithAiIfAvailable(
        context: Context,
        http: OkHttpClient,
        song: Song,
        lyricsLines: List<LyricLine>,
    ): MoodMatchResult? = withContext(Dispatchers.IO) {
        val config = AiTranslationConfigStore.getConfig(context)
        if (config.apiKey.isBlank()) return@withContext null

        getCachedAiMatch(context, song.id)?.let {
            recordResolvedMood(context, song, it)
            return@withContext it
        }

        val cleaned = cleanLyricTexts(lyricsLines)
        if (cleaned.isEmpty()) return@withContext null

        val key = cacheKey(song.id, config)
        if (inFlightLocks.size > 160) {
            inFlightLocks.entries.removeIf { !it.value.isLocked }
        }
        val mutex = inFlightLocks.computeIfAbsent(key) { Mutex() }
        mutex.withLock {
            getCachedAiMatch(context, song.id)?.let {
                recordResolvedMood(context, song, it)
                return@withLock it
            }

            val lyricSample = sampleRepresentativeLyrics(cleaned, maxLines = 56, maxChars = 1800)
            val localHint = runCatching { matchByKeywords(context, song, lyricsLines, null) }.getOrNull()

            val allowedKeys = MoodEffectTheme.entries.joinToString(", ") { "${it.name}(${it.label})" }
            val systemPrompt = """You are an art director classifying a song's dominant visual & emotional atmosphere from its title, artist, and lyrics into ONE visual theme key.
Prefer vivid, poetic, and specific themes over generic ones whenever the song's imagery or mood fits.
Allowed theme keys (choose exactly ONE key name before parentheses):
$allowedKeys

Return pure JSON only:
{"theme":"THEME_KEY","keyword":"가장 상징적인 한국어 키워드 1~2단어","reason":"짧은 한국어 이유 1문장"}"""

            val userPrompt = buildString {
                appendLine("Title: ${song.title}")
                if (song.artistText.isNotBlank()) appendLine("Artist: ${song.artistText}")
                if (localHint != null) {
                    appendLine("Keyword hint (override freely if overall imagery fits another theme better): ${localHint.theme.name}(${localHint.theme.label})")
                }
                appendLine("Lyrics:")
                append(lyricSample)
            }

            try {
                // Gemini 2.5/3.5 사고 모델 호환: thinkingBudget=0으로 즉시 응답 + 충분한 maxTokens 보장
                val tokenLimit = if (config.provider == AiProvider.GEMINI) 1024 else 256
                val raw = AiLyricsTranslator.generateText(
                    http = http,
                    config = config,
                    systemPrompt = systemPrompt,
                    userContent = userPrompt,
                    temperature = 0.25,
                    maxTokens = tokenLimit,
                    jsonOutput = true,
                    thinkingBudget = 0,
                    jsonObjectMode = true,
                )
                val obj = AiJsonUtils.parseJsonObjectRobust(raw) ?: return@withLock null
                val theme = MoodEffectTheme.fromKey(obj.optString("theme")) ?: return@withLock null
                val keyword = obj.optString("keyword", theme.label).trim().ifBlank { theme.label }
                val reason = obj.optString("reason", "").trim()
                val result = MoodMatchResult(
                    theme = theme,
                    keyword = keyword,
                    source = "AI 가사 분석",
                    reason = reason,
                )
                saveAiMatch(context, key, song, result)
                result
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }
}

/** 0-GC 결정론적 해시(0f..1f): x+y=const 대각 계단 패턴 없이 입자를 2D 전역에 자연스럽게 분산 */
internal fun moodHash01(seed: Int): Float {
    var x = seed xor 0x27d4eb2d
    x = (x xor (x ushr 15)) * 0x85ebca6b.toInt()
    x = (x xor (x ushr 13)) * 0xc2b2ae35.toInt()
    x = x xor (x ushr 16)
    return (x and 0x7FFFFFFF).toFloat() / 2147483647f
}

private fun createMoodParticles(): Array<MoodParticle> = Array(MOOD_PARTICLE_COUNT) { i ->
    // 3단계 피사계 심도 분포: 원경(30%), 중경(45%), 근경 히어로(25%)
    val tierRoll = moodHash01(i * 5381 + 97)
    val depth = when {
        tierRoll < 0.30f -> 0.28f + (tierRoll / 0.30f) * 0.20f
        tierRoll < 0.75f -> 0.50f + ((tierRoll - 0.30f) / 0.45f) * 0.28f
        else -> 0.80f + ((tierRoll - 0.75f) / 0.25f) * 0.24f
    }
    MoodParticle(
        x = moodHash01(i * 1973 + 17),
        y = moodHash01(i * 9277 + 313),
        vx = (moodHash01(i * 3571 + 79) - 0.5f) * 0.055f,
        vy = 0.72f + moodHash01(i * 6131 + 149) * 0.58f,
        size = 0.62f + moodHash01(i * 4219 + 211) * 1.02f,
        phase = moodHash01(i * 7919 + 53) * 6.2831853f,
        depth = depth,
        rotDeg = moodHash01(i * 2687 + 41) * 360f,
        rotSpeed = (moodHash01(i * 8111 + 173) - 0.5f) * 115f,
        colorSlot = (moodHash01(i * 1301 + 29) * 4f).toInt().coerceIn(0, 3),
        flutterPhase = moodHash01(i * 4999 + 19) * 6.2831853f,
        flutterRate = 1.6f + moodHash01(i * 6421 + 83) * 2.6f,
    )
}

internal class MoodAnimState {
    var presence: Float = 0f
    var timeSec: Float = 0f
    var currentTheme: MoodEffectTheme? = null
    var prevTheme: MoodEffectTheme? = null
    var currentAccentActive: Boolean = false
    var prevAccentActive: Boolean = false
    var transitionProgress: Float = 1f
}

/**
 * 재생 화면 배경 위로 60종 곡 분위기 이펙트(가사 없는 곡은 앱 강조 색상 이펙트)를 출력하고,
 * 베이스 모드 활성 시 흰색 다가오는 빛을 대체해 테마별 전용 3D 워프 이펙트를 그리는 컴포저블.
 */
@Composable
fun MoodEffectOverlayLayer(
    song: Song,
    lyricsLines: List<LyricLine>,
    isPlaying: Boolean,
    visible: Boolean,
    inkLight: Boolean,
    reduceMotion: Boolean,
    visibility: () -> Float,
    modifier: Modifier = Modifier,
    lyricsLoading: Boolean = false,
    accentColor: Color = Color(0xFFA78BFA),
    albumColors: List<Color> = emptyList(),
    coverCenterYFraction: Float = 0.35f,
    bassSpeedMultiplier: Float = 1.0f,
    bassWeightProvider: () -> Float = { 0f },
    bassBounceProvider: () -> Float = { 0f },
    kickImpulseProvider: () -> Float = { 0f },
    rmsProvider: () -> Float = { 0f },
    midHighProvider: () -> Float = { 0f },
    emotionTracker: EmotionIntensityTracker? = null,
) {
    val context = LocalContext.current
    val c = LocalContainer.current
    val pc = c.player
    val audioSyncOffsetMs by AudioSyncPresetStore.observeActiveOffsetMs(context).collectAsState()
    val audioSyncOffsetRef = androidx.compose.runtime.rememberUpdatedState(audioSyncOffsetMs)
    val enabled = CustomSettings.rememberMoodEffectEnabled()
    val intensityLevel = CustomSettings.rememberMoodEffectIntensity()
    val overrideName = CustomSettings.rememberMoodEffectOverride()

    if (!enabled || inkLight || reduceMotion) {
        LaunchedEffect(enabled, inkLight, reduceMotion) {
            CustomMoodEffects.activeVisualPresence = 0f
            if (!enabled) {
                CustomMoodEffects.clearActiveMood()
            }
        }
        return
    }

    val lyricsKey = lyricsLines.size
    var resolvedMatch by remember(song.id, overrideName) { mutableStateOf<MoodMatchResult?>(null) }
    var resolvedAccentMode by remember(song.id, overrideName) { mutableStateOf(false) }

    LaunchedEffect(song.id, lyricsKey, lyricsLoading, overrideName) {
        val manual = MoodEffectTheme.fromKey(overrideName)
        if (manual != null) {
            val res = MoodMatchResult(manual, manual.label, "직접 고정 선택")
            resolvedMatch = res
            resolvedAccentMode = false
            CustomMoodEffects.setNoLyricsAccentMode(false)
            CustomMoodEffects.updateActiveMood(res)
            CustomMoodEffects.markResolved(song.id, overrideName)
            return@LaunchedEffect
        }

        if (CustomMoodEffects.hasActualLyrics(lyricsLines)) {
            resolvedAccentMode = false
            CustomMoodEffects.setNoLyricsAccentMode(false)
            val targetLang = c.settings.current.lyrics.translateTo
            val quick = withContext(Dispatchers.IO) {
                val transTitle = runCatching { CustomTitleTranslator.getBestCached(context, song, targetLang) }.getOrNull()
                val match = CustomMoodEffects.getCachedAiMatch(context, song.id)
                    ?: CustomMoodEffects.matchByKeywords(context, song, lyricsLines, transTitle)
                if (match != null) {
                    CustomMoodEffects.recordResolvedMood(context, song, match)
                }
                match
            }
            if (quick != null) {
                resolvedMatch = quick
                CustomMoodEffects.updateActiveMood(quick)
            }

            val ai = CustomMoodEffects.classifyWithAiIfAvailable(context, c.http, song, lyricsLines)
            if (ai != null) {
                resolvedMatch = ai
                withContext(Dispatchers.IO) {
                    CustomMoodEffects.recordResolvedMood(context, song, ai)
                }
                CustomMoodEffects.updateActiveMood(ai)
            } else if (quick == null) {
                resolvedMatch = null
                CustomMoodEffects.updateActiveMood(null)
            }
            CustomMoodEffects.markResolved(song.id, overrideName)
        } else if (!lyricsLoading) {
            // 가사 조회 완료 후 가사가 없는 곡(연주곡 등)은 제목 키워드 추측 없이 강조 색상 이펙트 적용
            resolvedMatch = null
            resolvedAccentMode = true
            CustomMoodEffects.updateActiveMood(null)
            CustomMoodEffects.setNoLyricsAccentMode(true)
            CustomMoodEffects.markResolved(song.id, overrideName)
        } else {
            // 가사 로딩 중에는 잘못된 제목 키워드가 깜빡이지 않도록 잠시 대기
            resolvedMatch = null
            resolvedAccentMode = false
        }
    }

    val activeTheme = resolvedMatch?.theme
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var lifecycleStarted by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            lifecycleStarted = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            CustomMoodEffects.activeVisualPresence = 0f
        }
    }

    val particles = remember { createMoodParticles() }
    val warpParticles = remember {
        Array(MOOD_WARP_COUNT) { i ->
            val a = ((i * 2.3999632f) % (2.0 * PI).toFloat())
            val spread = 0.34f + ((i * 0.75487766f) % 1f) * 1.22f
            val z0 = 0.08f + ((i.toFloat() / MOOD_WARP_COUNT) * 0.90f)
            MoodWarpParticle(
                angle = a,
                radialSpread = spread,
                z = z0,
                prevZ = z0,
                sizeScale = 0.62f + (i % 5) * 0.22f,
                rotDeg = (i * 41f) % 360f,
                rotSpeed = ((i % 7) - 3) * 32f,
                brightness = 0.56f + (i % 4) * 0.12f,
                colorSlot = i % 4,
            )
        }
    }
    val renderCache = remember { MoodRenderCache() }
    val frameTick = remember { mutableLongStateOf(0L) }
    val anim = remember { MoodAnimState() }
    var canvasMounted by remember { mutableStateOf(false) }

    LaunchedEffect(activeTheme, resolvedAccentMode) {
        if (activeTheme != anim.currentTheme || resolvedAccentMode != anim.currentAccentActive) {
            val hadPrevious = anim.currentTheme != null || anim.currentAccentActive
            anim.prevTheme = anim.currentTheme
            anim.prevAccentActive = anim.currentAccentActive
            anim.currentTheme = activeTheme
            anim.currentAccentActive = resolvedAccentMode
            anim.transitionProgress = if (!hadPrevious) 1f else 0f
        }
    }

    val overlayPaused by CustomMoodEffects.overlayPausedFlow.collectAsState()
    val hasEffect = activeTheme != null || resolvedAccentMode || anim.currentTheme != null || anim.prevTheme != null || anim.currentAccentActive || anim.prevAccentActive
    val activeAnim = visible && lifecycleStarted && !overlayPaused && (isPlaying || canvasMounted) && hasEffect
    val view = LocalView.current
    DisposableEffect(activeAnim && isPlaying, view) {
        if (activeAnim && isPlaying && Build.VERSION.SDK_INT >= 35) {
            FrameRate120Gate.acquire(view)
            onDispose { FrameRate120Gate.release(view) }
        } else {
            onDispose { }
        }
    }

    LaunchedEffect(activeAnim, isPlaying, activeTheme, resolvedAccentMode, bassSpeedMultiplier) {
        if (!activeAnim) {
            CustomMoodEffects.activeVisualPresence = 0f
            anim.presence = 0f
            canvasMounted = false
            return@LaunchedEffect
        }
        if (!canvasMounted) canvasMounted = true
        var lastNanos = -1L
        var smoothDt = 1f / 60f
        var firstFrame = true
        while (true) {
            var keepRunning = true
            withFrameNanos { nowNanos ->
                val rawDt = if (lastNanos < 0L) (1f / 60f) else ((nowNanos - lastNanos) / 1_000_000_000f).coerceIn(0.002f, 0.035f)
                lastNanos = nowNanos
                smoothDt = if (firstFrame) rawDt else (smoothDt * 0.72f + rawDt * 0.28f)
                firstFrame = false
                val dt = smoothDt.coerceIn(0.002f, 0.035f)

                val wantOn = isPlaying && (anim.currentTheme != null || anim.currentAccentActive) && visible
                anim.presence = if (wantOn) {
                    (anim.presence + dt / 0.65f).coerceAtMost(1f)
                } else {
                    (anim.presence - dt / 0.85f).coerceAtLeast(0f)
                }

                if (anim.transitionProgress < 1f) {
                    anim.transitionProgress = (anim.transitionProgress + dt / 1.10f).coerceAtMost(1f)
                    if (anim.transitionProgress >= 1f) {
                        anim.prevTheme = null
                        anim.prevAccentActive = false
                    }
                }

                val pEase = anim.presence * anim.presence * (3f - 2f * anim.presence)
                CustomMoodEffects.activeVisualPresence = if (anim.currentTheme != null || anim.currentAccentActive) pEase else 0f

                if (anim.presence <= 0.002f && !wantOn) {
                    CustomMoodEffects.activeVisualPresence = 0f
                    canvasMounted = false
                    keepRunning = false
                } else {
                    val syncedPosMs = AudioSyncPresetStore.applySyncedPosition(pc.position, audioSyncOffsetRef.value)
                    val fallbackEnergy = (rmsProvider().coerceIn(0f, 1f) * 0.60f + midHighProvider().coerceIn(0f, 1f) * 0.40f).coerceIn(0f, 1f)
                    emotionTracker?.stepAtFrame(nowNanos, syncedPosMs, dt, fallbackEnergy)
                    val eSpeed = emotionTracker?.speedMultiplier() ?: 1f

                    anim.timeSec += dt * eSpeed
                    val activeT = anim.currentTheme ?: anim.prevTheme
                    stepMoodParticles(particles, dt * eSpeed, activeT)
                    val bw = bassWeightProvider()
                    if (bw > 0.005f) {
                        stepMoodWarpParticles(warpParticles, dt, bassBounceProvider(), bassSpeedMultiplier * eSpeed, activeT)
                    }
                    frameTick.longValue++
                }
            }
            if (!keepRunning) break
        }
    }

    if (!canvasMounted && !activeAnim) return

    val intensityMul = when (intensityLevel) {
        0 -> 0.50f
        2 -> 1.18f
        else -> 0.86f
    }
    val glassOptics = CustomLiquidGlass.visualizerOpticsStrength()
    val crystalBoost = CustomLiquidGlass.crystalVisualizerStrength()
    val prismTokens = LocalPrismDesignTokens.current

    Canvas(modifier.fillMaxSize()) {
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick.longValue
        val eGlow = emotionTracker?.glowLuminanceMultiplier() ?: 1f
        val eDensity = emotionTracker?.densityMultiplier() ?: 1f
        val eAmp = emotionTracker?.auraAmplitudeMultiplier() ?: 1f
        val pEase = anim.presence * anim.presence * (3f - 2f * anim.presence)
        val vis = (visibility().coerceIn(0f, 1f) * pEase * intensityMul * eGlow * prismTokens.moodParticleAlphaMultiplier).coerceIn(0f, 1.50f)
        if (vis <= 0.006f) return@Canvas

        renderCache.setSurfaceBlendMode(light = false, prismSynthScreen = prismTokens.moodParticleScreenBlend)

        val t = anim.timeSec
        val pT = anim.transitionProgress.coerceIn(0f, 1f)
        val oldT = anim.prevTheme
        val newT = anim.currentTheme
        val prevAcc = anim.prevAccentActive
        val currAcc = anim.currentAccentActive

        val bw = bassWeightProvider().coerceIn(0f, 1f)
        val bb = bassBounceProvider().coerceIn(0f, 1.5f)
        val ki = kickImpulseProvider().coerceIn(0f, 1.2f)
        val rms = (rmsProvider().coerceIn(0f, 1f) * eAmp).coerceIn(0f, 1f)
        val mh = (midHighProvider().coerceIn(0f, 1f) * eAmp).coerceIn(0f, 1f)
        val ox = size.width * 0.5f
        val oy = size.height * coverCenterYFraction

        // 베이스 모드(또는 클라이맥스 융합)에서는 일반 파티클을 살짝 낮추고 테마 전용 3D 원근 워프가 주인공이 되도록 균형 조절
        val ambientFactor = if (bw > 0.1f) (1f - bw * 0.42f).coerceIn(0.45f, 1f) else 1f
        val baseAmbientMax = if (bw > 0.15f) {
            (34 + ((1f - bw) * 18f).toInt()).coerceIn(34, MOOD_PARTICLE_COUNT)
        } else {
            MOOD_PARTICLE_COUNT
        }
        renderCache.maxAmbientParticles = (baseAmbientMax * eDensity).toInt().coerceIn(22, MOOD_PARTICLE_COUNT)

        if (pT < 0.99f && (oldT != null || prevAcc)) {
            val ov = vis * (1f - pT)
            if (oldT != null) {
                drawMoodAmbientTheme(oldT, particles, renderCache, t, ov * ambientFactor, bb, rms, mh, accentColor, glassOptics, crystalBoost)
                if (bw > 0.01f) {
                    drawMoodBassWarpTheme(oldT, warpParticles, renderCache, t, ov, bw, bb, ki, bassSpeedMultiplier, ox, oy, accentColor)
                }
            } else {
                val cA = accentColor
                val cB = albumColors.getOrNull(1) ?: lerp(accentColor, Color.White, 0.25f)
                val cC = albumColors.getOrNull(2) ?: lerp(accentColor, Color.White, 0.12f)
                drawAccentAmbientEffect(particles, renderCache, t, ov * ambientFactor, bb, rms, mh, cA, cB, cC)
                if (bw > 0.01f) {
                    drawAccentBassWarpEffect(warpParticles, renderCache, t, ov, bw, bb, ki, bassSpeedMultiplier, ox, oy, cA, cB, cC)
                }
            }
        }
        if (newT != null) {
            val nv = vis * pT
            drawMoodAmbientTheme(newT, particles, renderCache, t, nv * ambientFactor, bb, rms, mh, accentColor, glassOptics, crystalBoost)
            if (bw > 0.01f) {
                drawMoodBassWarpTheme(newT, warpParticles, renderCache, t, nv, bw, bb, ki, bassSpeedMultiplier, ox, oy, accentColor)
            }
        } else if (currAcc) {
            val nv = vis * pT
            val cA = accentColor
            val cB = albumColors.getOrNull(1) ?: lerp(accentColor, Color.White, 0.25f)
            val cC = albumColors.getOrNull(2) ?: lerp(accentColor, Color.White, 0.12f)
            drawAccentAmbientEffect(particles, renderCache, t, nv * ambientFactor, bb, rms, mh, cA, cB, cC)
            if (bw > 0.01f) {
                drawAccentBassWarpEffect(warpParticles, renderCache, t, nv, bw, bb, ki, bassSpeedMultiplier, ox, oy, cA, cB, cC)
            }
        }
    }
}

/**
 * 홈·플레이리스트·보관함 등 앱 전역 배경에서 공유하는 단일 분위기 이펙트 시뮬레이션 상태.
 */
class GlobalAppMoodState {
    internal val particles: Array<MoodParticle> = createMoodParticles()
    internal val anim = MoodAnimState()
    val frameTick = mutableLongStateOf(0L)
    var mounted by mutableStateOf(false)
    var currentSongThumbnail by mutableStateOf<String?>(null)
}

val LocalGlobalAppMoodState = compositionLocalOf<GlobalAppMoodState?> { null }

/**
 * MainActivity 루트에서 한 번만 실행되어 현재 재생 곡의 분위기를 해석하고,
 * 재생 화면이 앱을 가리지 않는 동안 [GlobalAppMoodState]의 파티클을 단일 루프로 진행시킵니다.
 */
@Composable
fun GlobalAppMoodDriver(
    state: GlobalAppMoodState,
    playerOpen: Boolean,
    hiddenByPlayer: () -> Boolean,
) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val settings = LocalAppSettings.current
    val enabled = CustomSettings.rememberMoodEffectEnabled()
    val globalEnabled = CustomSettings.rememberMoodEffectGlobal()
    val overrideName = CustomSettings.rememberMoodEffectOverride()
    val song by c.player.currentSong.collectAsState()
    val isPlaying by c.player.isPlaying.collectAsState()
    val activeMood by CustomMoodEffects.activeMoodFlow.collectAsState()
    val noLyricsAccent by CustomMoodEffects.noLyricsAccentFlow.collectAsState()

    state.currentSongThumbnail = song?.thumbnail

    val playerUsesWhite = settings.player.background == com.prism.music.data.prefs.PlayerBackground.WHITE
    LaunchedEffect(song?.id, enabled, overrideName, playerOpen, playerUsesWhite) {
        val curSong = song
        if (!enabled || curSong == null) {
            CustomMoodEffects.clearActiveMood()
            return@LaunchedEffect
        }
        val manual = MoodEffectTheme.fromKey(overrideName)
        if (manual != null) {
            val res = MoodMatchResult(manual, manual.label, "직접 고정 선택")
            CustomMoodEffects.setNoLyricsAccentMode(false)
            CustomMoodEffects.updateActiveMood(res)
            CustomMoodEffects.markResolved(curSong.id, overrideName)
            return@LaunchedEffect
        }
        if (playerOpen && !playerUsesWhite) {
            return@LaunchedEffect
        }
        if (CustomMoodEffects.resolvedSongId == curSong.id && CustomMoodEffects.resolvedOverride == overrideName) {
            return@LaunchedEffect
        }

        val cachedInstant = withContext(Dispatchers.IO) {
            CustomMoodEffects.getCachedAiMatch(context, curSong.id)
        }
        if (cachedInstant != null) {
            CustomMoodEffects.setNoLyricsAccentMode(false)
            CustomMoodEffects.updateActiveMood(cachedInstant)
        }

        kotlinx.coroutines.delay(150)

        if (curSong.isEpisode || curSong.isLive) {
            CustomMoodEffects.updateActiveMood(null)
            CustomMoodEffects.setNoLyricsAccentMode(true)
            CustomMoodEffects.markResolved(curSong.id, overrideName)
            return@LaunchedEffect
        }

        val lyrics = withContext(Dispatchers.IO) {
            runCatching { c.lyrics.savedOnly(curSong) ?: c.lyrics.auto(curSong) }.getOrNull()
        }
        val lines = lyrics?.lines.orEmpty()
        if (CustomMoodEffects.hasActualLyrics(lines)) {
            CustomMoodEffects.setNoLyricsAccentMode(false)
            val targetLang = c.settings.current.lyrics.translateTo
            val quick = withContext(Dispatchers.IO) {
                val transTitle = runCatching { CustomTitleTranslator.getBestCached(context, curSong, targetLang) }.getOrNull()
                val match = CustomMoodEffects.getCachedAiMatch(context, curSong.id)
                    ?: CustomMoodEffects.matchByKeywords(context, curSong, lines, transTitle)
                if (match != null) {
                    CustomMoodEffects.recordResolvedMood(context, curSong, match)
                }
                match
            }
            if (quick != null) {
                CustomMoodEffects.updateActiveMood(quick)
            }
            val ai = CustomMoodEffects.classifyWithAiIfAvailable(context, c.http, curSong, lines)
            if (ai != null) {
                withContext(Dispatchers.IO) {
                    CustomMoodEffects.recordResolvedMood(context, curSong, ai)
                }
                CustomMoodEffects.updateActiveMood(ai)
            } else if (quick == null) {
                CustomMoodEffects.updateActiveMood(null)
            }
            CustomMoodEffects.markResolved(curSong.id, overrideName)
        } else {
            CustomMoodEffects.updateActiveMood(null)
            CustomMoodEffects.setNoLyricsAccentMode(true)
            CustomMoodEffects.markResolved(curSong.id, overrideName)
        }
    }

    val activeTheme = activeMood?.theme
    LaunchedEffect(activeTheme, noLyricsAccent) {
        if (activeTheme != state.anim.currentTheme || noLyricsAccent != state.anim.currentAccentActive) {
            val hadPrevious = state.anim.currentTheme != null || state.anim.currentAccentActive
            state.anim.prevTheme = state.anim.currentTheme
            state.anim.prevAccentActive = state.anim.currentAccentActive
            state.anim.currentTheme = activeTheme
            state.anim.currentAccentActive = noLyricsAccent
            state.anim.transitionProgress = if (!hadPrevious) 1f else 0f
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var lifecycleStarted by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            lifecycleStarted = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val perfPaused = settings.reduceMotion || settings.performancePauses(PerformancePart.VISUALIZER)
    val hidden = hiddenByPlayer()
    val hasEffect = activeTheme != null ||
        noLyricsAccent ||
        state.anim.currentTheme != null ||
        state.anim.prevTheme != null ||
        state.anim.currentAccentActive ||
        state.anim.prevAccentActive

    val overlayPaused by CustomMoodEffects.overlayPausedFlow.collectAsState()
    val offHard = !enabled || !globalEnabled || perfPaused || song == null
    val activeAnim = !offHard && !hidden && !overlayPaused && lifecycleStarted && (isPlaying || state.mounted) && hasEffect

    LaunchedEffect(offHard, hidden, overlayPaused, lifecycleStarted, activeAnim, isPlaying, activeTheme, noLyricsAccent) {
        if (offHard) {
            state.anim.presence = 0f
            state.mounted = false
            return@LaunchedEffect
        }
        if (hidden || overlayPaused || !lifecycleStarted || !activeAnim) {
            return@LaunchedEffect
        }
        if (!state.mounted) state.mounted = true
        var lastNanos = -1L
        var smoothDt = 1f / 60f
        var firstFrame = true
        while (true) {
            var keepRunning = true
            withFrameNanos { nowNanos ->
                val rawDt = if (lastNanos < 0L) (1f / 60f) else ((nowNanos - lastNanos) / 1_000_000_000f).coerceIn(0.002f, 0.035f)
                lastNanos = nowNanos
                smoothDt = if (firstFrame) rawDt else (smoothDt * 0.72f + rawDt * 0.28f)
                firstFrame = false
                val dt = smoothDt.coerceIn(0.002f, 0.035f)

                val wantOn = isPlaying && (state.anim.currentTheme != null || state.anim.currentAccentActive)
                state.anim.presence = if (wantOn) {
                    (state.anim.presence + dt / 0.65f).coerceAtMost(1f)
                } else {
                    (state.anim.presence - dt / 0.85f).coerceAtLeast(0f)
                }

                if (state.anim.transitionProgress < 1f) {
                    state.anim.transitionProgress = (state.anim.transitionProgress + dt / 1.10f).coerceAtMost(1f)
                    if (state.anim.transitionProgress >= 1f) {
                        state.anim.prevTheme = null
                        state.anim.prevAccentActive = false
                    }
                }

                if (state.anim.presence <= 0.002f && !wantOn) {
                    state.mounted = false
                    keepRunning = false
                } else {
                    state.anim.timeSec += dt
                    val activeT = state.anim.currentTheme ?: state.anim.prevTheme
                    stepMoodParticles(state.particles, dt, activeT)
                    state.frameTick.longValue++
                }
            }
            if (!keepRunning) break
        }
    }
}

/**
 * 홈·플레이리스트·보관함·아티스트 등 일반 화면 배경 레이어 위에 곡 분위기 이펙트를 부드럽게 그립니다.
 */
@Composable
fun GlobalAppMoodBackdrop(
    modifier: Modifier = Modifier,
    darkSurface: Boolean = LocalIsDark.current,
) {
    val state = LocalGlobalAppMoodState.current ?: return
    if (!state.mounted) return
    val settings = LocalAppSettings.current
    if (!CustomSettings.rememberMoodEffectEnabled() ||
        !CustomSettings.rememberMoodEffectGlobal() ||
        settings.reduceMotion ||
        settings.performancePauses(PerformancePart.VISUALIZER)
    ) {
        return
    }

    val intensityLevel = CustomSettings.rememberMoodEffectIntensity()
    val intensityMul = when (intensityLevel) {
        0 -> 0.52f
        2 -> 1.15f
        else -> 0.82f
    }
    val surfaceScale = if (darkSurface) 1.0f else 0.90f
    val glassOptics = CustomLiquidGlass.visualizerOpticsStrength()
    val crystalBoost = CustomLiquidGlass.crystalVisualizerStrength()
    val prismTokens = LocalPrismDesignTokens.current

    val palette = rememberArtPalette(state.currentSongThumbnail)
    val scheme = MaterialTheme.colorScheme
    val accentRaw = palette?.accent(darkSurface) ?: scheme.primary
    val accentA = if (darkSurface) onDark(accentRaw) else accentRaw
    val accentB = palette?.vibrant?.let { if (darkSurface) onDark(it) else it } ?: scheme.secondary
    val accentC = palette?.dominant?.let { if (darkSurface) onDark(it) else it } ?: scheme.tertiary
    val renderCache = remember { MoodRenderCache() }

    Canvas(modifier.fillMaxSize()) {
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        val p = state.anim.presence.coerceIn(0f, 1f)
        val pEase = p * p * (3f - 2f * p)
        val vis = (pEase * intensityMul * surfaceScale * prismTokens.moodParticleAlphaMultiplier).coerceIn(0f, 1.18f)
        if (vis <= 0.006f) return@Canvas

        renderCache.setSurfaceBlendMode(
            light = !darkSurface && !prismTokens.isPrismSynth,
            prismSynthScreen = prismTokens.moodParticleScreenBlend,
        )
        renderCache.maxAmbientParticles = 38

        val t = state.anim.timeSec
        val pT = state.anim.transitionProgress.coerceIn(0f, 1f)
        val oldT = state.anim.prevTheme
        val newT = state.anim.currentTheme
        val prevAcc = state.anim.prevAccentActive
        val currAcc = state.anim.currentAccentActive

        if (pT < 0.99f && (oldT != null || prevAcc)) {
            val ov = vis * (1f - pT)
            if (oldT != null) {
                drawMoodAmbientTheme(oldT, state.particles, renderCache, t, ov, 0f, 0.14f, 0.10f, accentA, glassOptics, crystalBoost)
            } else {
                drawAccentAmbientEffect(state.particles, renderCache, t, ov, 0f, 0.14f, 0.10f, accentA, accentB, accentC)
            }
        }
        if (newT != null) {
            val nv = vis * pT
            drawMoodAmbientTheme(newT, state.particles, renderCache, t, nv, 0f, 0.14f, 0.10f, accentA, glassOptics, crystalBoost)
        } else if (currAcc) {
            val nv = vis * pT
            drawAccentAmbientEffect(state.particles, renderCache, t, nv, 0f, 0.14f, 0.10f, accentA, accentB, accentC)
        }
    }
}

/**
 * AI 가사 해석·댓글·옵션 시트 등 화면을 덮는 모달이 열려 있는 동안
 * 뒤쪽의 분위기 이펙트 및 오디오 비주얼라이저 렌더링 루프를 자동 일시정지합니다.
 */
@Composable
fun PauseBackgroundEffectsWhileOpen() {
    DisposableEffect(Unit) {
        CustomMoodEffects.pushOverlayPause()
        onDispose { CustomMoodEffects.popOverlayPause() }
    }
}
