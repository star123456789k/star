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
        "star_custom_prefs",               // CustomSettings (가사/곡명 번역·크기, 햅틱·싱크, 인기도·하이라이트, 42종 분위기 이펙트, 리퀴드 글래스, 가로 가사) + CustomPlaylistSort (플레이리스트 정렬)
        "star_ai_translation_prefs",       // AiTranslationConfigStore (AI 번역 엔진, API URL, API 키, 모델, 프롬프트)
        FloatingLyricsSettings.PREFS_NAME, // FloatingLyricsSettings (다이나믹 아일랜드 플로팅 가사 · 가장자리 링 · 이펙트 전용 모드 설정 전체)
        "star_app_icon_prefs",             // CustomAppIconHelper (선택한 커스텀 앱 아이콘 프리셋)
        "custom_notification_prefs",       // CustomNotificationIconHelper (알림 아이콘 스타일)
        CustomArtistSortStore.PREFS_NAME,  // CustomArtistSortStore (곡별 플레이리스트 정렬용 아티스트명 & 통일 규칙)
        SponsorBlockManager.PREFS_NAME,    // SponsorBlockManager (SponsorBlock 활성화 · 카테고리 · 알림 · 스크러버 표시)
        CustomProxyManager.PREFS_NAME,     // CustomProxyManager (검색·탐색 전용 내장 프록시 설정)
    )

    /** filesDir 하위 커스텀 캐시 디렉토리 */
    val CUSTOM_FILE_DIRS = listOf(
        "ai_lyrics_cache",                               // AiLyricsTranslator (AI 가사 번역 · 감성 개선 캐시)
        AiSongAnalyzer.CACHE_DIR_NAME,                   // AiSongAnalyzer (AI 전체 가사 · 종합 노래 해석 캐시)
        CustomTranslationManager.COMMENT_CACHE_DIR_NAME, // CustomTranslationManager (유튜브 댓글 번역 · AI 요약 캐시)
        CustomTitleTranslator.CACHE_DIR_NAME,            // CustomTitleTranslator (곡명 자동 번역 · 직접 입력 번역 캐시)
        CustomSongStats.CACHE_DIR_NAME,                  // CustomSongStats (좋아요 수 · 음원 재생수 캐시)
        CustomMoodEffects.CACHE_DIR_NAME,                // CustomMoodEffects (42종 곡 분위기 · 가사 키워드 자동 이펙트 캐시)
        "translations",                                  // LyricsTranslator (Google 가사 번역 캐시)
    )

    /**
     * 백업(zip 생성) 직전에 호출되어 비동기 apply() 대기 중인 모든 커스텀 SharedPreferences와
     * 메모리 내 캐시(정렬 아티스트명, 곡명 번역·직접 입력, 좋아요/재생수, 댓글 번역/요약)를
     * 디스크에 즉시 동기화(flush)하여 누락 없이 백업되도록 보장합니다.
     */
    fun flushBeforeBackup(context: Context) {
        val appCtx = context.applicationContext
        runCatching { CustomArtistSortStore.flushToDisk(appCtx) }
        runCatching { CustomTitleTranslator.flushToDisk(appCtx) }
        runCatching { CustomSongStats.flushToDisk(appCtx) }
        runCatching { CustomTranslationManager.flushToDisk(appCtx) }
        runCatching { CustomMoodEffects.flushToDisk(appCtx) }
        CUSTOM_PREFS.forEach { prefName ->
            runCatching {
                // Android 12+에서도 빈 Editor.commit()이 조기 리턴되지 않도록 타임스탬프를 갱신해 대기 중인 apply()를 디스크 XML에 강제 기록
                appCtx.getSharedPreferences(prefName, Context.MODE_PRIVATE)
                    .edit()
                    .putLong("_backup_flush_ts", System.currentTimeMillis())
                    .commit()
            }
        }
    }

    /**
     * 백업 복원 후 첫 실행 시 커스텀 설정·캐시·아이콘 상태를 모두 새 파일 기준으로 재동기화합니다.
     */
    fun onAfterRestore(context: Context) {
        runCatching { AiLyricsTranslator.clearMemoryCache() }
        runCatching { AiSongAnalyzer.clearMemoryCache() }
        runCatching { CustomMoodEffects.clearMemoryCache() }
        runCatching { CustomMoodEffects.reloadFromDisk(context) }
        runCatching { CustomMoodEffects.updateActiveMood(null) }
        runCatching { CustomMoodEffects.setNoLyricsAccentMode(false) }
        runCatching { CustomTranslationManager.reloadFromDisk(context) }
        runCatching { CustomTitleTranslator.reloadFromDisk(context) }
        runCatching { CustomSongStats.reloadFromDisk(context) }
        runCatching { CustomSettings.reload(context) }
        runCatching { SponsorBlockManager.reload(context) }
        runCatching { CustomProxyManager.reload(context) }
        runCatching { AiTranslationConfigStore.init(context) }
        runCatching { FloatingLyricsSettings.reload(context) }
        runCatching { CustomArtistSortStore.reload(context) }
        runCatching { CustomAppIconHelper.applyRestoredIconIfNeeded(context) }
        runCatching { CustomNotificationIconHelper.onIconChanged?.invoke() }
    }
}
