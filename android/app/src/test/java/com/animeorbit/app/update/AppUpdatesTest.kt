package com.animeorbit.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdatesTest {
    @Test fun comparesVersions() {
        assertTrue(AppUpdates.newer("1.3.0", "1.2.0"))
        assertTrue(AppUpdates.newer("1.10.0", "1.9.9"))
        assertTrue(AppUpdates.newer("2", "1.9"))
        assertFalse(AppUpdates.newer("1.3.0", "1.3.0"))
        assertFalse(AppUpdates.newer("1.3", "1.3.0"))
        assertFalse(AppUpdates.newer("1.2.9", "1.3.0"))
    }

    private fun release(tag: String, apk: Boolean = true, draft: Boolean = false) = """
        {"tag_name":"$tag","draft":$draft,"prerelease":false,"body":"Notes $tag","html_url":"https://github.com/x/y/releases/$tag",
         "assets":[${if (apk) """{"name":"anime-orbit-$tag.apk","size":123,"browser_download_url":"https://github.com/x/y/$tag.apk"}""" else ""}]}
    """.trimIndent()

    @Test fun picksTheNewestAndroidReleaseWithAnApk() {
        val json = "[" + listOf(
            release("v3.0.0"),                       // an extension release: ignored
            release("android-v1.4.0", apk = false),  // no APK attached yet
            release("android-v1.5.0", draft = true),
            release("android-v1.3.0"),
            release("android-v1.2.0")
        ).joinToString(",") + "]"
        val latest = AppUpdates.parseLatest(json)!!
        assertEquals("1.3.0", latest.version)
        assertEquals("https://github.com/x/y/android-v1.3.0.apk", latest.apkUrl)
        assertEquals("Notes android-v1.3.0", latest.notes)
    }

    @Test fun noAndroidRelease() {
        assertNull(AppUpdates.parseLatest("[" + release("v3.0.0") + "]"))
    }
}
