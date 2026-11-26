package com.star.prism.updater

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

data class UpdaterPrefs(
    val githubToken: String = "",
    val owner: String = DEFAULT_OWNER,
    val repo: String = DEFAULT_REPO,
    val upstreamRepo: String = DEFAULT_UPSTREAM_REPO,
    val autoInstallAfterBuild: Boolean = true,
) {
    companion object {
        const val DEFAULT_OWNER = "star123456789k"
        const val DEFAULT_REPO = "star"
        const val DEFAULT_UPSTREAM_REPO = "Yigder/Prism"
        const val TARGET_PACKAGE = "com.star.prism"
        const val SYNC_WORKFLOW_FILE = "sync-upstream.yml"
        const val BUILD_WORKFLOW_FILE = "build.yml"
    }
}

data class InstalledAppInfo(
    val versionName: String,
    val versionCode: Long,
)

object UpdaterConfigStore {
    private const val PREFS_NAME = "ytm_updater_prefs"
    private const val KEY_TOKEN = "github_token"
    private const val KEY_OWNER = "repo_owner"
    private const val KEY_REPO = "repo_name"
    private const val KEY_UPSTREAM = "upstream_repo"
    private const val KEY_AUTO_INSTALL = "auto_install"

    fun load(context: Context): UpdaterPrefs {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return UpdaterPrefs(
            githubToken = prefs.getString(KEY_TOKEN, "") ?: "",
            owner = (prefs.getString(KEY_OWNER, UpdaterPrefs.DEFAULT_OWNER) ?: UpdaterPrefs.DEFAULT_OWNER).trim()
                .ifBlank { UpdaterPrefs.DEFAULT_OWNER },
            repo = (prefs.getString(KEY_REPO, UpdaterPrefs.DEFAULT_REPO) ?: UpdaterPrefs.DEFAULT_REPO).trim()
                .ifBlank { UpdaterPrefs.DEFAULT_REPO },
            upstreamRepo = (prefs.getString(KEY_UPSTREAM, UpdaterPrefs.DEFAULT_UPSTREAM_REPO)
                ?: UpdaterPrefs.DEFAULT_UPSTREAM_REPO).trim().ifBlank { UpdaterPrefs.DEFAULT_UPSTREAM_REPO },
            autoInstallAfterBuild = prefs.getBoolean(KEY_AUTO_INSTALL, true),
        )
    }

    fun save(context: Context, value: UpdaterPrefs) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_TOKEN, value.githubToken.trim())
            .putString(KEY_OWNER, value.owner.trim().ifBlank { UpdaterPrefs.DEFAULT_OWNER })
            .putString(KEY_REPO, value.repo.trim().ifBlank { UpdaterPrefs.DEFAULT_REPO })
            .putString(KEY_UPSTREAM, value.upstreamRepo.trim().ifBlank { UpdaterPrefs.DEFAULT_UPSTREAM_REPO })
            .putBoolean(KEY_AUTO_INSTALL, value.autoInstallAfterBuild)
            .apply()
    }

    fun getInstalledYtMusic(context: Context): InstalledAppInfo? {
        return try {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(UpdaterPrefs.TARGET_PACKAGE, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(UpdaterPrefs.TARGET_PACKAGE, 0)
            }
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            InstalledAppInfo(
                versionName = info.versionName ?: "?",
                versionCode = code,
            )
        } catch (_: Exception) {
            null
        }
    }
}
