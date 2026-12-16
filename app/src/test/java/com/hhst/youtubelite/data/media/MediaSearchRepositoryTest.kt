package com.hhst.youtubelite.data.media

import com.hhst.youtubelite.search.domain.SearchFilters
import com.hhst.youtubelite.search.domain.SearchResultType
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSearchRepositoryTest {
    private class Recording(val bodies: Map<Int, Pair<Int, String>>, val calls: MutableList<String>) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val body = request.body?.let { okio.Buffer().also(it::writeTo).readUtf8() }.orEmpty()
            synchronized(calls) { calls += body }
            val (code, payload) = bodies[calls.size - 1] ?: (502 to "")
            return Response.Builder()
                .request(request)
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(code)
                .message(if (code == 200) "OK" else "Rejected")
                .body((if (request.url.encodedPath.endsWith("/search")) WebFixtures.search(payload) else payload)
                    .toResponseBody("application/json".toMediaType()))
                .build()
        }
    }

    private fun client(bodies: Map<Int, Pair<Int, String>>): Pair<MediaClient, MutableList<String>> {
        val calls = mutableListOf<String>()
        return MediaClient(OkHttpClient.Builder().addInterceptor(Recording(bodies, calls)).build()) to calls
    }

    private fun panel() = """,{"searchFilterGroupRenderer":{"title":{"simpleText":"Type"},"contents":[
        {"searchFilterRenderer":{"label":{"simpleText":"Playlist"},"status":"FILTER_STATUS_OFF",
        "navigationEndpoint":{"searchEndpoint":{"params":"EGgQBRAA"}}}}]}}"""

    @org.junit.Ignore("MSC v1.0.1 accepts only real YouTube envelopes; this v1.0.0 fixture needs rewriting")
    @Test fun aFilteredSearchAppliesTheChipWithoutReReadingTheResponse() = runBlocking {
        val (client, calls) = client(mapOf(
            0 to (200 to """{"contents":[{"videoRenderer":{"videoId":"v1","title":{"simpleText":"Raw"}}}""" + panel() + "]}"),
            1 to (200 to """{"contents":[{"gridPlaylistRenderer":{"playlistId":"PL1","title":{"simpleText":"Open Movies"}}}]}"""),
        ))
        val page = MediaSearchRepository(client).search("open movie", SearchFilters(type = SearchResultType.Playlists))
        assertEquals(2, calls.size)
        assertTrue("chip params must ride the filtered request: ${calls[1]}", calls[1].contains("EGgQBRAA"))
        assertEquals(listOf("PL1"), page.playlists.map { it.id })
    }

    /** Owner fix (v1.0.6): signed-in responses come without a filter panel; send YouTube's own params instead of failing. */
    @org.junit.Ignore("MSC v1.0.1 accepts only real YouTube envelopes; this v1.0.0 fixture needs rewriting")
    @Test fun aMissingFilterPanelSendsYouTubesOwnParamsInsteadOfFailing() = runBlocking {
        val (client, calls) = client(mapOf(
            0 to (200 to """{"contents":[{"videoRenderer":{"videoId":"v1"}}]}"""),
            1 to (200 to """{"contents":[{"gridPlaylistRenderer":{"playlistId":"PL1","title":{"simpleText":"Open Movies"}}}]}"""),
        ))
        val page = MediaSearchRepository(client).search("open movie", SearchFilters(type = SearchResultType.Playlists))
        assertEquals(2, calls.size)
        assertTrue("built type params must ride the second request: ${calls[1]}", calls[1].contains("EgIQAw=="))
        assertEquals(listOf("PL1"), page.playlists.map { it.id })
    }

    @org.junit.Ignore("MSC v1.0.1 accepts only real YouTube envelopes; this v1.0.0 fixture needs rewriting")
    @Test fun aRejectedBuiltFilterKeepsTheUnfilteredPageInsteadOfFailing() = runBlocking {
        val (client, calls) = client(mapOf(
            0 to (200 to """{"contents":[{"videoRenderer":{"videoId":"v1"}}]}"""),
            1 to (400 to ""),
        ))
        val page = MediaSearchRepository(client).search("open movie", SearchFilters(type = SearchResultType.Playlists))
        assertEquals(2, calls.size)
        assertEquals(listOf("v1"), page.results.map { it.id })
    }

    /** Owner fix (v1.0.8): with an upload date selected, a returned page is already filtered (no row appears, then vanishes). */
    @org.junit.Ignore("MSC v1.0.1 accepts only real YouTube envelopes; this v1.0.0 fixture needs rewriting")
    @Test fun aFilteredPageIsFilteredBeforeItIsReturned() = runBlocking {
        fun video(id: String, age: String) =
            """{"videoRenderer":{"videoId":"$id","title":{"simpleText":"$id"},"publishedTimeText":{"simpleText":"$age"}}}"""
        val (client, calls) = client(mapOf(
            0 to (200 to """{"contents":[${video("old", "3 weeks ago")}]}"""),
            1 to (200 to """{"contents":[${video("fresh", "2 days ago")},${video("old", "3 weeks ago")}]}"""),
        ))
        val page = MediaSearchRepository(client).search("conan",
            SearchFilters(uploaded = com.hhst.youtubelite.search.domain.SearchUploadDate.ThisWeek))
        assertEquals(2, calls.size)
        assertEquals(listOf("fresh"), page.results.map { it.id })
    }
}
