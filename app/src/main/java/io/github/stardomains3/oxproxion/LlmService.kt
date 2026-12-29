package io.github.stardomains3.oxproxion

import android.util.Log
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds


class LlmService(
    private val httpClient: HttpClient,
    private val baseUrl: String
) {

    companion object {
        private const val SUGGESTION_TIMEOUT_MS = 15_000L
        private const val TAG = "LlmService"
        private const val DEFAULT_TITLE_MODEL = "google/gemma-4-26b-a4b-it"

        // Hard cap so a rambling model can't produce a giant title
        private const val MAX_TITLE_CHARS = 80
    }

    suspend fun getSuggestedChatTitle(
        chatContent: String,
        apiKey: String,
        modelId: String,
        endpoint: String,
        lanReasoning: LanReasoningParams = LanReasoningParams(),
        reasoning: Reasoning? = null,
        maxTokens: Int = 40,
        timeoutMs: Long = SUGGESTION_TIMEOUT_MS,
        client: HttpClient? = null,
        executeLanRequest: (suspend (suspend (markConnected: () -> Unit) -> HttpResponse) -> HttpResponse)? = null
    ): String? {
        val prompt = buildString {
            append("Respond with ONLY a 1-8 word title summarizing the topic of this conversation excerpt. ")
            append("No quotes, no Markdown, no explanation — just the title.\n\n")
            append("The excerpt shows the opening and most recent messages of the chat. ")
            append("It may be truncated or partial — infer the overall topic from what is present.\n\n")
            append("Conversation excerpt:\n")
            append(chatContent)
            append("\nEnd of excerpt.")
        }

        val messages = listOf(
            FlexibleMessage(role = "user", content = JsonPrimitive(prompt))
        )

        val chatRequest = ChatRequest(
            model = modelId,
            messages = messages,
            max_tokens = maxTokens,
            temperature = 0.1,
            stream = false,
            reasoning = reasoning,
            reasoningEffort = lanReasoning.reasoningEffort,
            enableThinking = lanReasoning.enableThinking,
            chatTemplateKwargs = lanReasoning.chatTemplateKwargs
        )
        val activeClient = client ?: httpClient

        // Each HTTP attempt gets its own timeout budget so WireGuard bring-up doesn't eat into it.
        suspend fun doPost(markConnected: () -> Unit): HttpResponse =
            withTimeout(timeoutMs.milliseconds) {
                activeClient.post(endpoint) {
                    applyOptionalBearer(apiKey)
                    contentType(ContentType.Application.Json)
                    setBody(chatRequest)
                }.also { markConnected() }

            }

        return try {
            val response = if (executeLanRequest != null) {
                executeLanRequest { markConnected -> doPost(markConnected) }
            } else {
                doPost {}
            }

            if (!response.status.isSuccess()) {
                val errorBody = try { response.bodyAsText() } catch (ex: Exception) { "No details available" }
                Log.w(TAG, "Title suggestion failed: ${response.status.value} - $errorBody")
                return null
            }

            val chatResponse = response.body<ChatResponse>()
            val message = chatResponse.choices.firstOrNull()?.message ?: return "Untitled Chat"
            val content = message.content ?: return "Untitled Chat"

            val trimmed = content.trim()
                .removeSurrounding("\"")
                .removeSurrounding("'")
                .trim()

            if (trimmed.isBlank()) return "Untitled Chat"

            if (trimmed.length > MAX_TITLE_CHARS) {
                trimmed.take(MAX_TITLE_CHARS).trimEnd()
            } else {
                trimmed
            }
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "Title suggestion timed out.")
            null
        } catch (e: CancellationException) {
            throw e // Don't swallow coroutine cancellation
        } catch (e: Exception) {
            val errorMsg = when (e) {
                is SocketTimeoutException -> "Title suggestion timed out."
                is ClientRequestException -> "Title suggestion client error ${e.response.status.value}."
                is ServerResponseException -> "Title suggestion server error ${e.response.status.value}."
                is IOException -> "Title suggestion network error."
                else -> "Title suggestion error: ${e.localizedMessage ?: "Unknown"}"
            }
            Log.w(TAG, errorMsg)
            null
        }
    }
    private fun HttpRequestBuilder.applyOptionalBearer(apiKey: String?) {
        val key = apiKey?.trim().orEmpty()
        if (key.isNotEmpty() && key != "any-non-empty-string") {
            header(HttpHeaders.Authorization, "Bearer $key")
        }
    }

    suspend fun getRemainingCredits(apiKey: String): Double? {
        if (apiKey.isBlank()) {
            // Log.e(TAG, "API key is blank. Cannot fetch credits.")
            return null
        }
        try {
            val response = httpClient.get("https://openrouter.ai/api/v1/credits") {
                header("Authorization", "Bearer $apiKey")
            }

            if (!response.status.isSuccess()) {
                val errorBody = try { response.bodyAsText() } catch (ex: Exception) { "No details" }
                //  Log.e(TAG, "API Error getting credits: ${response.status} - $errorBody")
                return null
            }

            val creditsResponse = response.body<CreditsResponse>()
            return creditsResponse.data.totalCredits - creditsResponse.data.totalUsage
        } catch (e: Exception) {
            // Log.e(TAG, "Failed to fetch credits", e)
            return null
        }
    }
}
