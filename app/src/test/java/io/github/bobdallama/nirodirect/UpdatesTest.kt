package io.github.bobdallama.nirodirect

import org.junit.Assert.*
import org.junit.Test

class UpdatesTest {
    private fun v(s: String) = Version.parse(s)!!
    private fun release(tag: String, file: String? = "app.apk", draft: Boolean = false, host: String = "https://github.com/bobdallama/niro-direct") =
        """{"tag_name":"$tag","draft":$draft,"prerelease":true,"body":"**Early.**\n\nNew in $tag: better.\n\nMore","assets":[${file?.let { """{"browser_download_url":"$host/releases/download/$tag/$it"}""" } ?: ""}]}"""
    private fun find(betas: Boolean, now: String, vararg r: String) = Updates.newest(r.joinToString(",", "[", "]"), betas, v(now))?.version?.toString()

    @Test fun order() {
        val sorted = listOf("0.3", "0.3.1", "0.4-beta.1", "0.4-beta.2", "0.4-beta.10", "0.4", "0.4.1", "0.10", "1.0-beta.1", "1.0")
        assertEquals(sorted, sorted.shuffled().sortedBy(::v)); assertEquals(0, v("1.0").compareTo(v("1.0.0")))
        assertEquals("0.4 beta 1", v("0.4-beta.1").toString())
        for (bad in listOf("", "4", "0.4-beta", "0.4 beta 1", "v0.4", "0.4-rc.1", "0.99999999999")) assertNull(bad, Version.parse(bad))
        assertNotNull("the app's own version", Version.parse(BuildConfig.VERSION_NAME))
    }

    @Test fun betasOnlyForThoseWhoWantThem() {
        val all = arrayOf(release("android-v0.4"), release("android-v0.5-beta.1"), release("android-v0.3"))
        assertEquals("0.4", find(false, "0.3", *all)); assertEquals("0.5 beta 1", find(true, "0.3", *all))
        assertNull(find(false, "0.4", *all)); assertEquals("0.5 beta 1", find(true, "0.4", *all)); assertNull(find(true, "0.5-beta.1", *all))
        assertEquals("a beta moves on to the finished version", "0.4", find(false, "0.4-beta.3", *all))
    }

    @Test fun skipsWhatCannotBeInstalled() {
        assertNull(find(true, "0.3", release("android-v0.4", file = null), release("android-v0.4", file = "notes.txt"), release("android-v0.4", draft = true), release("v9.0"), release("android-vNEXT"), "5"))
        assertNull("only this project's files", find(true, "0.3", release("android-v0.4", host = "https://github.com/someone/else"), release("android-v0.4", host = "http://github.com/bobdallama/niro-direct")))
        val u = Updates.newest("[${release("android-v0.4")}]", false, v("0.3"))!!
        assertEquals("better.", u.notes); assertTrue(u.link.endsWith("android-v0.4/app.apk"))
    }
}
