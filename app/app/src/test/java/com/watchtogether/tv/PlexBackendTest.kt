package com.watchtogether.tv

import com.watchtogether.tv.media.BackendType
import com.watchtogether.tv.media.MediaType
import com.watchtogether.tv.media.PlexBackend
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlexBackendTest {
    private lateinit var server: MockWebServer
    private lateinit var backend: PlexBackend

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        backend = PlexBackend(
            baseUrl = server.url("/").toString().trimEnd('/'),
            token = "test-plex-token"
        )
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    @Test
    fun `getLibraries and getLibraryItems parse Plex JSON`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "MediaContainer": {
                    "Directory": [
                      { "key": "1", "title": "Movies", "type": "movie" },
                      { "key": "2", "title": "TV Shows", "type": "show" },
                      { "key": "3", "title": "Music", "type": "artist" }
                    ]
                  }
                }
                """.trimIndent()
            )
        )
        val libs = backend.getLibraries()
        assertEquals(2, libs.size)
        assertEquals("Movies", libs[0].title)
        assertEquals(BackendType.PLEX, backend.type)

        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "MediaContainer": {
                    "Metadata": [
                      {
                        "ratingKey": "555",
                        "title": "Inception",
                        "type": "movie",
                        "year": 2010,
                        "duration": 8880000,
                        "thumb": "/library/metadata/555/thumb/1"
                      }
                    ]
                  }
                }
                """.trimIndent()
            )
        )
        val items = backend.getLibraryItems("1")
        assertEquals(1, items.size)
        assertEquals("555", items[0].id)
        assertEquals("Inception", items[0].title)
        assertEquals(MediaType.MOVIE, items[0].type)
        assertEquals(8880000L, items[0].durationMs)
        assertTrue(items[0].posterUrl!!.contains("X-Plex-Token=test-plex-token"))
    }

    @Test
    fun `getStreamInfo supports Direct Play and HLS fallback`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "MediaContainer": {
                    "Metadata": [
                      {
                        "ratingKey": "555",
                        "Media": [
                          { "Part": [ { "key": "/library/parts/99/1/file.mkv" } ] }
                        ]
                      }
                    ]
                  }
                }
                """.trimIndent()
            )
        )
        val direct = backend.getStreamInfo("555", preferHls = false)
        assertEquals(false, direct.isHls)
        assertTrue(direct.url.endsWith("/library/parts/99/1/file.mkv?X-Plex-Token=test-plex-token"))

        val hls = backend.getStreamInfo("555", preferHls = true)
        assertEquals(true, hls.isHls)
        assertTrue(hls.url.contains("/video/:/transcode/universal/start.m3u8"))
    }
}
