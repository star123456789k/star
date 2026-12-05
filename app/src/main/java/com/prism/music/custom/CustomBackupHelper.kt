package com.prism.music.custom

import android.content.Context

/**
 * YT music 포크에서 추가한 모든 커스텀 기능 설정과 AI/번역 캐시의 백업·복원 대상 목록 및 복원 후 재적용 헬퍼.
 *
 * Backup.kt에서 BackupPart.CUSTOM으로 매핑되어 기본 백업에 자동 포함되며,
 * 복원 후 앱 재시작 시 메모리 캐시/StateFlow 및 커스텀 런처·알림 아이콘까지 깔끔하게 복구합니다.
 */
object CustomBackupHelper {

    /** SharedPreferences 파일명 (.xml 제외) */
    val CUSTOM_PREFS = listOf(
        "star_custom_prefs",               // CustomSettings (가사 스트립 크기/간격, 가로 전체화면 가사/번역) + CustomPlaylistSort (플레이리스트 정렬)
        "star_ai_translation_prefs",       // AiTranslationConfigStore (AI 번역 엔진, API URL, API 키, 모델, 프롬프트)
        FloatingLyricsSettings.PREFS_NAME, // FloatingLyricsSettings (다이나믹 아일랜드 플로팅 가사 설정 전체)
        "star_app_icon_prefs",             // CustomAppIconHelper (선택한 커스텀 앱 아이콘 프리셋)
        "custom_notification_prefs",       // CustomNotificationIconHelper (알림 아이콘 스타일)
        CustomArtistSortStore.PREFS_NAME,  // CustomArtistSortStore (곡별 플레이리스트 정렬용 아티스트명)
    )

    /** filesDir 하위 커스텀 캐시 디렉토리 */
    val CUSTOM_FILE_DIRS = listOf(
        "ai_lyrics_cache",                             // AiLyricsTranslator (AI 가사 번역 캐시)
        AiSongAnalyzer.CACHE_DIR_NAME,                 // AiSongAnalyzer (AI 전체 가사 · 노래 해석 캐시)
        CustomTranslationManager.COMMENT_CACHE_DIR_NAME, // CustomTranslationManager (유튜브 댓글 번역 · AI 요약 캐시)
        CustomTitleTranslator.CACHE_DIR_NAME,          // CustomTitleTranslator (곡명 번역 캐시)
        CustomSongStats.CACHE_DIR_NAME,                // CustomSongStats (좋아요 수 · 음원 재생수 캐시)
        "translations",                                // LyricsTranslator (Google 가사 번역 캐시)
    )

    /**
     * 백업 복원 후 첫 실행 시 커스텀 설정·캐시·아이콘 상태를 모두 새 파일 기준으로 재동기화합니다.
     */
    fun onAfterRestore(context: Context) {
        runCatching { AiLyricsTranslator.clearMemoryCache() }
        runCatching { AiSongAnalyzer.clearMemoryCache() }
        runCatching { CustomTranslationManager.reloadFromDisk(context) }
        runCatching { CustomTitleTranslator.reloadFromDisk(context) }
        runCatching { CustomSongStats.reloadFromDisk(context) }
        runCatching { CustomSettings.reload(context) }
        runCatching { AiTranslationConfigStore.init(context) }
        runCatching { FloatingLyricsSettings.reload(context) }
        runCatching { CustomArtistSortStore.reload(context) }
        runCatching { CustomAppIconHelper.applyRestoredIconIfNeeded(context) }
        runCatching { CustomNotificationIconHelper.onIconChanged?.invoke() }
    }
}
