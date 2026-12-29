package io.github.bobdallama.nirodirect

import org.junit.Assert.*
import org.junit.Test

class UpdatesTest {
    private fun v(s: String) = Version.parse(s)!!
    private fun release(tag: String, file: String? = "app.apk", draft: Boolean = false, host: String = "https://github.com/bobdallama/niro-direct-android", prerelease: Boolean = tag.contains("-beta."), state: String = "uploaded", size: Int = 22000000) =
        """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"body":"**Early.**\n\nNew in $tag: better.\n\nMore","assets":[${file?.let { """{"state":"$state","size":$size,"browser_download_url":"$host/releases/download/$tag/$it"}""" } ?: ""}]}"""
    private fun find(betas: Boolean, now: String, vararg r: String) = Updates.newest(r.joinToString(",", "[", "]"), betas, v(now))?.version?.toString()

    @Test fun order() {
        val sorted = listOf("0.3", "0.3.1", "0.4-beta.1", "0.4-beta.2", "0.4-beta.10", "0.4", "0.4.1", "0.10", "1.0-beta.1", "1.0")
        assertEquals(sorted, sorted.shuffled().sortedBy(::v)); assertEquals(0, v("1.0").compareTo(v("1.0.0")))
        assertEquals("0.4 beta 1", v("0.4-beta.1").toString())
        for (bad in listOf("", "4", "0.4-beta", "0.4 beta 1", "v0.4", "0.4-rc.1", "0.99999999999")) assertNull(bad, Version.parse(bad))
        assertNotNull("the app's own version", Version.parse(BuildConfig.VERSION_NAME))
    }

    @Test fun betasOnlyForThoseWhoWantThem() {
        val all = arrayOf(release("v0.4"), release("v0.5-beta.1"), release("v0.3"))
        assertEquals("0.4", find(false, "0.3", *all)); assertEquals("0.5 beta 1", find(true, "0.3", *all))
        assertNull(find(false, "0.4", *all)); assertEquals("0.5 beta 1", find(true, "0.4", *all)); assertNull(find(true, "0.5-beta.1", *all))
        assertEquals("a beta moves on to the finished version", "0.4", find(false, "0.4-beta.3", *all))
    }

    @Test fun alignedChannelsUpgradeEarlierAndroidBuildsWithoutDowngrading() {
        val stable = release("v1.8.1")
        val beta = release("v2.0-beta.2")
        assertEquals("1.8.1", find(false, "0.5", stable, beta))
        assertEquals("1.8.1", find(false, "0.8-beta.4", stable, beta))
        assertEquals("2.0 beta 2", find(true, "0.8-beta.4", stable, beta))
        assertEquals("2.0 beta 2", find(true, "1.8.1", stable, beta))
        assertNull(find(false, "2.0-beta.2", stable, beta))
        assertNull(find(false, "1.8.1", release("v1.9", prerelease = true)))
        assertNull(find(true, "0.5", release("v2.0-beta.2", state = "starter")))
        assertNull(find(true, "0.5", release("v1.8.1", size = 0)))
    }

    @Test fun everyReleaseHasItsNews() {
        assertEquals("write the news for this version in News.kt", BuildConfig.VERSION_NAME, NEWS.first().version.run { numbers.joinToString(".") + (beta?.let { "-beta.$it" } ?: "") })
        assertEquals("newest first", NEWS.map { it.version }.sortedDescending(), NEWS.map { it.version })
        assertTrue(NEWS.all { it.changes.isNotEmpty() }); assertEquals("https://ko-fi.com/bobdallama", DONATE)
    }

    @Test fun skipsWhatCannotBeInstalled() {
        assertNull(find(true, "0.3", release("v0.4", file = null), release("v0.4", file = "notes.txt"), release("v0.4", draft = true), release("android-v9.0"), release("vNEXT"), "5"))
        assertNull("only this project's files", find(true, "0.3", release("v0.4", host = "https://github.com/someone/else"), release("v0.4", host = "http://github.com/bobdallama/niro-direct-android")))
        val u = Updates.newest("[${release("v0.4")}]", false, v("0.3"))!!
        assertEquals("better.", u.notes); assertTrue(u.link.endsWith("v0.4/app.apk"))
    }
}
