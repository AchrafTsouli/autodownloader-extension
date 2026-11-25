package com.animeorbit.app.site

import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.coroutines.resume

data class SiteResponse(val status: Int, val body: String)

/** Runs JavaScript in the page and returns its JSON-encoded result. */
suspend fun WebView.evaluate(js: String): String = withContext(Dispatchers.Main) {
    suspendCancellableCoroutine { continuation ->
        evaluateJavascript(js) { value -> if (continuation.isActive) continuation.resume(value ?: "null") }
    }
}

/**
 * Runs `fetch` inside the page (its cookies, its CSRF token) and returns the
 * response. evaluateJavascript cannot await a promise, so the result is
 * parked in a page variable named [slot] and polled.
 */
suspend fun WebView.siteFetch(slot: String, path: String, method: String, timeoutMs: Long = 25_000): SiteResponse {
    val id = UUID.randomUUID().toString().take(8)
    evaluate(
        """
        (function(){var s=window.$slot=window.$slot||{};var m=document.querySelector('meta[name=csrf-token]');
        fetch(${JSONObject.quote(path)},{method:${JSONObject.quote(method)},credentials:'same-origin',
          headers:{'Accept':'application/json','X-CSRF-TOKEN':m?m.content:''}})
        .then(function(r){return r.text().then(function(t){s['$id']=JSON.stringify({s:r.status,b:t});});})
        .catch(function(e){s['$id']=JSON.stringify({s:0,b:String(e)});});return 1;})()
        """.trimIndent()
    )
    val poll = "(function(){var s=window.$slot;if(s&&s['$id']){var v=s['$id'];delete s['$id'];return v;}return null;})()"
    return withTimeout(timeoutMs) {
        var raw = evaluate(poll)
        while (raw == "null") {
            delay(100)
            raw = evaluate(poll)
        }
        val result = JSONObject(JSONArray("[$raw]").getString(0))
        SiteResponse(result.getInt("s"), result.getString("b"))
    }
}

fun newSlot(): String = "__o" + UUID.randomUUID().toString().replace("-", "").take(10)
