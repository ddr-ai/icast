package com.example.network

import com.example.data.model.DeveloperConfig
import com.example.data.model.GitHubActionsRunInfo
import com.example.data.model.GitHubReleaseInfo
import com.example.data.model.ReleaseAsset
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path

@JsonClass(generateAdapter = true)
data class GitHubAssetDto(
    val name: String = "",
    @Json(name = "browser_download_url") val browserDownloadUrl: String = "",
    val size: Long = 0L,
    @Json(name = "content_type") val contentType: String = "application/octet-stream"
)

@JsonClass(generateAdapter = true)
data class GitHubReleaseDto(
    @Json(name = "tag_name") val tagName: String = "",
    val name: String? = null,
    val body: String? = null,
    @Json(name = "published_at") val publishedAt: String? = null,
    @Json(name = "html_url") val htmlUrl: String = "",
    val prerelease: Boolean = false,
    val assets: List<GitHubAssetDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class GitHubWorkflowRunDto(
    val id: Long = 0L,
    val name: String? = null,
    val status: String = "",
    val conclusion: String? = null,
    @Json(name = "head_branch") val headBranch: String? = null,
    @Json(name = "created_at") val createdAt: String? = null,
    @Json(name = "html_url") val htmlUrl: String = ""
)

@JsonClass(generateAdapter = true)
data class GitHubWorkflowRunsResponseDto(
    @Json(name = "workflow_runs") val workflowRuns: List<GitHubWorkflowRunDto> = emptyList()
)

interface GitHubApi {
    @GET("repos/{owner}/{repo}/releases/latest")
    suspend fun getLatestRelease(
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Header("Accept") accept: String = "application/vnd.github+json"
    ): GitHubReleaseDto

    @GET("repos/{owner}/{repo}/releases")
    suspend fun getReleases(
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Header("Accept") accept: String = "application/vnd.github+json"
    ): List<GitHubReleaseDto>

    @GET("repos/{owner}/{repo}/actions/runs?per_page=5")
    suspend fun getWorkflowRuns(
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Header("Accept") accept: String = "application/vnd.github+json"
    ): GitHubWorkflowRunsResponseDto
}

class GitHubReleaseRepository {
    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val client = OkHttpClient.Builder().build()

    private val api: GitHubApi = Retrofit.Builder()
        .baseUrl("https://api.github.com/")
        .client(client)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(GitHubApi::class.java)

    suspend fun fetchLatestRelease(ownerRepo: String): Result<GitHubReleaseInfo> {
        return runCatching {
            val parts = ownerRepo.trim().split("/")
            require(parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                "Enter repository in owner/repo format"
            }
            val dto = try {
                api.getLatestRelease(parts[0], parts[1])
            } catch (_: Exception) {
                val list = api.getReleases(parts[0], parts[1])
                list.firstOrNull() ?: throw IllegalStateException("No releases found for $ownerRepo")
            }
            GitHubReleaseInfo(
                tagName = dto.tagName,
                title = dto.name?.takeIf { it.isNotBlank() } ?: dto.tagName,
                notes = dto.body?.takeIf { it.isNotBlank() } ?: "No release notes provided.",
                publishedAt = dto.publishedAt ?: "",
                htmlUrl = dto.htmlUrl,
                isPrerelease = dto.prerelease,
                assets = dto.assets.map {
                    ReleaseAsset(
                        name = it.name,
                        downloadUrl = it.browserDownloadUrl,
                        sizeBytes = it.size,
                        contentType = it.contentType
                    )
                }
            )
        }
    }

    suspend fun fetchWorkflowRuns(ownerRepo: String): Result<List<GitHubActionsRunInfo>> {
        return runCatching {
            val parts = ownerRepo.trim().split("/")
            require(parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                "Enter repository in owner/repo format"
            }
            val resp = api.getWorkflowRuns(parts[0], parts[1])
            resp.workflowRuns.map { run ->
                GitHubActionsRunInfo(
                    id = run.id,
                    name = run.name?.takeIf { it.isNotBlank() } ?: "Workflow #${run.id}",
                    status = run.status,
                    conclusion = run.conclusion ?: run.status,
                    headBranch = run.headBranch ?: "main",
                    createdAt = run.createdAt ?: "",
                    htmlUrl = run.htmlUrl
                )
            }
        }
    }

    fun buildAltStoreSourceJson(config: DeveloperConfig, release: GitHubReleaseInfo?): String =
        buildIpaRepoSourceJson(config, release)

    fun buildIpaRepoSourceJson(config: DeveloperConfig, release: GitHubReleaseInfo?): String {
        val version = release?.tagName
            ?.removePrefix("ios-v")
            ?.removePrefix("v")
            ?.ifBlank { "1.0.0" } ?: "1.0.0"
        val ipaAsset = release?.assets?.firstOrNull { it.name.endsWith(".ipa", ignoreCase = true) }
        val downloadUrl = ipaAsset?.downloadUrl
            ?: "https://github.com/${config.githubOwnerRepo}/releases/latest"
        val size = ipaAsset?.sizeBytes?.takeIf { it > 0 } ?: 18432000L
        val date = release?.publishedAt?.take(10)?.ifBlank { "2026-12-12" } ?: "2026-12-12"
        val notes = (release?.notes ?: "Unsigned iOS IPA compatible with ESign, FlareStore, Feather, Scarlet, Sideloadly, and AltStore.")
            .replace("\"", "'")
            .replace("\n", "\\n")
            .take(280)

        return """
            {
              "name": "${config.altStoreSourceTitle}",
              "identifier": "${config.altStoreBundleId}.source",
              "sourceURL": "http://${NetworkUtils.getLocalIpv4Address()}:${config.receiverPort}/source.json",
              "apps": [
                {
                  "name": "BeamCast Companion",
                  "bundleIdentifier": "${config.altStoreBundleId}",
                  "developerName": "BeamCast Releases",
                  "subtitle": "Web video browser & Chromecast/AirPlay caster",
                  "localizedDescription": "Unified companion mobile web video browser and receiver controller with adaptive bitrate and subtitle streaming.",
                  "tintColor": "#38BDF8",
                  "versions": [
                    {
                      "version": "$version",
                      "date": "$date",
                      "localizedDescription": "$notes",
                      "downloadURL": "$downloadUrl",
                      "size": $size
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
    }
}
