package dev.trinitymoin.cosplay

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

interface ViewerApi {
    suspend fun page(listing: Listing, number: Int, refresh: Boolean = false): Page
    suspend fun detail(key: Key, refresh: Boolean = false): Detail
    suspend fun date(key: Key, refresh: Boolean = false): LocalDate
}

class Failure(val code: String, val status: Int = 0) : IOException(code) {
    val retryable get() = code !in setOf("not_found", "bad_slug", "refused", "bad_query", "invalid")
    val connection get() = code in setOf("offline", "network", "timeout", "unreachable")
    val label: String get() {
        val message = when (code) {
            "blocked" -> "The source refused the request. Try again later."
            "offline", "network" -> "Check your connection, then retry."
            "timeout" -> "The request timed out. Try again."
            "unreachable", "upstream" -> "The source is unavailable. Try again later."
            "busy" -> "Too many requests. Wait a moment and retry."
            "not_found" -> "This page is no longer available."
            "missing" -> "This list is unavailable. Choose another sort."
            "moved", "unreadable" -> "Cannot read this page. Retry or open the link in a browser."
            "bad_slug", "invalid" -> "Check the album or video link and try again."
            "refused", "bad_query" -> "Try another search."
            "storage" -> "Cannot save changes. Check free space and retry."
            else -> "Could not load this page. Try again."
        }
        return if (status > 0) "$message (HTTP $status)" else message
    }
}

internal fun Throwable.failure(): Failure = when (this) {
    is CancellationException -> throw this
    is Failure -> this
    is SocketTimeoutException -> Failure("timeout")
    is UnknownHostException -> Failure("offline")
    is IOException -> Failure("network")
    else -> Failure("unreadable")
}

internal fun JSONObject.string(name: String) = (opt(name) as? String)?.takeIf(String::isNotBlank)
internal fun parseDay(value: String?): LocalDate? = value?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
