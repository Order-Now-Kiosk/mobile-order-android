package app.ordernow.core.net

import app.ordernow.core.model.Tokens
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject

private val RETRY_AFTER_MS = listOf(1_000L, 3_000L)

/**
 * 계약대로 요청 하나를 보낸다. 끊기거나 서버 잘못이면 같은 Idempotency-Key 로 1초, 3초 뒤 다시 보낸다.
 * 그래서 같은 일이 두 번 되지 않는다
 */
class ApiClient(
    private val connect: suspend () -> Transport,
    vault: TokenVault,
    private val version: String,
    private val installationId: String,
    now: () -> Long = System::currentTimeMillis,
) {
    val tokens = TokenKeeper(vault, now, ::startGuest, ::refresh)

    suspend fun transport() = connect()

    suspend fun send(method: String, path: String, body: JsonElement? = null, key: String = newId("key")): JsonElement? {
        val token = tokens.access()
        return try {
            attempt(method, path, body, key, token)
        } catch (e: ApiException) {
            if (e.code != "UNAUTHENTICATED") throw e
            attempt(method, path, body, key, tokens.access(rejected = token))
        }
    }

    private suspend fun attempt(method: String, path: String, body: JsonElement?, key: String, token: String?): JsonElement? {
        val headers = buildMap {
            put("x-client", "android/$version")
            if (token != null) put("authorization", "Bearer $token")
            if (method != "GET") put("idempotency-key", key)
        }
        var tries = 0
        while (true) {
            val problem = try {
                val response = connect().send(Request(method, path, headers, body))
                if (response.status in 200..299) return response.body
                errorOf(response)
            } catch (e: IOException) {
                ApiException.offline()
            }
            val wait = when {
                problem.temporary -> RETRY_AFTER_MS.getOrNull(tries)
                problem.code == "RATE_LIMITED" && tries == 0 -> (problem.error.retryAfterSec ?: 1) * 1_000L
                else -> null
            } ?: throw problem
            tries++
            delay(wait)
        }
    }

    private suspend fun startGuest(): Tokens = attempt("POST", "/v1/auth/guest", buildJsonObject {
        put("installationId", installationId)
        put("platform", "ANDROID")
    }, newId("key"), null).read()

    private suspend fun refresh(refreshToken: String): Tokens =
        attempt("POST", "/v1/auth/refresh", buildJsonObject { put("refreshToken", refreshToken) }, newId("key"), null).read()
}

/** 모르는 code 는 4xx 면 INVALID_REQUEST, 5xx 면 INTERNAL 처럼 다룬다. 서버가 준 말은 그대로 보인다 */
internal fun errorOf(response: Response): ApiException {
    val error = try {
        response.body?.let { json.decodeFromJsonElement<ApiError>(it) }
    } catch (e: SerializationException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }
    return ApiException(
        when {
            error == null -> ApiError(if (response.status >= 500) "INTERNAL" else "INVALID_REQUEST")
            response.status >= 500 && error.code != "PROVIDER_ERROR" -> error.copy(code = "INTERNAL")
            else -> error
        },
    )
}
