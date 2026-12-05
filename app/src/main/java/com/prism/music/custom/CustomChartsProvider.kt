package com.prism.music.custom

import com.prism.music.data.innertube.ChartCountry
import com.prism.music.data.innertube.ChartsPage
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.model.BrowseItem
import com.prism.music.data.model.PlaylistItem
import com.prism.music.data.model.Shelf
import com.prism.music.data.model.SongItem
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.Locale

/**
 * YouTube Music 공식 글로벌 차트(YouTube Music Global Charts) 국가별 Top 100 폴백 제공자.
 *
 * 한국 IP 등 비로그인 / 비프리미엄 환경에서 `FEmusic_charts`가 프리미엄 전용 안내 메시지를 반환해
 * 차트가 비어 보일 때, Google 공식 `PL4fGSI1pDJn...` 차트 재생목록을 직접 불러와
 * 국가 선택 + Top 100 인기곡 + Top 100 뮤직비디오 + 주간 Shorts 인기곡을 제공합니다.
 */
object CustomChartsProvider {

    private data class CountrySpec(
        val code: String,
        val koName: String,
        val enName: String,
        val topSongsId: String,
        val topVideosId: String? = null,
        val dailyVideosId: String? = null,
        val shortsId: String? = null,
        val liveId: String? = null,
    )

    // 공식 YouTube Music Global Charts 채널(UCrKZcyOJVWnJ60zM1XWllNw) 검증 완료 플레이리스트 ID
    private val SPECS = listOf(
        CountrySpec(
            code = "KR",
            koName = "대한민국",
            enName = "South Korea",
            topSongsId = "PL4fGSI1pDJn6jXS_Tv_N9B8Z0HTRVJE0m",
            topVideosId = "PL4fGSI1pDJn5S09aId3dUGp40ygUqmPGc",
            dailyVideosId = "PL4fGSI1pDJn6Q7vxp4-2ETPMtSuAPuZ8Y",
            shortsId = "PL4fGSI1pDJn4mJcF9T0qw-h-gUobHcNVU",
            liveId = "PL4fGSI1pDJn6MANUMcMrfYVsDupx00ya1",
        ),
        CountrySpec(
            code = "ZZ",
            koName = "글로벌",
            enName = "Global",
            topSongsId = "PL4fGSI1pDJn6puJdseH2Rt9sMvt9E2M4i",
            dailyVideosId = "PL4fGSI1pDJn6t3TXLGiiJdD-sZbrG3tG0",
            shortsId = "PL4fGSI1pDJn6H1adzIM6ez64e8bHXKNTj",
        ),
        CountrySpec(
            code = "US",
            koName = "미국",
            enName = "United States",
            topSongsId = "PL4fGSI1pDJn6O1LS0XSdF3RyO0Rq_LDeI",
            dailyVideosId = "PL4fGSI1pDJn61unMfmrUSz68RT8IFFnks",
            shortsId = "PL4fGSI1pDJn4lISEuwIR4tT5JVua7Gyi7",
            liveId = "PL4fGSI1pDJn4yCNzulPkUbxgr4pl0gmI-",
        ),
        CountrySpec(
            code = "JP",
            koName = "일본",
            enName = "Japan",
            topSongsId = "PL4fGSI1pDJn4-UIb6RKHdxam-oAUULIGB",
            topVideosId = "PL4fGSI1pDJn5FhDrWnRp2NLzJCoPliNgT",
            dailyVideosId = "PL4fGSI1pDJn5cKcVCiye7vSc7fpUkPVEi",
            shortsId = "PL4fGSI1pDJn5r5mDEEb63gTrvZVrbBOck",
            liveId = "PL4fGSI1pDJn7FFh10DX4TWm1KbtSkPVtf",
        ),
        CountrySpec(
            code = "GB",
            koName = "영국",
            enName = "United Kingdom",
            topSongsId = "PL4fGSI1pDJn6_f5P3MnzXg9l3GDfnSlXa",
            dailyVideosId = "PL4fGSI1pDJn6vTu7hGDifnY39hfhuNTgt",
            shortsId = "PL4fGSI1pDJn7fTyzpT2tTU8Eg96v93qLL",
            liveId = "PL4fGSI1pDJn6zd3ai2RP3yXsxBSsDluOJ",
        ),
        CountrySpec(
            code = "TW",
            koName = "대만",
            enName = "Taiwan",
            topSongsId = "PL4fGSI1pDJn68Qgd3kW_hKrqMhxAHz62W",
            topVideosId = "PL4fGSI1pDJn4eKyK8APGwl0S0wgyHvQyU",
            dailyVideosId = "PL4fGSI1pDJn6MIkp4QMHxyQjHqf_jAwJ0",
        ),
        CountrySpec(
            code = "CA",
            koName = "캐나다",
            enName = "Canada",
            topSongsId = "PL4fGSI1pDJn57Q7WbODbmXjyjgXi0BTyD",
            topVideosId = "PL4fGSI1pDJn4IeWA7bBJYh__qgOCRMkIh",
            dailyVideosId = "PL4fGSI1pDJn67AtQMtNrtei-THhjTi2is",
            shortsId = "PL4fGSI1pDJn6OY3NoB2694buhpylgrLwq",
            liveId = "PL4fGSI1pDJn57-Qctxp8NJMVzCquzA49Y",
        ),
        CountrySpec(
            code = "AU",
            koName = "호주",
            enName = "Australia",
            topSongsId = "PL4fGSI1pDJn7xvYy-bP6UFeG5tITQgScd",
            topVideosId = "PL4fGSI1pDJn44PMHPLYatj8rta8WYtZ8_",
            dailyVideosId = "PL4fGSI1pDJn49oJBiBD2zBmiVPhcBEZ8M",
            shortsId = "PL4fGSI1pDJn70EsbDkgcw2r1OjdchJJGy",
        ),
        CountrySpec(
            code = "FR",
            koName = "프랑스",
            enName = "France",
            topSongsId = "PL4fGSI1pDJn7bK3y1Hx-qpHBqfr6cesNs",
            dailyVideosId = "PL4fGSI1pDJn4jkpIghTDva5AhM3tkkwc9",
            shortsId = "PL4fGSI1pDJn7Z0WmKAKubxUYXurWKWerK",
        ),
        CountrySpec(
            code = "DE",
            koName = "독일",
            enName = "Germany",
            topSongsId = "PL4fGSI1pDJn6KpOXlp0MH8qA9tngXaUJ-",
            topVideosId = "PL4fGSI1pDJn4X-OicSCOy-dChXWdTgziQ",
            dailyVideosId = "PL4fGSI1pDJn5rJbsNK7m0YEDZd7sK4cp_",
            shortsId = "PL4fGSI1pDJn6p0dtgsqsuMFfiG2mf5osU",
        ),
        CountrySpec(
            code = "ES",
            koName = "스페인",
            enName = "Spain",
            topSongsId = "PL4fGSI1pDJn6sMPCoD7PdSlEgyUylgxuT",
            topVideosId = "PL4fGSI1pDJn4jhQB4kb9M36dvVmJQPt4T",
            dailyVideosId = "PL4fGSI1pDJn70HL5aWGmCq6gQf2qUrh53",
        ),
        CountrySpec(
            code = "IT",
            koName = "이탈리아",
            enName = "Italy",
            topSongsId = "PL4fGSI1pDJn5JiDypHxveEplQrd7XQMlX",
            topVideosId = "PL4fGSI1pDJn5BPviUFX4a3IMnAgyknC68",
            dailyVideosId = "PL4fGSI1pDJn4BS_9asdKGOdwGJr-5JJVu",
        ),
        CountrySpec(
            code = "BR",
            koName = "브라질",
            enName = "Brazil",
            topSongsId = "PL4fGSI1pDJn7rGBE8kEC0CqTa1nMh9AKB",
            dailyVideosId = "PL4fGSI1pDJn42DKxDs-EK72Yqz8rNEvPP",
            shortsId = "PL4fGSI1pDJn7KfAWJvGlHNnEr61GUvsC6",
        ),
        CountrySpec(
            code = "MX",
            koName = "멕시코",
            enName = "Mexico",
            topSongsId = "PL4fGSI1pDJn6fko1AmNa_pdGPZr5ROFvd",
            topVideosId = "PL4fGSI1pDJn5cDciLg1q9tabl7gzBZWOp",
            dailyVideosId = "PL4fGSI1pDJn6J_wL2E_YUjJ8GLv_UBUl4",
            shortsId = "PL4fGSI1pDJn5EXDqT666Ob6Y9b64cEQLG",
        ),
        CountrySpec(
            code = "IN",
            koName = "인도",
            enName = "India",
            topSongsId = "PL4fGSI1pDJn4pTWyM3t61lOyZ6_4jcNOw",
            topVideosId = "PL4fGSI1pDJn40WjZ6utkIuj2rNg-7iGsq",
            dailyVideosId = "PL4fGSI1pDJn5oibdgJt8Hy0-dr2B7kSs2",
            shortsId = "PL4fGSI1pDJn5EB4BFN_1O3pe5ox2Kufvk",
            liveId = "PL4fGSI1pDJn5XOuCEY8VgPsffd0NyeszO",
        ),
        CountrySpec(
            code = "ID",
            koName = "인도네시아",
            enName = "Indonesia",
            topSongsId = "PL4fGSI1pDJn5ObxTlEPlkkornHXUiKX1z",
            topVideosId = "PL4fGSI1pDJn5QPpj0R4vVgRWk8sSq549G",
            dailyVideosId = "PL4fGSI1pDJn4lW6MJA2q37CfnraqAizqE",
            shortsId = "PL4fGSI1pDJn6psGUp1t9Htd5FdvvE0jD6",
        ),
        CountrySpec(
            code = "TH",
            koName = "태국",
            enName = "Thailand",
            topSongsId = "PL4fGSI1pDJn5gHpWhR17s41BbppFJFf08",
            topVideosId = "PL4fGSI1pDJn5J-6eohuDgVr8lTdRpcVQo",
            dailyVideosId = "PL4fGSI1pDJn4Luc7rPUxkSrDNyAzvBfji",
            shortsId = "PL4fGSI1pDJn7rHBbGax4Ezu3-66w2Tt_M",
        ),
        CountrySpec(
            code = "VN",
            koName = "베트남",
            enName = "Vietnam",
            topSongsId = "PL4fGSI1pDJn4bRKr6tjRWaGlqRg_zY_is",
            topVideosId = "PL4fGSI1pDJn4FPCRZtojwqQro5GPY6cuV",
            dailyVideosId = "PL4fGSI1pDJn57DkisEwlIpcs9FAt5yudJ",
            shortsId = "PL4fGSI1pDJn5ZX1xC8VHIeVzpIZg6lBpa",
        ),
        CountrySpec(
            code = "PH",
            koName = "필리핀",
            enName = "Philippines",
            topSongsId = "PL4fGSI1pDJn4TGgtEDLeFOonvba_jrsdc",
            topVideosId = "PL4fGSI1pDJn77tAbm8_DdZ0KdWSWYJlS4",
            dailyVideosId = "PL4fGSI1pDJn6Om_YVOh3AFFutgCzWQkk2",
            shortsId = "PL4fGSI1pDJn6hxgWPrXItmQU9HA_JYCNL",
        ),
        CountrySpec(
            code = "SG",
            koName = "싱가포르",
            enName = "Singapore",
            topSongsId = "PL4fGSI1pDJn4o2QztY4I1iUtmlVWVp8Ta",
            topVideosId = "PL4fGSI1pDJn6NXctD9ORkRNLT7DwyhIOw",
            dailyVideosId = "PL4fGSI1pDJn48xDvYtQitKcVWbBXFXxoK",
        ),
        CountrySpec(
            code = "MY",
            koName = "말레이시아",
            enName = "Malaysia",
            topSongsId = "PL4fGSI1pDJn75jVGfyUmvCNB21v_Z4-b-",
            topVideosId = "PL4fGSI1pDJn6jO_K7Kh2dVe2-Bx-i3ezR",
            dailyVideosId = "PL4fGSI1pDJn7YNomnbWJafeiSD0Njd_E0",
        ),
        CountrySpec(
            code = "HK",
            koName = "홍콩",
            enName = "Hong Kong",
            topSongsId = "PL4fGSI1pDJn4jXaIjA8PNyOkIBmMWjNF9",
            topVideosId = "PL4fGSI1pDJn5ZuHumtS6meFhiCcxLqrCb",
            dailyVideosId = "PL4fGSI1pDJn6mlLn-G3Wy5IkOy0c6vAWp",
        ),
        CountrySpec(
            code = "NL",
            koName = "네덜란드",
            enName = "Netherlands",
            topSongsId = "PL4fGSI1pDJn7CXu1B1U0lYQ0qfPB9TVfa",
            topVideosId = "PL4fGSI1pDJn5i2QIxSEhPqSzhqsWhhrBJ",
            dailyVideosId = "PL4fGSI1pDJn4lR7fy0VR1x0aqIz91ikA2",
        ),
        CountrySpec(
            code = "SE",
            koName = "스웨덴",
            enName = "Sweden",
            topSongsId = "PL4fGSI1pDJn7S_JFSuBHol2RH9WphaqzS",
            topVideosId = "PL4fGSI1pDJn6l_eirqF_T40p1B8eJg2Pz",
            dailyVideosId = "PL4fGSI1pDJn7OJO4mu2uckgIkw825l8DS",
        ),
        CountrySpec(
            code = "PL",
            koName = "폴란드",
            enName = "Poland",
            topSongsId = "PL4fGSI1pDJn68fmsRw9f6g-NzU5UA45v1",
            topVideosId = "PL4fGSI1pDJn69d7Zwro65Q7ORLxFVqr_U",
            dailyVideosId = "PL4fGSI1pDJn4EB1b0AiAsDBbx3UNs8p9Z",
        ),
        CountrySpec(
            code = "TR",
            koName = "튀르키예",
            enName = "Turkey",
            topSongsId = "PL4fGSI1pDJn5tdVDtIAZArERm_vv4uFCR",
            topVideosId = "PL4fGSI1pDJn6rnJKpaAkK1XK8QUfa9KqP",
            dailyVideosId = "PL4fGSI1pDJn6K25Wo9fqy6bQLluWfvC61",
            shortsId = "PL4fGSI1pDJn48eLKe4-ToW1youy18Othb",
        ),
        CountrySpec(
            code = "AR",
            koName = "아르헨티나",
            enName = "Argentina",
            topSongsId = "PL4fGSI1pDJn4Kd7YEG9LbUqvt64PLs9Fo",
            topVideosId = "PL4fGSI1pDJn403fWAsjzCMsLEgBTOa25K",
            dailyVideosId = "PL4fGSI1pDJn7fvWchioTU4Hr694rakoFq",
            shortsId = "PL4fGSI1pDJn5zxnspHIXA_iQXOlBSeKYP",
        ),
        CountrySpec(
            code = "CO",
            koName = "콜롬비아",
            enName = "Colombia",
            topSongsId = "PL4fGSI1pDJn6CW97F1vSZOkoU7k7VsYk9",
            topVideosId = "PL4fGSI1pDJn4ObZYxzctc1AM45GSWm2DC",
            dailyVideosId = "PL4fGSI1pDJn6J8V3F1Nfgigbyrhd2fhgI",
            shortsId = "PL4fGSI1pDJn6CYoNTSIQfGTe5JQ0VMMfg",
        ),
        CountrySpec(
            code = "SA",
            koName = "사우디아라비아",
            enName = "Saudi Arabia",
            topSongsId = "PL4fGSI1pDJn7xNK-XdqvCsqa7I8Nx3IyW",
            topVideosId = "PL4fGSI1pDJn7b8BNLVP8XUrJCQp_loKZT",
            dailyVideosId = "PL4fGSI1pDJn5sThd6pzoifFB4ilP2N9fv",
            shortsId = "PL4fGSI1pDJn5SwdEKmnCnl1FPCbJERr7U",
        ),
        CountrySpec(
            code = "AE",
            koName = "아랍에미리트",
            enName = "United Arab Emirates",
            topSongsId = "PL4fGSI1pDJn71VxNxT-PpECxHCVv8T-oX",
            topVideosId = "PL4fGSI1pDJn4CDqdXJ4xP78Hh7X72vIXM",
            dailyVideosId = "PL4fGSI1pDJn4NCd11e_ojTI-hjP8BZ3P2",
            shortsId = "PL4fGSI1pDJn7LkmIoJATRNK91fpzw2YFT",
        ),
        CountrySpec(
            code = "EG",
            koName = "이집트",
            enName = "Egypt",
            topSongsId = "PL4fGSI1pDJn510j-1L8bMgKTyeRwPrXWY",
            topVideosId = "PL4fGSI1pDJn4EhpZkSSpdyWUet73FalVU",
            dailyVideosId = "PL4fGSI1pDJn7_GnLswAnmeMCCeShoAy2w",
            shortsId = "PL4fGSI1pDJn5wJU0rruX399BcxR5P0Vmf",
        ),
        CountrySpec(
            code = "NG",
            koName = "나이지리아",
            enName = "Nigeria",
            topSongsId = "PL4fGSI1pDJn6Au0oeuQPsd1iFyiU8Br9I",
            dailyVideosId = "PL4fGSI1pDJn6m_9rWS8nos4bUc9wrYqIe",
            shortsId = "PL4fGSI1pDJn4dzGXaQGR0UgSHIB7JPuYF",
        ),
        CountrySpec(
            code = "ZA",
            koName = "남아프리카 공화국",
            enName = "South Africa",
            topSongsId = "PL4fGSI1pDJn7xvqMZR_9OgljLcMQpuKXN",
            topVideosId = "PL4fGSI1pDJn79YvDK-Dq95SAW1V28wnns",
            dailyVideosId = "PL4fGSI1pDJn6eo1wmed5IGeEz8wNhbOjy",
        ),
    )

    private fun isKorean(): Boolean = Locale.getDefault().language.equals("ko", ignoreCase = true)

    private fun CountrySpec.toChartCountry(): ChartCountry =
        ChartCountry(code, if (isKorean()) koName else enName)

    private fun pickSpec(countryCode: String?): CountrySpec {
        if (!countryCode.isNullOrBlank()) {
            SPECS.firstOrNull { it.code.equals(countryCode, ignoreCase = true) }?.let { return it }
        }
        val localeCountry = Locale.getDefault().country
        SPECS.firstOrNull { it.code.equals(localeCountry, ignoreCase = true) }?.let { return it }
        return SPECS.first { it.code == "ZZ" }
    }

    suspend fun loadCharts(ytm: YouTubeMusic, countryCode: String?): ChartsPage = coroutineScope {
        val ko = isKorean()
        val spec = pickSpec(countryCode)
        val countries = SPECS.map { it.toChartCountry() }
        val selected = spec.toChartCountry()
        val cName = selected.name

        val videoPlId = spec.topVideosId ?: spec.dailyVideosId

        val songsDef = async { runCatching { ytm.playlist(spec.topSongsId) }.getOrNull() }
        val videosDef = async { videoPlId?.let { id -> runCatching { ytm.playlist(id) }.getOrNull() } }
        val shortsDef = async { spec.shortsId?.let { id -> runCatching { ytm.playlist(id) }.getOrNull() } }

        val songsPage = songsDef.await()
        val videosPage = videosDef.await()
        val shortsPage = shortsDef.await()

        val shelves = mutableListOf<Shelf>()

        // 1. 공식 차트 플레이리스트 카드 행 (YouTube Music 원본 차트 상단 스타일)
        val chartCards = mutableListOf<BrowseItem>()
        if (songsPage != null && songsPage.songs.isNotEmpty()) {
            chartCards += PlaylistItem(
                id = "VL${spec.topSongsId}",
                title = songsPage.title.takeIf { it.isNotBlank() && it != "Playlist" }
                    ?: if (ko) "$cName 인기곡 Top 100" else "Top 100 Songs · $cName",
                subtitle = if (ko) "YT Music 공식 차트 · ${songsPage.songs.size}곡" else "Official chart · ${songsPage.songs.size} songs",
                thumbnail = songsPage.thumbnail ?: songsPage.songs.firstOrNull()?.thumbnail,
            )
        }
        if (videoPlId != null && videosPage != null && videosPage.songs.isNotEmpty()) {
            chartCards += PlaylistItem(
                id = "VL$videoPlId",
                title = videosPage.title.takeIf { it.isNotBlank() && it != "Playlist" }
                    ?: if (ko) "$cName 인기 뮤직비디오 Top 100" else "Top 100 Music Videos · $cName",
                subtitle = if (ko) "YT Music 공식 차트 · 뮤직비디오" else "Official chart · Music videos",
                thumbnail = videosPage.thumbnail ?: videosPage.songs.firstOrNull()?.thumbnail,
            )
        }
        if (spec.shortsId != null && shortsPage != null && shortsPage.songs.isNotEmpty()) {
            chartCards += PlaylistItem(
                id = "VL${spec.shortsId}",
                title = shortsPage.title.takeIf { it.isNotBlank() && it != "Playlist" }
                    ?: if (ko) "$cName 주간 Shorts 인기곡" else "Weekly Top Songs on Shorts · $cName",
                subtitle = if (ko) "YT Music 공식 차트 · Shorts" else "Official chart · Shorts",
                thumbnail = shortsPage.thumbnail ?: shortsPage.songs.firstOrNull()?.thumbnail,
            )
        }
        if (spec.dailyVideosId != null && spec.dailyVideosId != videoPlId) {
            chartCards += PlaylistItem(
                id = "VL${spec.dailyVideosId}",
                title = if (ko) "$cName 일간 인기 뮤직비디오" else "Daily Top Music Videos · $cName",
                subtitle = if (ko) "YT Music 공식 차트 · 일간" else "Official chart · Daily",
                thumbnail = videosPage?.songs?.getOrNull(1)?.thumbnail ?: songsPage?.songs?.getOrNull(1)?.thumbnail,
            )
        }
        if (spec.liveId != null) {
            chartCards += PlaylistItem(
                id = "VL${spec.liveId}",
                title = if (ko) "$cName 인기 라이브 공연 Top 100" else "Top 100 Live Performances · $cName",
                subtitle = if (ko) "YT Music 공식 차트 · 라이브" else "Official chart · Live",
                thumbnail = songsPage?.songs?.getOrNull(2)?.thumbnail ?: songsPage?.thumbnail,
            )
        }

        if (chartCards.isNotEmpty()) {
            shelves += Shelf(
                title = if (ko) "$cName 인기 차트" else "Top charts · $cName",
                strapline = if (ko) "전체 Top 100 재생목록" else "Official Top 100 playlists",
                items = chartCards,
            )
        }

        // 2. 인기곡 Top 100 (순위 목록 형태, 더보기 탭 시 전체 100곡 재생목록 열기)
        if (songsPage != null && songsPage.songs.isNotEmpty()) {
            shelves += Shelf(
                title = if (ko) "인기곡 Top 100" else "Top 100 Songs",
                strapline = if (ko) "$cName 주간 인기곡" else "$cName weekly top songs",
                items = songsPage.songs.map(::SongItem),
                moreBrowseId = "VL${spec.topSongsId}",
                rows = true,
            )
        }

        // 3. 인기 뮤직비디오 Top 100
        if (videoPlId != null && videosPage != null && videosPage.songs.isNotEmpty()) {
            shelves += Shelf(
                title = if (ko) "인기 뮤직비디오" else "Top Music Videos",
                strapline = if (ko) "$cName 인기 뮤직비디오 Top 100" else "$cName top music videos",
                items = videosPage.songs.take(25).map(::SongItem),
                moreBrowseId = "VL$videoPlId",
            )
        }

        // 4. 주간 Shorts 인기곡
        if (spec.shortsId != null && shortsPage != null && shortsPage.songs.isNotEmpty()) {
            shelves += Shelf(
                title = if (ko) "주간 Shorts 인기곡" else "Weekly Top Songs on Shorts",
                strapline = if (ko) "$cName Shorts 인기 트랙" else "$cName top Shorts tracks",
                items = shortsPage.songs.map(::SongItem),
                moreBrowseId = "VL${spec.shortsId}",
                rows = true,
            )
        }

        ChartsPage(
            selected = selected,
            countries = countries,
            shelves = shelves,
        )
    }
}
