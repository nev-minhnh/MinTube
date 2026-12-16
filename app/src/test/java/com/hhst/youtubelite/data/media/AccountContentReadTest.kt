package com.hhst.youtubelite.data.media

import com.liskovsoft.youtubeapi.videoinfo.V2.RequestContext
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountContentReadTest {
    private val requests = mutableListOf<String>()
    private val client = MediaClient(OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val body = request.body?.let { okio.Buffer().also(it::writeTo).readUtf8() }.orEmpty()
        // v1.0.14: a signed-in watch page without a description asks the public player once.
        if (request.header("Authorization") == null && request.url.encodedPath.endsWith("/player")) {
            synchronized(requests) { requests += "public:" + request.url.encodedPath }
            return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"videoDetails":{"videoId":"aqz-KE-bpKQ","shortDescription":"Public description"}}"""
                    .toResponseBody("application/json".toMediaType())).build()
        }
        // Recorded, not asserted: an AssertionError inside an OkHttp interceptor hangs the call.
        val path = if (request.header("Authorization").orEmpty().startsWith("SAPISIDHASH ")) request.url.encodedPath
            else "unauthorized:" + request.url.encodedPath
        synchronized(requests) { requests += path }
        val response = when (request.url.encodedPath.substringAfterLast('/')) {
            "next" -> watchBody
            "player" -> """{"playabilityStatus":{"status":"OK"}}"""
            "browse" -> playlistBody(if (body.contains("VLWL")) "Watch later" else "Liked videos")
            else -> "{}"
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(response.toResponseBody("application/json".toMediaType())).build()
    }.build()) { RequestContext(accountId = "test-account", webSession = com.liskovsoft.youtubeapi.videoinfo.V2.WebSession("SAPISID=test-token; SID=test-token"), generation = 7) }

    @Test fun watchMetadataDoesNotDependOnPlayerDetails() = runBlocking {
        val page = MediaWatchRepository(client).watch("aqz-KE-bpKQ")
        assertEquals("A film", page.video.title)
        assertEquals("Ada", page.video.channel)
        assertEquals("UCada", page.video.channelId)
        assertEquals("12K views", page.video.views)
        assertEquals(7L, page.video.sessionGeneration)
        assertEquals(listOf("next"), page.related.map { it.id })
        assertEquals("PIVOT", page.nextKey)
        // Title, channel and views stay from the account's /next; only the missing description is public.
        assertEquals("Public description", page.video.description)
        assertEquals(3, requests.size)
        assertEquals(1, requests.count { it.startsWith("public:") })
    }

    @Test fun shortsHydrationUsesTheAccountMetadata() = runBlocking {
        val detail = requireNotNull(MediaShortsRepository(client).hydrate("aqz-KE-bpKQ"))
        assertEquals("A film", detail.item.title)
        assertEquals("Ada", detail.item.author)
        assertEquals("UCada", detail.item.channelId)
        assertEquals(7L, detail.sessionGeneration)
    }

    @Test fun emptySystemPlaylistsRemainAvailable() = runBlocking {
        val repository = MediaPlaylistRepository(client)
        for ((id, title) in listOf("WL" to "Watch later", "LL" to "Liked videos")) {
            val page = requireNotNull(repository.playlist(id))
            assertEquals(title, page.summary.title)
            assertTrue(page.entries.isEmpty())
        }
    }

    private fun playlistBody(title: String) = """{"contents":{"tvBrowseRenderer":{"content":{"tvSurfaceContentRenderer":{"content":{
        "twoColumnRenderer":{"leftColumn":{"entityMetadataRenderer":{"title":{"simpleText":"$title"}}},
          "rightColumn":{"playlistVideoListRenderer":{"contents":[]}}}
    }}}}}}"""

    private val watchBody = """{"contents":{"singleColumnWatchNextResults":{
      "results":{"results":{"contents":[{"itemSectionRenderer":{"contents":[{"videoMetadataRenderer":{
        "title":{"simpleText":"A film"},"shortViewCountText":{"simpleText":"12K views"},
        "publishedTimeText":{"simpleText":"2 years ago"},
        "owner":{"videoOwnerRenderer":{"title":{"simpleText":"Ada"},
          "navigationEndpoint":{"browseEndpoint":{"browseId":"UCada"}}}}
      }}]}}]}},
      "pivot":{"sectionListRenderer":{"contents":[{"compactVideoRenderer":{"videoId":"next","title":{"simpleText":"Next"}}}],
        "continuations":[{"nextContinuationData":{"continuation":"PIVOT"}}]}}
    }}}"""
}
