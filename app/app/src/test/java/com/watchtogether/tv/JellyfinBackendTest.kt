package com.watchtogether.tv

import com.watchtogether.tv.media.JellyfinBackend
import com.watchtogether.tv.media.MediaType
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class JellyfinBackendTest {
    private lateinit var server: MockWebServer
    private lateinit var backend: JellyfinBackend

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        backend = JellyfinBackend(
            baseUrl = server.url("/").toString().trimEnd('/'),
            token = "jf-token",
            userId = "user-1"
        )
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    @Test
    fun `getLibraries and getRecentlyAdded parse Jellyfin JSON`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "Items": [
                    { "Id": "lib-1", "Name": "Movies", "CollectionType": "movies" },
                    { "Id": "lib-2", "Name": "Shows", "CollectionType": "tvshows" }
                  ]
                }
                """.trimIndent()
            )
        )
        val libs = backend.getLibraries()
        assertEquals(2, libs.size)
        assertEquals("lib-1", libs[0].id)

        server.enqueue(
            MockResponse().setBody(
                """
                [
                  {
                    "Id": "ep-42",
                    "Name": "Pilot",
                    "Type": "Episode",
                    "SeriesName": "Severance",
                    "ParentIndexNumber": 1,
                    "IndexNumber": 1,
                    "RunTimeTicks": 30000000000,
                    "ImageTags": { "Primary": "abc" }
                  }
                ]
                """.trimIndent()
            )
        )
        val recent = backend.getRecentlyAdded(10)
        assertEquals(1, recent.size)
        assertEquals(MediaType.EPISODE, recent[0].type)
        assertEquals("Severance • S01E01", recent[0].subtitle)
        assertEquals(3_000_000L, recent[0].durationMs)
    }

    @Test
    fun `getStreamInfo builds Direct Play and HLS URLs`() = runTest {
        val direct = backend.getStreamInfo("ep-42", preferHls = false)
        assertEquals(false, direct.isHls)
        assertTrue(direct.url.endsWith("/Videos/ep-42/stream?Static=true&api_key=jf-token"))

        val hls = backend.getStreamInfo("ep-42", preferHls = true)
        assertEquals(true, hls.isHls)
        assertTrue(hls.url.contains("/Videos/ep-42/master.m3u8"))
    }
}
