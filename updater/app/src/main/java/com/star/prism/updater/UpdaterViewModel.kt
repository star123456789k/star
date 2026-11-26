package com.star.prism.updater

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

enum class SyncPhase {
    IDLE,
    DISPATCHING,
    RUNNING_WORKFLOW,
    DOWNLOADING_APK,
    READY_TO_INSTALL,
    COMPLETED,
    FAILED,
}

data class UpdaterUiState(
    val prefs: UpdaterPrefs = UpdaterPrefs(),
    val installedApp: InstalledAppInfo? = null,
    val upstreamInfo: UpstreamInfo? = null,
    val repoStatus: RepoStatus? = null,
    val isRefreshing: Boolean = false,
    val showSettingsDialog: Boolean = false,
    val statusBanner: String? = null,
    val syncPhase: SyncPhase = SyncPhase.IDLE,
    val activeRunDetail: RunDetail? = null,
    val elapsedSeconds: Long = 0L,
    val downloadBytes: Long = 0L,
    val downloadTotalBytes: Long = 0L,
    val downloadedApkFile: File? = null,
    val pendingPermissionApk: File? = null,
    val errorDetail: String? = null,
    val failedRunUrl: String? = null,
    val tokenVerificationMsg: String? = null,
    val isVerifyingToken: Boolean = false,
)

class UpdaterViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(
        UpdaterUiState(
            prefs = UpdaterConfigStore.load(application),
            installedApp = UpdaterConfigStore.getInstalledYtMusic(application),
            showSettingsDialog = UpdaterConfigStore.load(application).githubToken.isBlank(),
        ),
    )
    val uiState: StateFlow<UpdaterUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null

    init {
        refreshAll()
    }

    fun onResume() {
        val app = getApplication<Application>()
        val installed = UpdaterConfigStore.getInstalledYtMusic(app)
        val pendingApk = _uiState.value.pendingPermissionApk
        _uiState.update { it.copy(installedApp = installed) }

        if (pendingApk != null && pendingApk.exists() && ApkInstaller.canInstallPackages(app)) {
            _uiState.update { it.copy(pendingPermissionApk = null, syncPhase = SyncPhase.COMPLETED) }
            ApkInstaller.installApk(app, pendingApk)
        }
    }

    fun openSettings() {
        _uiState.update { it.copy(showSettingsDialog = true, tokenVerificationMsg = null) }
    }

    fun dismissSettings() {
        _uiState.update { it.copy(showSettingsDialog = false, tokenVerificationMsg = null) }
    }

    fun setAutoInstall(enabled: Boolean) {
        val app = getApplication<Application>()
        val updated = _uiState.value.prefs.copy(autoInstallAfterBuild = enabled)
        UpdaterConfigStore.save(app, updated)
        _uiState.update { it.copy(prefs = updated) }
    }

    fun saveAndVerifySettings(newPrefs: UpdaterPrefs) {
        val app = getApplication<Application>()
        UpdaterConfigStore.save(app, newPrefs)
        _uiState.update {
            it.copy(
                prefs = newPrefs,
                isVerifyingToken = true,
                tokenVerificationMsg = null,
            )
        }
        viewModelScope.launch {
            try {
                val repoFullName = GitHubClient.verifyToken(newPrefs.owner, newPrefs.repo, newPrefs.githubToken)
                _uiState.update {
                    it.copy(
                        isVerifyingToken = false,
                        showSettingsDialog = false,
                        tokenVerificationMsg = null,
                        statusBanner = "$repoFullName 연결 확인 완료",
                    )
                }
                refreshAll()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isVerifyingToken = false,
                        tokenVerificationMsg = e.message ?: "연결 실패",
                    )
                }
            }
        }
    }

    fun refreshAll() {
        val prefs = _uiState.value.prefs
        val app = getApplication<Application>()
        _uiState.update {
            it.copy(
                installedApp = UpdaterConfigStore.getInstalledYtMusic(app),
                isRefreshing = true,
                errorDetail = null,
            )
        }

        viewModelScope.launch {
            var upstream: UpstreamInfo? = null
            var upstreamErr: String? = null
            try {
                upstream = GitHubClient.fetchUpstreamInfo(prefs.upstreamRepo, prefs.githubToken)
            } catch (e: Exception) {
                upstreamErr = e.message
            }

            var repoStatus: RepoStatus? = null
            var repoErr: String? = null
            if (prefs.githubToken.isNotBlank()) {
                try {
                    repoStatus = GitHubClient.fetchRepoStatus(prefs.owner, prefs.repo, prefs.githubToken)
                } catch (e: Exception) {
                    repoErr = e.message
                }
            }

            _uiState.update {
                it.copy(
                    upstreamInfo = upstream ?: it.upstreamInfo,
                    repoStatus = repoStatus ?: it.repoStatus,
                    isRefreshing = false,
                    errorDetail = repoErr ?: upstreamErr,
                )
            }
        }
    }

    fun triggerOneClickSync(targetTag: String? = null, forceBuild: Boolean = false) {
        val prefs = _uiState.value.prefs
        if (prefs.githubToken.isBlank()) {
            _uiState.update {
                it.copy(
                    showSettingsDialog = true,
                    tokenVerificationMsg = "원클릭 병합·업로드를 실행하려면 GitHub 토큰을 먼저 등록해 주세요.",
                )
            }
            return
        }
        if (activeJob?.isActive == true) return

        activeJob = viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            _uiState.update {
                it.copy(
                    syncPhase = SyncPhase.DISPATCHING,
                    activeRunDetail = null,
                    elapsedSeconds = 0L,
                    downloadBytes = 0L,
                    downloadTotalBytes = 0L,
                    errorDetail = null,
                    failedRunUrl = null,
                    statusBanner = null,
                )
            }

            val timerJob = launch {
                while (isActive) {
                    delay(1000L)
                    _uiState.update { it.copy(elapsedSeconds = (System.currentTimeMillis() - startedAt) / 1000L) }
                }
            }

            try {
                GitHubClient.dispatchSyncWorkflow(
                    owner = prefs.owner,
                    repo = prefs.repo,
                    token = prefs.githubToken,
                    targetTag = targetTag,
                    forceBuild = forceBuild,
                )

                var runSummary: WorkflowRunSummary? = null
                for (attempt in 0 until 20) {
                    delay(2000L)
                    runSummary = GitHubClient.findDispatchedSyncRun(
                        owner = prefs.owner,
                        repo = prefs.repo,
                        token = prefs.githubToken,
                        sinceEpochMs = startedAt,
                    )
                    if (runSummary != null) break
                }

                if (runSummary == null) {
                    throw IllegalStateException("GitHub Actions 실행 ID를 찾지 못했습니다. 잠시 후 새로고침해 주세요.")
                }

                _uiState.update { it.copy(syncPhase = SyncPhase.RUNNING_WORKFLOW) }

                val runId = runSummary.id
                var detail: RunDetail
                while (true) {
                    detail = GitHubClient.fetchRunDetail(prefs.owner, prefs.repo, prefs.githubToken, runId)
                    _uiState.update { it.copy(activeRunDetail = detail) }
                    if (detail.run.status == "completed") break
                    delay(4000L)
                }

                if (detail.run.conclusion != "success") {
                    val syncJobFailed = detail.jobs.firstOrNull { it.name.contains("Merge", ignoreCase = true) }
                        ?.conclusion == "failure"
                    val msg = if (syncJobFailed) {
                        "자동 병합 중 코드 충돌 또는 태그 오류가 발생하여 main 브랜치를 보호하기 위해 안전 중단되었습니다. GitHub 로그에서 충돌 파일을 확인해 주세요."
                    } else {
                        "APK 빌드 단계가 '${detail.run.conclusion}' 상태로 종료되었습니다. GitHub 로그를 확인해 주세요."
                    }
                    _uiState.update {
                        it.copy(
                            syncPhase = SyncPhase.FAILED,
                            errorDetail = msg,
                            failedRunUrl = detail.run.htmlUrl,
                        )
                    }
                    refreshAll()
                    return@launch
                }

                // Refresh status so latest release / artifact is discovered
                val updatedRepo = runCatching {
                    GitHubClient.fetchRepoStatus(prefs.owner, prefs.repo, prefs.githubToken)
                }.getOrNull()
                if (updatedRepo != null) {
                    _uiState.update { it.copy(repoStatus = updatedRepo) }
                }

                val builtAnyArtifact = detail.jobs.any { it.name.contains("Build", ignoreCase = true) }
                if (!builtAnyArtifact && !forceBuild) {
                    _uiState.update {
                        it.copy(
                            syncPhase = SyncPhase.COMPLETED,
                            statusBanner = "이미 공식 최신 버전과 동기화된 상태입니다.",
                        )
                    }
                    return@launch
                }

                val downloadSource = GitHubClient.findDownloadSourceForRun(prefs.owner, prefs.repo, prefs.githubToken, runId)
                    ?: updatedRepo?.latestReleaseApkAssetId?.let { id ->
                        DownloadSource.ReleaseAsset(id, updatedRepo.latestReleaseApkSize, updatedRepo.latestReleaseTag ?: "Release APK")
                    }

                if (_uiState.value.prefs.autoInstallAfterBuild && downloadSource != null) {
                    downloadAndTriggerInstallInternal(prefs, downloadSource)
                } else {
                    _uiState.update {
                        it.copy(
                            syncPhase = SyncPhase.COMPLETED,
                            statusBanner = "병합 및 APK 업로드가 완료되었습니다!",
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        syncPhase = SyncPhase.FAILED,
                        errorDetail = e.message ?: "업데이트 처리 중 오류가 발생했습니다.",
                    )
                }
            } finally {
                timerJob.cancel()
            }
        }
    }

    fun cancelActiveRun() {
        val prefs = _uiState.value.prefs
        val runId = _uiState.value.activeRunDetail?.run?.id
        activeJob?.cancel()
        activeJob = null
        if (runId != null && prefs.githubToken.isNotBlank()) {
            viewModelScope.launch {
                GitHubClient.cancelRun(prefs.owner, prefs.repo, prefs.githubToken, runId)
                refreshAll()
            }
        }
        _uiState.update {
            it.copy(
                syncPhase = SyncPhase.IDLE,
                statusBanner = "작업이 취소되었습니다.",
            )
        }
    }

    fun downloadLatestReleaseApk() {
        val prefs = _uiState.value.prefs
        val repo = _uiState.value.repoStatus ?: return
        val assetId = repo.latestReleaseApkAssetId
        val fallbackRun = repo.recentRuns.firstOrNull { it.conclusion == "success" }

        if (activeJob?.isActive == true) return
        activeJob = viewModelScope.launch {
            try {
                val source = if (assetId != null) {
                    DownloadSource.ReleaseAsset(assetId, repo.latestReleaseApkSize, repo.latestReleaseTag ?: "Release APK")
                } else if (fallbackRun != null) {
                    GitHubClient.findDownloadSourceForRun(prefs.owner, prefs.repo, prefs.githubToken, fallbackRun.id)
                } else {
                    null
                }
                if (source == null) {
                    throw IllegalStateException("다운로드 가능한 빌드 APK를 찾지 못했습니다.")
                }
                downloadAndTriggerInstallInternal(prefs, source)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        syncPhase = SyncPhase.FAILED,
                        errorDetail = e.message ?: "APK 다운로드 실패",
                    )
                }
            }
        }
    }

    fun downloadAndInstallFromRun(run: WorkflowRunSummary) {
        val prefs = _uiState.value.prefs
        if (activeJob?.isActive == true) return
        activeJob = viewModelScope.launch {
            try {
                val source = GitHubClient.findDownloadSourceForRun(prefs.owner, prefs.repo, prefs.githubToken, run.id)
                    ?: throw IllegalStateException("해당 빌드의 APK 아티팩트가 만료되었거나 없습니다.")
                downloadAndTriggerInstallInternal(prefs, source)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        syncPhase = SyncPhase.FAILED,
                        errorDetail = e.message ?: "APK 다운로드 실패",
                    )
                }
            }
        }
    }

    fun installDownloadedApkNow() {
        val app = getApplication<Application>()
        val apk = _uiState.value.downloadedApkFile ?: return
        if (!apk.exists()) return
        if (!ApkInstaller.canInstallPackages(app)) {
            _uiState.update { it.copy(pendingPermissionApk = apk) }
            ApkInstaller.openInstallPermissionSettings(app)
            return
        }
        ApkInstaller.installApk(app, apk)
    }

    private suspend fun downloadAndTriggerInstallInternal(prefs: UpdaterPrefs, source: DownloadSource) {
        val app = getApplication<Application>()
        _uiState.update {
            it.copy(
                syncPhase = SyncPhase.DOWNLOADING_APK,
                downloadBytes = 0L,
                downloadTotalBytes = 0L,
                errorDetail = null,
            )
        }
        val destDir = File(app.cacheDir, "apks").apply { mkdirs() }
        val apkFile = File(destDir, "yt-music-update.apk")

        GitHubClient.downloadApk(
            owner = prefs.owner,
            repo = prefs.repo,
            token = prefs.githubToken,
            source = source,
            destApkFile = apkFile,
        ) { read, total ->
            _uiState.update { it.copy(downloadBytes = read, downloadTotalBytes = total) }
        }

        _uiState.update {
            it.copy(
                downloadedApkFile = apkFile,
                syncPhase = SyncPhase.READY_TO_INSTALL,
                statusBanner = "APK 다운로드 완료! 설치 화면을 실행합니다.",
            )
        }

        if (ApkInstaller.canInstallPackages(app)) {
            _uiState.update { it.copy(syncPhase = SyncPhase.COMPLETED) }
            ApkInstaller.installApk(app, apkFile)
        } else {
            _uiState.update {
                it.copy(
                    pendingPermissionApk = apkFile,
                    statusBanner = "'이 출처 허용' 권한을 켜주시면 자동으로 설치가 이어집니다.",
                )
            }
            ApkInstaller.openInstallPermissionSettings(app)
        }
    }
}
