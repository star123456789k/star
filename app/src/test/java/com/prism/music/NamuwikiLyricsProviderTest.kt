package com.prism.music

import com.prism.music.custom.NamuwikiLyricPair
import com.prism.music.custom.NamuwikiLyricsProvider
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NamuwikiLyricsProviderTest {

    @Test
    fun candidateGenerationSplitsAliasEncodesSpacesAndCapsAtFour() {
        val song = Song(
            id = "s1",
            title = "NIGHT DANCER (feat. Someone) (2024 Remaster)",
            artists = listOf(ArtistRef("imase (이마세)")),
        )
        val artists = NamuwikiLyricsProvider.extractArtistVariants(song)
        assertEquals(listOf("imase", "이마세"), artists)

        val candidates = NamuwikiLyricsProvider.buildCandidateTitles(song.title, artists)
        assertEquals(4, candidates.size)
        assertEquals(
            listOf(
                "NIGHT DANCER(imase)",
                "NIGHT DANCER(이마세)",
                "NIGHT DANCER",
                "NIGHT DANCER(노래)",
            ),
            candidates,
        )

        val url = NamuwikiLyricsProvider.buildNamuwikiUrl("NIGHT DANCER(노래)")
        assertTrue(url.startsWith("https://namu.wiki/w/"))
        assertFalse("+" in url)
        assertTrue("%20" in url)
    }

    @Test
    fun documentVerificationRejectsUnrelatedOrCloudflarePages() {
        assertTrue(NamuwikiLyricsProvider.isCloudflareOrBlocked(""))
        assertTrue(NamuwikiLyricsProvider.isCloudflareOrBlocked("<html><title>Just a moment...</title><body>checking</body></html>"))
        assertTrue(NamuwikiLyricsProvider.isCloudflareOrBlocked("<html><title>Test</title><body>English only without Hangul</body></html>"))

        val validHtml = """
            <html>
            <head><title>Lemon(노래) - 나무위키</title></head>
            <body>
            <div>요네즈 켄시가 2018년 발매한 싱글. 작사·작곡 요네즈 켄시.</div>
            </body>
            </html>
        """.trimIndent()
        val (validOk, resolvedTitle) = NamuwikiLyricsProvider.verifySongDocument(
            validHtml,
            baseTitle = "Lemon",
            rawTitle = "Lemon",
            artistVariants = listOf("요네즈 켄시", "Kenshi Yonezu"),
        )
        assertTrue(validOk)
        assertEquals("Lemon(노래)", resolvedTitle)

        val movieHtml = """
            <html>
            <head><title>Lemon(영화) - 나무위키</title></head>
            <body><div>요네즈 켄시가 주제곡을 부른 2020년 영화. 발매 정보 포함.</div></body>
            </html>
        """.trimIndent()
        val (movieOk, _) = NamuwikiLyricsProvider.verifySongDocument(
            movieHtml,
            baseTitle = "Lemon",
            rawTitle = "Lemon",
            artistVariants = listOf("요네즈 켄시"),
        )
        assertFalse(movieOk)
    }

    @Test
    fun strategyAFiltersRubyPronunciationFootnotesAndLegends() {
        val html = """
            <html><body>
            <script>console.log('ignored');</script>
            <h2>1. 개요</h2>
            <p>타이틀곡 설명</p>
            <h2>2. 가사</h2>
            <details>
                <summary>[ 가사 보기 ]</summary>
                <div>원영 / 유진 / ALL</div>
                <div>작사: XXX / 작곡: YYY</div>
                <p><ruby>夢<rt>ゆめ</rt><rp>(</rp><rp>)</rp></ruby>ならばどれほどよかったでしょう[1]</p>
                <p>유메나라바 도레호도 요캇타데쇼우</p>
                <p>꿈이라면 얼마나 좋았을까요[a]</p>
                <p>今だにあなたのことを夢にみる</p>
                <p>이마다니 아나타노 코토오 유메니 미루</p>
                <p>지금도 당신의 모습을 꿈에서 봅니다</p>
                <p>忘れた物を取りに帰るように</p>
                <p>와스레타 모노오 토리니 카에루 요우니</p>
                <p>잊고 온 물건을 가지러 돌아가듯이</p>
                <p>古びた思い出の埃を払う</p>
                <p>후루비타 오모이데노 호코리오 하라우</p>
                <p>낡은 추억의 먼지를 털어냅니다</p>
            </details>
            <h2>3. 평가</h2>
            </body></html>
        """.trimIndent()

        val cleaned = NamuwikiLyricsProvider.stripScriptsStylesAndRuby(html)
        val region = NamuwikiLyricsProvider.isolateLyricsRegion(cleaned, "Lemon", "Lemon")
        assertNotNull(region)
        val pairs = NamuwikiLyricsProvider.extractLyricPairs(region!!)
        assertEquals(4, pairs.size)
        assertEquals("夢ならばどれほどよかったでしょう", pairs[0].original)
        assertEquals("꿈이라면 얼마나 좋았을까요", pairs[0].translation)
        assertEquals("今だにあなたのことを夢にみる", pairs[1].original)
        assertEquals("지금도 당신의 모습을 꿈에서 봅니다", pairs[1].translation)
        assertEquals("낡은 추억의 먼지를 털어냅니다", pairs[3].translation)
    }

    @Test
    fun strategyBSkipsMiddlePronunciationColumnInThreeColumnTable() {
        val regionHtml = """
            <table>
                <tr><td>원문</td><td>독음</td><td>번역</td></tr>
                <tr><td>Tell me why you cried</td><td>텔 미 와이 유 크라이드</td><td>왜 울었는지 말해줘</td></tr>
                <tr><td>Don't let go tonight</td><td>돈 렛 고 투나잇</td><td>오늘 밤 놓지 마</td></tr>
                <tr><td>Stars align above us</td><td>스타즈 얼라인 어버브 어스</td><td>우리 위로 별들이 늘어서</td></tr>
                <tr><td>Stay right here with me</td><td>스테이 라이트 히어 위드 미</td><td>지금 여기 내 곁에 있어줘</td></tr>
            </table>
        """.trimIndent()

        val pairs = NamuwikiLyricsProvider.extractLyricPairs(regionHtml)
        assertEquals(4, pairs.size)
        assertEquals("Tell me why you cried", pairs[0].original)
        assertEquals("왜 울었는지 말해줘", pairs[0].translation)
        assertEquals("Stay right here with me", pairs[3].original)
        assertEquals("지금 여기 내 곁에 있어줘", pairs[3].translation)
    }

    @Test
    fun precisionMergePreservesChorusOrderAndRollsBackOnMismatch() {
        val namuPairs = listOf(
            NamuwikiLyricPair("First line in the night", "밤 속의 첫 번째 줄"),
            NamuwikiLyricPair("Chorus shines so bright", "후렴이 밝게 빛나네 (1절)"),
            NamuwikiLyricPair("Second verse walking slow", "천천히 걷는 2절"),
            NamuwikiLyricPair("Chorus shines so bright", "후렴이 밝게 빛나네 (2절)"),
        )
        val synced = listOf(
            "First line in the night",
            "Chorus shines so bright!",
            "Second verse walking slow",
            "Chorus shines so bright!",
        )
        val merged = NamuwikiLyricsProvider.mergeWithSyncedLyrics(synced, namuPairs)
        assertNotNull(merged)
        assertEquals("밤 속의 첫 번째 줄", merged!![0])
        assertEquals("후렴이 밝게 빛나네 (1절)", merged[1])
        assertEquals("천천히 걷는 2절", merged[2])
        assertEquals("후렴이 밝게 빛나네 (2절)", merged[3])

        val mismatched = listOf(
            "Completely different song lyric line A",
            "Another unrelated sentence line B",
            "Nothing matches here line C",
            "Final unrelated line D",
        )
        assertNull(NamuwikiLyricsProvider.mergeWithSyncedLyrics(mismatched, namuPairs))
    }
}
