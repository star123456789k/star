package com.star.prism.updater

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

private val AppDarkColors = darkColorScheme(
    primary = Color(0xFFFF2442),
    onPrimary = Color.White,
    secondary = Color(0xFF3EA6FF),
    background = Color(0xFF0D0D12),
    surface = Color(0xFF16161F),
    surfaceVariant = Color(0xFF21212E),
    onBackground = Color(0xFFF3F3F7),
    onSurface = Color(0xFFF3F3F7),
    onSurfaceVariant = Color(0xFFA2A4B5),
    error = Color(0xFFFF5E6C),
)

class MainActivity : ComponentActivity() {

    private var vmRef: UpdaterViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: UpdaterViewModel = viewModel()
            vmRef = vm
            MaterialTheme(colorScheme = AppDarkColors) {
                UpdaterHomeScreen(vm)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vmRef?.onResume()
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun UpdaterHomeScreen(vm: UpdaterViewModel) {
    val state by vm.uiState.collectAsState()
    val context = LocalContext.current

    val installedVer = state.installedApp?.versionName
    val upstreamTag = state.upstreamInfo?.latestTag
    val repoVer = state.repoStatus?.mainVersionName
    val releaseTag = state.repoStatus?.latestReleaseTag

    val needsMerge = upstreamTag != null && GitHubClient.compareVersions(upstreamTag, repoVer) > 0
    val cloudApkVersion = releaseTag?.let { GitHubClient.normalizeVersionString(it) } ?: repoVer
    val hasNewerApkOnCloud = cloudApkVersion != null &&
        (installedVer == null || GitHubClient.compareVersions(cloudApkVersion, installedVer) > 0) &&
        (state.repoStatus?.latestReleaseApkAssetId != null || state.repoStatus?.recentRuns?.any { it.conclusion == "success" } == true)

    val isBusy = state.syncPhase == SyncPhase.DISPATCHING ||
        state.syncPhase == SyncPhase.RUNNING_WORKFLOW ||
        state.syncPhase == SyncPhase.DOWNLOADING_APK

    var selectedTagOverride by remember { mutableStateOf<String?>(null) }
    var showAdvanced by remember { mutableStateOf(false) }
    var showNotes by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "YT Music 업데이터",
                            fontWeight = FontWeight.Bold,
                            fontSize = 19.sp,
                        )
                        Text(
                            text = "${state.prefs.owner}/${state.prefs.repo}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                actions = {
                    IconButton(onClick = { vm.refreshAll() }, enabled = !state.isRefreshing) {
                        if (state.isRefreshing) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(UpdaterIcons.Refresh, contentDescription = "새로고침")
                        }
                    }
                    IconButton(onClick = { vm.openSettings() }) {
                        Icon(UpdaterIcons.Settings, contentDescription = "설정 및 토큰")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (state.prefs.githubToken.isBlank()) {
                item {
                    Surface(
                        color = Color(0xFF2B1C22),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                            .clickable { vm.openSettings() },
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                UpdaterIcons.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("GitHub 토큰 설정 필요 (최초 1회)", fontWeight = FontWeight.Bold)
                                Text(
                                    "비공개 저장소에 원클릭 병합·업로드를 실행하려면 토큰을 등록해 주세요. 여기를 눌러 바로 발급받을 수 있습니다.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // 1. Version Status Dashboard
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("버전 현황", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            val (badgeText, badgeColor) = when {
                                needsMerge -> "새 공식 버전 출시" to Color(0xFF3EA6FF)
                                hasNewerApkOnCloud -> "새 APK 설치 가능" to Color(0xFF4CAF50)
                                upstreamTag != null && installedVer != null -> "최신 버전 사용 중" to Color(0xFF4CAF50)
                                else -> "확인 중" to MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(badgeColor.copy(alpha = 0.16f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = badgeText,
                                    color = badgeColor,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            VersionTile(
                                label = "내 폰 설치",
                                value = installedVer?.let { "v$it" } ?: "미설치",
                                sub = state.installedApp?.let { "빌드 ${it.versionCode}" } ?: UpdaterPrefs.TARGET_PACKAGE,
                                highlight = false,
                                modifier = Modifier.weight(1f),
                            )
                            VersionTile(
                                label = "내 저장소",
                                value = repoVer?.let { "v$it" } ?: "-",
                                sub = releaseTag ?: "main",
                                highlight = false,
                                modifier = Modifier.weight(1f),
                            )
                            VersionTile(
                                label = "공식 Prism",
                                value = upstreamTag ?: "-",
                                sub = if (needsMerge) "업데이트 있음" else "최신",
                                highlight = needsMerge,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        if (!state.upstreamInfo?.releaseNotes.isNullOrBlank()) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = if (showNotes) "릴리즈 노트 접기 ▲" else "공식 ${upstreamTag ?: ""} 변경사항 보기 ▼",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { showNotes = !showNotes }
                                    .padding(vertical = 4.dp, horizontal = 2.dp),
                            )
                            AnimatedVisibility(visible = showNotes) {
                                Text(
                                    text = state.upstreamInfo?.releaseNotes.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .padding(12.dp),
                                )
                            }
                        }
                    }
                }
            }

            // 2. Primary One-Click ("딸깍") Control Card
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            text = "원클릭 자동 병합 & 업로드",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "공식 Prism 최신 버전을 내 커스텀 기능(AI 번역·유튜브 댓글·앱 이름 등)과 자동 병합한 뒤 APK를 빌드해 업로드합니다. 매일 새벽 3시(KST)에도 자동 확인됩니다.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Spacer(Modifier.height(14.dp))

                        // Main One-Click CTA Button
                        Button(
                            onClick = {
                                if (hasNewerApkOnCloud && !needsMerge && selectedTagOverride == null) {
                                    vm.downloadLatestReleaseApk()
                                } else {
                                    vm.triggerOneClickSync(
                                        targetTag = selectedTagOverride,
                                        forceBuild = !needsMerge && selectedTagOverride == null,
                                    )
                                }
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (hasNewerApkOnCloud && !needsMerge) Color(0xFF2E7D32) else MaterialTheme.colorScheme.primary,
                            ),
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(10.dp))
                                Text("진행 중...", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            } else if (hasNewerApkOnCloud && !needsMerge && selectedTagOverride == null) {
                                Icon(UpdaterIcons.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("클라우드 빌드 APK 바로 설치 (v$cloudApkVersion)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            } else if (needsMerge) {
                                Icon(UpdaterIcons.Bolt, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "원클릭 병합 & 업로드 시작 (${selectedTagOverride ?: upstreamTag})",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                )
                            } else {
                                Icon(UpdaterIcons.Bolt, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    selectedTagOverride?.let { "$it 버전 병합 & 빌드" } ?: "최신 상태 강제 재병합·빌드",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                )
                            }
                        }

                        if (state.installedApp != null || hasNewerApkOnCloud) {
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (state.installedApp != null) {
                                    OutlinedButton(
                                        onClick = { ApkInstaller.launchYtMusic(context) },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                    ) {
                                        Icon(UpdaterIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("YT music 열기", maxLines = 1)
                                    }
                                }
                                if (needsMerge && hasNewerApkOnCloud) {
                                    OutlinedButton(
                                        onClick = { vm.downloadLatestReleaseApk() },
                                        enabled = !isBusy,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                    ) {
                                        Icon(UpdaterIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("기존 빌드 받기", maxLines = 1)
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "빌드 완료 후 자동으로 APK 다운로드·설치",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Switch(
                                checked = state.prefs.autoInstallAfterBuild,
                                onCheckedChange = { vm.setAutoInstall(it) },
                            )
                        }

                        // Optional tag picker & force rebuild options
                        Text(
                            text = if (showAdvanced) "버전 직접 지정 접기 ▲" else "특정 버전 태그 지정 / 옵션 ▼",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showAdvanced = !showAdvanced }
                                .padding(vertical = 4.dp),
                        )
                        AnimatedVisibility(visible = showAdvanced) {
                            Column(Modifier.padding(top = 6.dp)) {
                                val tags = state.upstreamInfo?.recentTags.orEmpty()
                                if (tags.isNotEmpty()) {
                                    Text(
                                        "공식 Prism 태그 선택 (선택 안 하면 최신 자동 선택):",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        tags.take(6).forEach { tag ->
                                            FilterChip(
                                                selected = selectedTagOverride == tag,
                                                onClick = {
                                                    selectedTagOverride = if (selectedTagOverride == tag) null else tag
                                                },
                                                label = { Text(tag, fontSize = 12.sp) },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                                                ),
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedButton(
                                        onClick = {
                                            vm.triggerOneClickSync(targetTag = selectedTagOverride, forceBuild = true)
                                        },
                                        enabled = !isBusy,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(10.dp),
                                    ) {
                                        Text("강제 재병합 및 빌드 실행")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Live Workflow / Download Progress Card
            if (state.syncPhase != SyncPhase.IDLE) {
                item {
                    ProgressStatusCard(state, vm, context)
                }
            }

            // 4. Error / Conflict Details
            if (!state.errorDetail.isNullOrBlank()) {
                item {
                    Surface(
                        color = Color(0xFF2D161A),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f), RoundedCornerShape(16.dp)),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    UpdaterIcons.AlertCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("알림 / 오류", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = state.errorDetail.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFFD6DA),
                            )
                            if (!state.failedRunUrl.isNullOrBlank()) {
                                Spacer(Modifier.height(8.dp))
                                TextButton(
                                    onClick = { ApkInstaller.openUrl(context, state.failedRunUrl!!) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Icon(UpdaterIcons.OpenLink, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("GitHub Actions 로그 열기")
                                }
                            }
                        }
                    }
                }
            }

            // 5. Recent Runs History
            val runs = state.repoStatus?.recentRuns.orEmpty()
            if (runs.isNotEmpty()) {
                item {
                    Text(
                        text = "최근 빌드 이력",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, start = 4.dp),
                    )
                }
                items(runs, key = { it.id }) { run ->
                    RecentRunItem(
                        run = run,
                        enabled = !isBusy,
                        onDownloadInstall = { vm.downloadAndInstallFromRun(run) },
                        onOpenWeb = { ApkInstaller.openUrl(context, run.htmlUrl) },
                    )
                }
            }
        }
    }

    if (state.showSettingsDialog) {
        SettingsTokenDialog(
            initialPrefs = state.prefs,
            isVerifying = state.isVerifyingToken,
            errorMsg = state.tokenVerificationMsg,
            onDismiss = { vm.dismissSettings() },
            onSave = { vm.saveAndVerifySettings(it) },
        )
    }
}

@Composable
private fun VersionTile(
    label: String,
    value: String,
    sub: String,
    highlight: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(
                width = if (highlight) 1.dp else 0.dp,
                color = if (highlight) MaterialTheme.colorScheme.secondary else Color.Transparent,
                shape = RoundedCornerShape(14.dp),
            )
            .padding(10.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (highlight) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = sub,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ProgressStatusCard(
    state: UpdaterUiState,
    vm: UpdaterViewModel,
    context: android.content.Context,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val title = when (state.syncPhase) {
                    SyncPhase.DISPATCHING -> "GitHub Actions 작업 요청 중..."
                    SyncPhase.RUNNING_WORKFLOW -> "원본 병합 및 클라우드 빌드 중"
                    SyncPhase.DOWNLOADING_APK -> "APK 다운로드 중"
                    SyncPhase.READY_TO_INSTALL -> "APK 설치 준비 완료"
                    SyncPhase.COMPLETED -> "완료!"
                    SyncPhase.FAILED -> "실패"
                    SyncPhase.IDLE -> ""
                }
                Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                if (state.syncPhase == SyncPhase.DISPATCHING || state.syncPhase == SyncPhase.RUNNING_WORKFLOW) {
                    Text(
                        "${state.elapsedSeconds / 60}:${(state.elapsedSeconds % 60).toString().padStart(2, '0')}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            state.statusBanner?.let { banner ->
                Spacer(Modifier.height(6.dp))
                Text(banner, style = MaterialTheme.typography.bodySmall, color = Color(0xFF81C784))
            }

            if (state.syncPhase == SyncPhase.DOWNLOADING_APK) {
                Spacer(Modifier.height(10.dp))
                val total = state.downloadTotalBytes
                if (total > 0L) {
                    val progress = (state.downloadBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${formatMb(state.downloadBytes)} / ${formatMb(total)} (${(progress * 100).toInt()}%)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
                }
            } else if (state.syncPhase == SyncPhase.DISPATCHING || state.syncPhase == SyncPhase.RUNNING_WORKFLOW) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)))
            }

            state.activeRunDetail?.jobs?.let { jobs ->
                Spacer(Modifier.height(12.dp))
                jobs.forEach { job ->
                    Text(
                        text = job.name,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Spacer(Modifier.height(4.dp))
                    job.steps
                        .filter { !it.name.startsWith("Post ") && it.name != "Set up job" && it.name != "Complete job" }
                        .forEach { step ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(vertical = 2.dp),
                            ) {
                                when {
                                    step.status == "completed" && step.conclusion == "success" ->
                                        Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF4CAF50)))
                                    step.status == "completed" && step.conclusion == "failure" ->
                                        Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
                                    step.status == "in_progress" ->
                                        CircularProgressIndicator(modifier = Modifier.size(10.dp), strokeWidth = 1.6.dp)
                                    else ->
                                        Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF555766)))
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = step.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (step.status == "in_progress") MaterialTheme.colorScheme.onSurface
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    Spacer(Modifier.height(6.dp))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                if (state.downloadedApkFile != null &&
                    (state.syncPhase == SyncPhase.READY_TO_INSTALL || state.syncPhase == SyncPhase.COMPLETED)
                ) {
                    Button(
                        onClick = { vm.installDownloadedApkNow() },
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(UpdaterIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("지금 설치하기")
                    }
                }
                if (state.syncPhase == SyncPhase.DISPATCHING || state.syncPhase == SyncPhase.RUNNING_WORKFLOW) {
                    state.activeRunDetail?.run?.htmlUrl?.let { url ->
                        TextButton(onClick = { ApkInstaller.openUrl(context, url) }) {
                            Text("로그 보기")
                        }
                    }
                    TextButton(onClick = { vm.cancelActiveRun() }) {
                        Text("취소", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentRunItem(
    run: WorkflowRunSummary,
    enabled: Boolean,
    onDownloadInstall: () -> Unit,
    onOpenWeb: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenWeb),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val dotColor = when {
                run.status != "completed" -> Color(0xFFFFB74D)
                run.conclusion == "success" -> Color(0xFF4CAF50)
                else -> MaterialTheme.colorScheme.error
            }
            Box(Modifier.size(10.dp).clip(CircleShape).background(dotColor))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = run.commitTitle.ifBlank { run.name },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "#${run.runNumber} · ${run.headSha} · ${run.createdAt.take(10)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (run.conclusion == "success") {
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onDownloadInstall,
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("설치", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun SettingsTokenDialog(
    initialPrefs: UpdaterPrefs,
    isVerifying: Boolean,
    errorMsg: String?,
    onDismiss: () -> Unit,
    onSave: (UpdaterPrefs) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var token by remember { mutableStateOf(initialPrefs.githubToken) }
    var owner by remember { mutableStateOf(initialPrefs.owner) }
    var repo by remember { mutableStateOf(initialPrefs.repo) }
    var upstream by remember { mutableStateOf(initialPrefs.upstreamRepo) }
    var showToken by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("GitHub 연결 설정", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "아래 버튼으로 GitHub 토큰(repo, workflow 권한 체크됨)을 발급받아 붙여넣기 한 뒤 저장을 눌러 주세요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                OutlinedButton(
                    onClick = {
                        ApkInstaller.openUrl(
                            context,
                            "https://github.com/settings/tokens/new?description=YT%20Music%20Updater&scopes=repo,workflow",
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(UpdaterIcons.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("GitHub 토큰 발급 페이지 열기")
                }

                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("GitHub Personal Access Token") },
                    placeholder = { Text("ghp_... 또는 github_pat_...") },
                    singleLine = true,
                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        Row {
                            TextButton(onClick = {
                                clipboard.getText()?.text?.let { token = it.trim() }
                            }) { Text("붙여넣기", fontSize = 11.sp) }
                            TextButton(onClick = { showToken = !showToken }) {
                                Text(if (showToken) "숨김" else "보기", fontSize = 11.sp)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = owner,
                        onValueChange = { owner = it },
                        label = { Text("소유자") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = repo,
                        onValueChange = { repo = it },
                        label = { Text("저장소") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }

                OutlinedTextField(
                    value = upstream,
                    onValueChange = { upstream = it },
                    label = { Text("원본 저장소 (Upstream)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (!errorMsg.isNullOrBlank()) {
                    Text(
                        text = errorMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        initialPrefs.copy(
                            githubToken = token.trim(),
                            owner = owner.trim(),
                            repo = repo.trim(),
                            upstreamRepo = upstream.trim(),
                        ),
                    )
                },
                enabled = !isVerifying && token.isNotBlank(),
            ) {
                if (isVerifying) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(6.dp))
                    Text("확인 중...")
                } else {
                    Text("저장 및 연결 확인")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("닫기") }
        },
    )
}

private fun formatMb(bytes: Long): String {
    return String.format(java.util.Locale.US, "%.1f MB", bytes / (1024f * 1024f))
}
