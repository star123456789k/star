package com.star.prism.updater

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

data class UpstreamInfo(
    val latestTag: String,
    val recentTags: List<String>,
    val releaseNotes: String?,
    val publishedAt: String?,
)

data class RepoStatus(
    val mainVersionName: String?,
    val latestReleaseTag: String?,
    val latestReleaseApkAssetId: Long?,
    val latestReleaseApkSize: Long,
    val latestReleaseName: String?,
    val recentRuns: List<WorkflowRunSummary>,
)

data class WorkflowRunSummary(
    val id: Long,
    val runNumber: Long,
    val name: String,
    val status: String,
    val conclusion: String?,
    val createdAt: String,
    val headSha: String,
    val commitTitle: String,
    val htmlUrl: String,
)

data class RunStepInfo(
    val name: String,
    val status: String,
    val conclusion: String?,
)

data class RunJobInfo(
    val id: Long,
    val name: String,
    val status: String,
    val conclusion: String?,
    val steps: List<RunStepInfo>,
)

data class RunDetail(
    val run: WorkflowRunSummary,
    val jobs: List<RunJobInfo>,
)

sealed interface DownloadSource {
    data class ReleaseAsset(val assetId: Long, val totalBytes: Long, val label: String) : DownloadSource
    data class WorkflowArtifactZip(val artifactId: Long, val totalBytes: Long, val label: String) : DownloadSource
}

object GitHubClient {

    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    private val apiHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    // followRedirects(false) so cross-host redirects never leak Authorization header to Azure/S3
    private val downloadHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    fun compareVersions(a: String?, b: String?): Int {
        val partsA = normalizeVersionParts(a)
        val partsB = normalizeVersionParts(b)
        if (partsA.isEmpty() && partsB.isEmpty()) return 0
        if (partsA.isEmpty()) return -1
        if (partsB.isEmpty()) return 1
        val maxLen = maxOf(partsA.size, partsB.size)
        for (i in 0 until maxLen) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    fun normalizeVersionString(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.trim()
            .removePrefix("ytm-")
            .removePrefix("YTM-")
            .removePrefix("v")
            .removePrefix("V")
            .trim()
    }

    private fun normalizeVersionParts(raw: String?): List<Int> {
        val clean = normalizeVersionString(raw)
        if (clean.isEmpty()) return emptyList()
        return Regex("\\d+").findAll(clean).mapNotNull { it.value.toIntOrNull() }.toList()
    }

    private fun Request.Builder.withGitHubHeaders(token: String, accept: String = "application/vnd.github+json"): Request.Builder {
        header("Accept", accept)
        header("User-Agent", "YtmUpdater-Android")
        header("X-GitHub-Api-Version", "2022-11-28")
        if (token.isNotBlank()) {
            header("Authorization", "Bearer ${token.trim()}")
        }
        return this
    }

    suspend fun fetchUpstreamInfo(upstreamRepo: String, token: String): UpstreamInfo = withContext(Dispatchers.IO) {
        val tagsReq = Request.Builder()
            .url("https://api.github.com/repos/$upstreamRepo/tags?per_page=15")
            .withGitHubHeaders(token)
            .build()

        val tagsList = mutableListOf<String>()
        apiHttp.newCall(tagsReq).execute().use { resp ->
            val body = resp.body.string()
            if (resp.isSuccessful) {
                val arr = JSONArray(body)
                for (i in 0 until arr.length()) {
                    val name = arr.optJSONObject(i)?.optString("name").orEmpty()
                    if (name.isNotBlank()) tagsList.add(name)
                }
            } else if (resp.code == 401 && token.isNotBlank()) {
                // Retry unauthenticated if user entered invalid token while reading public upstream
                val retryReq = Request.Builder()
                    .url("https://api.github.com/repos/$upstreamRepo/tags?per_page=15")
                    .withGitHubHeaders("")
                    .build()
                apiHttp.newCall(retryReq).execute().use { retryResp ->
                    if (!retryResp.isSuccessful) {
                        throw IOException("공식 저장소 태그 조회 실패 (HTTP ${retryResp.code})")
                    }
                    val arr = JSONArray(retryResp.body.string())
                    for (i in 0 until arr.length()) {
                        val name = arr.optJSONObject(i)?.optString("name").orEmpty()
                        if (name.isNotBlank()) tagsList.add(name)
                    }
                }
            } else {
                throw IOException("공식 저장소 태그 조회 실패 (HTTP ${resp.code}): ${body.take(120)}")
            }
        }

        val sortedTags = tagsList.sortedWith { a, b -> compareVersions(b, a) }

        var releaseNotes: String? = null
        var publishedAt: String? = null
        var releaseTag: String? = null

        val relReq = Request.Builder()
            .url("https://api.github.com/repos/$upstreamRepo/releases/latest")
            .withGitHubHeaders(token)
            .build()
        runCatching {
            apiHttp.newCall(relReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body.string())
                    releaseTag = json.optString("tag_name").takeIf { it.isNotBlank() }
                    releaseNotes = json.optString("body").takeIf { it.isNotBlank() }
                    publishedAt = json.optString("published_at").takeIf { it.isNotBlank() }
                }
            }
        }

        val latest = listOfNotNull(sortedTags.firstOrNull(), releaseTag)
            .maxWithOrNull { a, b -> compareVersions(a, b) }
            ?: throw IOException("공식 저장소에서 버전 태그를 찾지 못했습니다.")

        UpstreamInfo(
            latestTag = latest,
            recentTags = sortedTags.take(10),
            releaseNotes = releaseNotes,
            publishedAt = publishedAt,
        )
    }

    suspend fun verifyToken(owner: String, repo: String, token: String): String = withContext(Dispatchers.IO) {
        if (token.isBlank()) throw IOException("GitHub 토큰을 입력해 주세요.")
        val req = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo")
            .withGitHubHeaders(token)
            .build()
        apiHttp.newCall(req).execute().use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) {
                throw IOException("저장소 연결 실패 (HTTP ${resp.code}): 토큰 권한(repo, workflow)과 저장소 이름을 확인하세요.")
            }
            val json = JSONObject(body)
            val fullName = json.optString("full_name", "$owner/$repo")
            val perms = json.optJSONObject("permissions")
            val canPush = perms?.optBoolean("push", false) ?: false
            if (!canPush) {
                throw IOException("$fullName 쓰기(push/workflow) 권한이 없습니다. 토큰에 repo, workflow 권한이 포함되어야 합니다.")
            }
            fullName
        }
    }

    suspend fun fetchRepoStatus(owner: String, repo: String, token: String): RepoStatus = withContext(Dispatchers.IO) {
        if (token.isBlank()) throw IOException("GitHub 토큰 설정이 필요합니다.")

        // 1. Read app/build.gradle.kts versionName directly from main branch
        var mainVersion: String? = null
        runCatching {
            val gradleReq = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/contents/app/build.gradle.kts?ref=main")
                .withGitHubHeaders(token, accept = "application/vnd.github.raw")
                .build()
            apiHttp.newCall(gradleReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val content = resp.body.string()
                    mainVersion = Regex("""versionName\s*=\s*"([^"]+)"""")
                        .find(content)?.groupValues?.getOrNull(1)
                } else if (resp.code == 401 || resp.code == 403 || resp.code == 404) {
                    throw IOException("내 저장소($owner/$repo) 접근 실패 (HTTP ${resp.code})")
                }
            }
        }.onFailure { if (it.message?.contains("접근 실패") == true) throw it }

        // 2. Check latest published GitHub Release (synced APK releases)
        var latestRelTag: String? = null
        var latestRelName: String? = null
        var assetId: Long? = null
        var assetSize: Long = 0L

        val relReq = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo/releases?per_page=10")
            .withGitHubHeaders(token)
            .build()
        apiHttp.newCall(relReq).execute().use { resp ->
            if (resp.isSuccessful) {
                val arr = JSONArray(resp.body.string())
                for (i in 0 until arr.length()) {
                    val rel = arr.optJSONObject(i) ?: continue
                    val tag = rel.optString("tag_name")
                    if (tag.contains("updater", ignoreCase = true)) continue
                    val assets = rel.optJSONArray("assets") ?: continue
                    for (j in 0 until assets.length()) {
                        val a = assets.optJSONObject(j) ?: continue
                        val name = a.optString("name")
                        if (name.endsWith(".apk")) {
                            latestRelTag = tag
                            latestRelName = rel.optString("name").ifBlank { tag }
                            assetId = a.optLong("id")
                            assetSize = a.optLong("size", 0L)
                            break
                        }
                    }
                    if (assetId != null) break
                }
            } else if (resp.code == 401) {
                throw IOException("GitHub 토큰이 유효하지 않습니다 (HTTP 401)")
            }
        }

        // 3. Recent workflow runs (excluding updater-only builds)
        val runs = mutableListOf<WorkflowRunSummary>()
        val runsReq = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo/actions/runs?per_page=15")
            .withGitHubHeaders(token)
            .build()
        apiHttp.newCall(runsReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("Actions 목록 조회 실패 (HTTP ${resp.code})")
            }
            val arr = JSONObject(resp.body.string()).optJSONArray("workflow_runs") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val path = r.optString("path")
                if (path.endsWith("build-updater.yml")) continue
                runs.add(parseRunSummary(r))
                if (runs.size >= 6) break
            }
        }

        RepoStatus(
            mainVersionName = mainVersion,
            latestReleaseTag = latestRelTag,
            latestReleaseApkAssetId = assetId,
            latestReleaseApkSize = assetSize,
            latestReleaseName = latestRelName,
            recentRuns = runs,
        )
    }

    suspend fun dispatchSyncWorkflow(
        owner: String,
        repo: String,
        token: String,
        targetTag: String?,
        forceBuild: Boolean,
    ): Unit = withContext(Dispatchers.IO) {
        val inputs = JSONObject().apply {
            if (!targetTag.isNullOrBlank()) put("target_tag", targetTag.trim())
            put("force_build", forceBuild)
        }
        val payload = JSONObject().apply {
            put("ref", "main")
            put("inputs", inputs)
        }
        val req = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo/actions/workflows/${UpdaterPrefs.SYNC_WORKFLOW_FILE}/dispatches")
            .withGitHubHeaders(token)
            .post(payload.toString().toRequestBody(JSON_TYPE))
            .build()
        apiHttp.newCall(req).execute().use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) {
                throw IOException("워크플로우 실행 요청 실패 (HTTP ${resp.code}): ${body.take(150)}")
            }
        }
    }

    suspend fun findDispatchedSyncRun(
        owner: String,
        repo: String,
        token: String,
        sinceEpochMs: Long,
    ): WorkflowRunSummary? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo/actions/workflows/${UpdaterPrefs.SYNC_WORKFLOW_FILE}/runs?event=workflow_dispatch&per_page=5")
            .withGitHubHeaders(token)
            .build()
        apiHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            val arr = JSONObject(resp.body.string()).optJSONArray("workflow_runs") ?: return@withContext null
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val createdIso = r.optString("created_at")
                val createdMs = runCatching { Instant.parse(createdIso).toEpochMilli() }.getOrDefault(0L)
                if (createdMs >= sinceEpochMs - 15_000L) {
                    return@withContext parseRunSummary(r)
                }
            }
            null
        }
    }

    suspend fun fetchRunDetail(
        owner: String,
        repo: String,
        token: String,
        runId: Long,
    ): RunDetail = withContext(Dispatchers.IO) {
        val runReq = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo/actions/runs/$runId")
            .withGitHubHeaders(token)
            .build()
        val runSummary = apiHttp.newCall(runReq).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("실행 상태 조회 실패 (HTTP ${resp.code})")
            parseRunSummary(JSONObject(resp.body.string()))
        }

        val jobsReq = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo/actions/runs/$runId/jobs")
            .withGitHubHeaders(token)
            .build()
        val jobsList = mutableListOf<RunJobInfo>()
        apiHttp.newCall(jobsReq).execute().use { resp ->
            if (resp.isSuccessful) {
                val jobsArr = JSONObject(resp.body.string()).optJSONArray("jobs") ?: JSONArray()
                for (i in 0 until jobsArr.length()) {
                    val j = jobsArr.optJSONObject(i) ?: continue
                    val stepsArr = j.optJSONArray("steps") ?: JSONArray()
                    val steps = mutableListOf<RunStepInfo>()
                    for (s in 0 until stepsArr.length()) {
                        val st = stepsArr.optJSONObject(s) ?: continue
                        steps.add(
                            RunStepInfo(
                                name = st.optString("name"),
                                status = st.optString("status"),
                                conclusion = st.optString("conclusion").takeIf { it.isNotBlank() && it != "null" },
                            ),
                        )
                    }
                    jobsList.add(
                        RunJobInfo(
                            id = j.optLong("id"),
                            name = j.optString("name"),
                            status = j.optString("status"),
                            conclusion = j.optString("conclusion").takeIf { it.isNotBlank() && it != "null" },
                            steps = steps,
                        ),
                    )
                }
            }
        }
        RunDetail(run = runSummary, jobs = jobsList)
    }

    suspend fun cancelRun(owner: String, repo: String, token: String, runId: Long) = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo/actions/runs/$runId/cancel")
            .withGitHubHeaders(token)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        runCatching { apiHttp.newCall(req).execute().close() }
    }

    suspend fun findDownloadSourceForRun(
        owner: String,
        repo: String,
        token: String,
        runId: Long,
    ): DownloadSource? = withContext(Dispatchers.IO) {
        val artReq = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo/actions/runs/$runId/artifacts")
            .withGitHubHeaders(token)
            .build()
        apiHttp.newCall(artReq).execute().use { resp ->
            if (resp.isSuccessful) {
                val arr = JSONObject(resp.body.string()).optJSONArray("artifacts") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    if (!a.optBoolean("expired", false) && a.optString("name") == "prism-release-apk") {
                        return@withContext DownloadSource.WorkflowArtifactZip(
                            artifactId = a.optLong("id"),
                            totalBytes = a.optLong("size_in_bytes", 0L),
                            label = "Actions 아티팩트",
                        )
                    }
                }
            }
        }
        null
    }

    suspend fun downloadApk(
        owner: String,
        repo: String,
        token: String,
        source: DownloadSource,
        destApkFile: File,
        onProgress: (Long, Long) -> Unit,
    ): Unit = withContext(Dispatchers.IO) {
        destApkFile.parentFile?.mkdirs()
        val tempFile = File(destApkFile.parentFile, "${destApkFile.name}.download")
        if (tempFile.exists()) tempFile.delete()

        val (apiUrl, acceptHeader, expectedTotal) = when (source) {
            is DownloadSource.ReleaseAsset -> Triple(
                "https://api.github.com/repos/$owner/$repo/releases/assets/${source.assetId}",
                "application/octet-stream",
                source.totalBytes,
            )
            is DownloadSource.WorkflowArtifactZip -> Triple(
                "https://api.github.com/repos/$owner/$repo/actions/artifacts/${source.artifactId}/zip",
                "application/vnd.github+json",
                source.totalBytes,
            )
        }

        // Step 1: Request GitHub API with token and capture 302 redirect URL
        val firstReq = Request.Builder()
            .url(apiUrl)
            .withGitHubHeaders(token, accept = acceptHeader)
            .build()

        var redirectUrl: String? = null
        downloadHttp.newCall(firstReq).execute().use { resp ->
            if (resp.code in 300..399) {
                redirectUrl = resp.header("Location")
            } else if (resp.isSuccessful) {
                streamBodyToFile(resp.body, expectedTotal, tempFile, onProgress)
            } else {
                val err = runCatching { resp.body.string() }.getOrDefault("")
                throw IOException("다운로드 요청 실패 (HTTP ${resp.code}): ${err.take(120)}")
            }
        }

        // Step 2: Follow pre-signed redirect WITHOUT Authorization header
        if (redirectUrl != null) {
            val cdnClient = downloadHttp.newBuilder().followRedirects(true).build()
            val cdnReq = Request.Builder()
                .url(redirectUrl!!)
                .header("User-Agent", "YtmUpdater-Android")
                .build()
            cdnClient.newCall(cdnReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("CDN 다운로드 실패 (HTTP ${resp.code})")
                }
                streamBodyToFile(resp.body, expectedTotal, tempFile, onProgress)
            }
        }

        if (!tempFile.exists() || tempFile.length() < 1024L) {
            throw IOException("다운로드된 파일이 비어 있거나 손상되었습니다.")
        }

        when (source) {
            is DownloadSource.ReleaseAsset -> {
                if (destApkFile.exists()) destApkFile.delete()
                if (!tempFile.renameTo(destApkFile)) {
                    tempFile.copyTo(destApkFile, overwrite = true)
                    tempFile.delete()
                }
            }
            is DownloadSource.WorkflowArtifactZip -> {
                var extracted = false
                ZipInputStream(tempFile.inputStream().buffered()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                            FileOutputStream(destApkFile).use { fos ->
                                zis.copyTo(fos)
                            }
                            extracted = true
                            break
                        }
                        entry = zis.nextEntry
                    }
                }
                tempFile.delete()
                if (!extracted || !destApkFile.exists()) {
                    throw IOException("아티팩트 압축 파일 안에서 APK를 찾을 수 없습니다.")
                }
            }
        }
    }

    private fun streamBodyToFile(
        body: okhttp3.ResponseBody,
        fallbackTotal: Long,
        outFile: File,
        onProgress: (Long, Long) -> Unit,
    ) {
        val total = body.contentLength().takeIf { it > 0L } ?: fallbackTotal
        var downloaded = 0L
        val buffer = ByteArray(16 * 1024)
        body.byteStream().use { input ->
            FileOutputStream(outFile).use { output ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    downloaded += read
                    onProgress(downloaded, total)
                }
            }
        }
    }

    private fun parseRunSummary(r: JSONObject): WorkflowRunSummary {
        val commitMsg = r.optJSONObject("head_commit")?.optString("message").orEmpty()
            .lineSequence().firstOrNull().orEmpty().ifBlank { r.optString("display_title") }
        return WorkflowRunSummary(
            id = r.optLong("id"),
            runNumber = r.optLong("run_number"),
            name = r.optString("name"),
            status = r.optString("status"),
            conclusion = r.optString("conclusion").takeIf { it.isNotBlank() && it != "null" },
            createdAt = r.optString("created_at"),
            headSha = r.optString("head_sha").take(7),
            commitTitle = commitMsg,
            htmlUrl = r.optString("html_url"),
        )
    }
}
