package com.WCL.launcher.core

import com.WCL.launcher.core.update.UpdateChecker
import com.WCL.launcher.core.update.UpdateResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateCheckerTest {
    private val sample = """
        [
          {"tag_name":"b1.1.0","name":"b1.1.0（Beta）","body":"修复远古版本","html_url":"https://github.com/x/y/releases/tag/b1.1.0","prerelease":true,"draft":false},
          {"tag_name":"b1.0.1","name":"b1.0.1","body":"","html_url":"https://github.com/x/y/releases/tag/b1.0.1","prerelease":true,"draft":false},
          {"tag_name":"b9.9.9","name":"草稿","body":"","html_url":"","prerelease":true,"draft":true},
          {"tag_name":"a26.12.30.1","name":"alpha","body":"","html_url":"","prerelease":false,"draft":false}
        ]
    """.trimIndent()

    private fun client(body: String, status: HttpStatusCode = HttpStatusCode.OK) = HttpClient(MockEngine) {
        engine {
            addHandler { respond(body, status, headersOf(HttpHeaders.ContentType, "application/json")) }
        }
    }

    @Test
    fun compare_within_channel() {
        assertEquals(0, UpdateChecker.compare("b1.0.1", "b1.0.1"))
        assertTrue(UpdateChecker.compare("b1.1.0", "b1.0.9")!! > 0)
        assertTrue(UpdateChecker.compare("b1.0", "b1.0.1")!! < 0)
        assertTrue(UpdateChecker.compare("b1.10.0", "b1.9.0")!! > 0)
        assertTrue(UpdateChecker.compare("a26.12.27.2", "a26.12.27.1")!! > 0)
    }

    @Test
    fun different_channels_are_not_compared() {
        assertNull(UpdateChecker.compare("a26.12.30.1", "b1.0.1"))
        assertNull(UpdateChecker.compare("1.0.0", "b1.0.1"))
    }

    @Test
    fun drafts_are_ignored_and_newest_is_same_channel() {
        val releases = UpdateChecker.parseReleases(sample)
        assertEquals(3, releases.size)
        assertEquals("b1.1.0", UpdateChecker.newest("b1.0.1", releases)?.tag)
        assertNull(UpdateChecker.newest("b1.1.0", releases))
    }

    @Test
    fun check_reports_available_and_up_to_date() = runBlocking<Unit> {
        val a = UpdateChecker.check(client(sample), "b1.0.1")
        assertIs<UpdateResult.Available>(a)
        assertEquals("修复远古版本", a.release.notes)
        val u = UpdateChecker.check(client(sample), "b1.1.0")
        assertIs<UpdateResult.UpToDate>(u)
        assertEquals("b1.1.0", u.latestTag)
    }

    @Test
    fun check_reports_failures_in_formal_text() = runBlocking<Unit> {
        val limited = UpdateChecker.check(client("{}", HttpStatusCode.Forbidden), "b1.0.1")
        assertIs<UpdateResult.Failed>(limited)
        assertTrue(limited.message.contains("过于频繁"), limited.message)
        val bad = UpdateChecker.check(client("not json"), "b1.0.1")
        assertIs<UpdateResult.Failed>(bad)
    }
}
