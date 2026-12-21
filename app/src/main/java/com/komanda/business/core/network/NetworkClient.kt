package com.komanda.business.core.network

import com.komanda.business.BuildConfig
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

fun interface TokenProvider {
    fun getToken(): String?
}

@JsonClass(generateAdapter = true)
internal data class SessionProblem(val code: String?)

object NetworkClient {
    private val problemAdapter = Moshi.Builder().build().adapter(SessionProblem::class.java)

    internal fun isInvalidSession(response: Response): Boolean {
        if (response.code != 401) return false
        return runCatching {
            problemAdapter.fromJson(response.peekBody(8192).source())?.code == "INVALID_SESSION"
        }.getOrDefault(false)
    }

    fun createAuthInterceptor(
        onInvalidSession: (String) -> Unit = {},
        tokenProvider: TokenProvider
    ): Interceptor {
        return Interceptor { chain ->
            val original = chain.request()
            val builder = original.newBuilder()
                .header("Accept", "application/json")

            val token = if (original.header("Authorization") == null) tokenProvider.getToken() else null
            if (!token.isNullOrBlank()) {
                builder.header("Authorization", "Bearer $token")
            }
            val response = chain.proceed(builder.build())
            if (!token.isNullOrBlank() && isInvalidSession(response)) onInvalidSession(token)
            response
        }
    }

    fun createLoggingInterceptor(): HttpLoggingInterceptor {
        return HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
            redactHeader("Authorization")
            redactHeader("Cookie")
        }
    }

    fun createOkHttpClient(
        tokenProvider: TokenProvider = TokenProvider { null },
        onInvalidSession: (String) -> Unit = {}
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .addInterceptor(createAuthInterceptor(onInvalidSession, tokenProvider))
        // Solo instrumentar trafico HTTP en builds de debug: en release no se
        // registran requests en logcat (metodo, URL y tamano de respuesta).
        if (BuildConfig.DEBUG) {
            builder.addInterceptor(createLoggingInterceptor())
        }
        return builder
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    fun create(
        baseUrl: String,
        tokenProvider: TokenProvider = TokenProvider { null },
        onInvalidSession: (String) -> Unit = {}
    ): KomandaApi {
        return Retrofit.Builder()
            .baseUrl(baseUrl.trimEnd('/') + "/")
            .client(createOkHttpClient(tokenProvider, onInvalidSession))
            .addConverterFactory(MoshiConverterFactory.create())
            .build()
            .create(KomandaApi::class.java)
    }

    fun create(
        baseUrl: String,
        authToken: String
    ): KomandaApi = create(baseUrl, TokenProvider { authToken })
}
