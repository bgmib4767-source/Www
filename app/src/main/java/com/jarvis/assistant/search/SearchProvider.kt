package com.jarvis.assistant.search

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import com.jarvis.assistant.data.SearchApiProvider
import com.jarvis.assistant.data.SearchResponse
import com.jarvis.assistant.data.SearchResultItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

interface SearchProvider {
    suspend fun search(query: String, maxResults: Int = 5): Result<SearchResponse>
}

class TavilySearchProvider(
    private val httpClient: OkHttpClient,
    private val apiKey: String
) : SearchProvider {

    override suspend fun search(query: String, maxResults: Int): Result<SearchResponse> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject().apply {
                    put("query", query)
                    put("search_depth", "basic")
                    put("include_answer", true)
                    put("max_results", maxResults.coerceIn(1, 8))
                }
                val body = payload.toString().toRequestBody("application/json".toMediaType())
                val request = Request.Builder()
                    .url("https://api.tavily.com/search")
                    .addHeader("Authorization", "Bearer $apiKey")
                    .addHeader("Content-Type", "application/json")
                    .post(body)
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val msg = when (response.code) {
                            401, 403 -> "Tavily API key is invalid or unauthorized."
                            429 -> "Tavily search rate limit exceeded."
                            else -> "Tavily search failed (HTTP ${response.code})."
                        }
                        error(msg)
                    }
                    val json = JSONObject(raw)
                    val answer = json.optString("answer", "").takeIf { it.isNotBlank() }
                    val items = mutableListOf<SearchResultItem>()
                    val arr = json.optJSONArray("results")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val title = obj.optString("title", "").trim()
                            val url = obj.optString("url", "").trim()
                            val content = obj.optString("content", "").trim()
                            if (title.isNotEmpty() || url.isNotEmpty()) {
                                items.add(SearchResultItem(title = title, url = url, snippet = content))
                            }
                        }
                    }
                    SearchResponse(
                        query = query,
                        providerName = "Tavily Search",
                        answerSummary = answer,
                        results = items
                    )
                }
            }
        }
}

class BraveSearchProvider(
    private val httpClient: OkHttpClient,
    private val apiKey: String
) : SearchProvider {

    override suspend fun search(query: String, maxResults: Int): Result<SearchResponse> =
        withContext(Dispatchers.IO) {
            runCatching {
                val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
                val url = "https://api.search.brave.com/res/v1/web/search?q=$encoded&count=${maxResults.coerceIn(1, 8)}"
                val request = Request.Builder()
                    .url(url)
                    .addHeader("Accept", "application/json")
                    .addHeader("X-Subscription-Token", apiKey)
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val msg = when (response.code) {
                            401, 403 -> "Brave Search API key is invalid or unauthorized."
                            429 -> "Brave Search rate limit exceeded."
                            else -> "Brave Search failed (HTTP ${response.code})."
                        }
                        error(msg)
                    }
                    val json = JSONObject(raw)
                    val webResults = json.optJSONObject("web")?.optJSONArray("results")
                    val items = mutableListOf<SearchResultItem>()
                    if (webResults != null) {
                        for (i in 0 until webResults.length()) {
                            val obj = webResults.optJSONObject(i) ?: continue
                            val title = obj.optString("title", "").trim()
                            val itemUrl = obj.optString("url", "").trim()
                            val desc = obj.optString("description", "").trim()
                            if (title.isNotEmpty() || itemUrl.isNotEmpty()) {
                                items.add(SearchResultItem(title = title, url = itemUrl, snippet = desc))
                            }
                        }
                    }
                    SearchResponse(
                        query = query,
                        providerName = "Brave Search",
                        answerSummary = null,
                        results = items
                    )
                }
            }
        }
}

class SearchRouter(
    private val context: Context,
    private val httpClient: OkHttpClient
) {
    fun isInternetAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun openGoogleSearch(query: String): Result<String> {
        if (!isInternetAvailable()) {
            return Result.failure(IllegalStateException("No internet connection available for Google Search."))
        }
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
        val searchUrl = "https://www.google.com/search?q=$encoded"
        return openUrlInBrowser(searchUrl).map {
            "Opened Google Search for \"$query\"."
        }
    }

    fun openYouTubeSearch(query: String): Result<String> {
        if (!isInternetAvailable()) {
            return Result.failure(IllegalStateException("No internet connection available for YouTube Search."))
        }
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
        val ytUri = Uri.parse("https://www.youtube.com/results?search_query=$encoded")
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, ytUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Opened YouTube search for \"$query\"."
        }
    }

    fun openUrlInBrowser(rawUrl: String): Result<String> {
        return runCatching {
            val normalized = normalizeSafeUrl(rawUrl)
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Opened $normalized"
        }
    }

    suspend fun performWebSearch(
        query: String,
        provider: SearchApiProvider,
        apiKey: String
    ): Result<SearchResponse> {
        if (!isInternetAvailable()) {
            return Result.failure(IllegalStateException("No internet connection. Please connect to Wi-Fi or mobile data."))
        }
        val trimmedKey = apiKey.trim()
        if (provider == SearchApiProvider.NONE_FALLBACK || trimmedKey.isEmpty()) {
            return openGoogleSearch(query).map {
                SearchResponse(
                    query = query,
                    providerName = "Google Search (Browser Fallback)",
                    answerSummary = null,
                    results = emptyList(),
                    openedInBrowser = true
                )
            }
        }

        val searchProvider: SearchProvider = when (provider) {
            SearchApiProvider.TAVILY -> TavilySearchProvider(httpClient, trimmedKey)
            SearchApiProvider.BRAVE -> BraveSearchProvider(httpClient, trimmedKey)
            SearchApiProvider.NONE_FALLBACK -> error("Unreachable")
        }
        return searchProvider.search(query)
    }

    suspend fun testSearchConnection(provider: SearchApiProvider, apiKey: String): Result<String> {
        if (!isInternetAvailable()) {
            return Result.failure(IllegalStateException("No internet connection."))
        }
        if (provider == SearchApiProvider.NONE_FALLBACK) {
            return Result.success("Google Search fallback is ready (no API key required).")
        }
        if (apiKey.isBlank()) {
            return Result.failure(IllegalArgumentException("Please enter a Search API key first."))
        }
        return performWebSearch("Android latest news", provider, apiKey).map { res ->
            "${res.providerName} connected (${res.results.size} live results returned)."
        }
    }

    companion object {
        fun normalizeSafeUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            require(trimmed.isNotEmpty()) { "URL cannot be empty." }
            val lower = trimmed.lowercase()
            require(!lower.startsWith("javascript:") && !lower.startsWith("file:") && !lower.startsWith("content:")) {
                "Blocked unsafe URL scheme."
            }
            return if (lower.startsWith("http://") || lower.startsWith("https://")) {
                trimmed
            } else {
                "https://$trimmed"
            }
        }
    }
}
