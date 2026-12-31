package com.fahadali.onemusic.engine.lyrics.translate

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricWord
import com.fahadali.onemusic.engine.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonArray
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList

/**
 * [LyricsTranslation] against a local server answering in the endpoint's shape (recorded form, made-up words): the lines go in
 * marked batches, come back one per line with their timing kept, are kept on disk, and every request names OneMusic.
 */
class LyricsTranslationTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private val seen = CopyOnWriteArrayList<RecordedRequest>()

    /** What the fake endpoint does with each batch: the language it detects, and how it answers. */
    private var detected = "fr"
    private var answer: (RecordedRequest) -> MockResponse = ::translateEcho

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                return answer(request)
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private val dir: File by lazy { File(folder.root, LyricsTranslation.DIRECTORY) }

    private fun translation(cacheDir: File? = dir) = LyricsTranslation(
        cacheDir = cacheDir,
        client = OkHttpClient(),
        translateUrl = server.url("/translate_a/single").toString(),
        inputToolsUrl = server.url("/request").toString(),
        io = Dispatchers.IO,
    )

    private fun form(request: RecordedRequest): Map<String, String> = request.body.clone().readUtf8().split('&').associate {
        val (k, v) = it.split('=', limit = 2)
        URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
    }

    /**
     * "Translates" each line by writing it upper case with a "!" (so it reads as changed: an unchanged Latin song would be retried in
     * its own script), markers kept as they are, in the endpoint's nested-array answer.
     */
    private fun translateEcho(request: RecordedRequest): MockResponse {
        val q = form(request).getValue("q")
        val column = if (form(request)["dt"] == "rm") 3 else 0
        val translated = q.split('\n').joinToString("\n") { if (it.startsWith('\uE000')) it else it.uppercase() + "!" }
        val body = buildJsonArray {
            addJsonArray {
                addJsonArray {
                    repeat(column) { add(if (it == 0) "" else null as String?) }
                    add(translated)
                }
            }
            add(null as String?)
            add(detected)
        }
        return MockResponse().setHeader("Content-Type", "application/json").setBody(body.toString())
    }

    private val wordLine = LyricLine(
        timeMs = 12_000,
        text = "nous plions le papier",
        words = listOf(
            LyricWord(12_000, 12_400, "nous"),
            LyricWord(12_400, 12_900, "plions"),
            LyricWord(12_900, 13_100, "le"),
            LyricWord(13_100, 14_000, "papier"),
        ),
    )
    private val lines = listOf(
        wordLine,
        LyricLine(15_000, ""),
        LyricLine(16_000, "[Refrain]"),
        LyricLine(17_000, "et nous le laissons partir"),
    )

    @Test
    fun `each line comes back translated with its vocal timing kept`() = runBlocking {
        val result = translation().translate("yt:paperboats", lines, "en")
        result as LyricsTranslation.Result.Translated
        assertEquals("fr", result.sourceLanguage)
        assertEquals(false, result.fromCache)
        val out = result.lines
        assertEquals(lines.size, out.size)
        assertEquals("NOUS PLIONS LE PAPIER!", out[0].text)
        assertEquals("the sweep runs over the original's words", wordLine, out[0].timingSource)
        assertEquals(listOf(LyricWord(12_000, 14_000, "NOUS PLIONS LE PAPIER!")), out[0].words)
        assertEquals("a break stays a break", "", out[1].text)
        assertEquals("a section name is sent bare and comes back in brackets", "[REFRAIN!]", out[2].text)
        assertEquals("ET NOUS LE LAISSONS PARTIR!", out[3].text)
        assertNull("a line-synced line has no timing source", out[3].timingSource)
    }

    @Test
    fun `lines go in one marked batch with the app's agent and the target language`() = runBlocking {
        translation().translate("yt:paperboats", lines, "zh-TW")
        assertEquals(1, seen.size)
        val request = seen.single()
        assertEquals(Http.userAgent, request.getHeader("User-Agent"))
        val f = form(request)
        assertEquals("zh-TW", f["tl"])
        assertEquals("auto", f["sl"])
        assertEquals("t", f["dt"])
        assertEquals(
            "nous plions le papier\n\uE0000001\uE001\nRefrain\n\uE0000002\uE001\net nous le laissons partir",
            f["q"],
        )
    }

    @Test
    fun `a long song is sent in batches of at most 3500 characters`() = runBlocking {
        val long = (0 until 120).map { LyricLine(it * 1_000L, "ligne numéro $it de la chanson inventée pour ce test") }
        val result = translation().translate("yt:long", long, "en")
        assertTrue(result is LyricsTranslation.Result.Translated)
        assertTrue("more than one batch: ${seen.size}", seen.size >= 2)
        for (request in seen) assertTrue(form(request).getValue("q").length <= LyricsTranslation.MAX_BATCH_CHARS + 16)
        val out = (result as LyricsTranslation.Result.Translated).lines
        assertEquals(long.map { it.text.uppercase() + "!" }, out.map { it.text })
    }

    @Test
    fun `an answer is kept on disk and a second ask sends nothing`() = runBlocking {
        translation().translate("yt:paperboats", lines, "en")
        assertEquals(1, seen.size)
        val files = dir.listFiles()!!.filter { it.isFile }
        assertEquals(1, files.size)
        assertTrue(files.single().name.matches(Regex("[0-9a-f]{64}\\.json\\.gz")))
        val again = translation().translate("yt:paperboats", lines, "en")
        assertEquals("a fresh instance reads the disk", 1, seen.size)
        assertTrue((again as LyricsTranslation.Result.Translated).fromCache)
        assertEquals("NOUS PLIONS LE PAPIER!", again.lines[0].text)
    }

    @Test
    fun `in Offline mode only a translation already on the phone is used`() = runBlocking {
        assertEquals(LyricsTranslation.Result.Unavailable, translation().translate("yt:paperboats", lines, "en", cachedOnly = true))
        assertTrue("nothing is asked offline", seen.isEmpty())
        translation().translate("yt:paperboats", lines, "en")
        val offline = translation().translate("yt:paperboats", lines, "en", cachedOnly = true)
        assertTrue((offline as LyricsTranslation.Result.Translated).fromCache)
        assertEquals(1, seen.size)
    }

    @Test
    fun `a song already in the language asked for says so`() = runBlocking {
        detected = "en"
        val result = translation().translate("yt:english", listOf(LyricLine(0, "we fold the paper")), "en")
        assertEquals(LyricsTranslation.Result.SameLanguage("en"), result)
    }

    @Test
    fun `a refused or broken answer is unavailable and never kept`() = runBlocking {
        answer = { MockResponse().setResponseCode(429) }
        assertEquals(LyricsTranslation.Result.Unavailable, translation().translate("yt:paperboats", lines, "en"))
        answer = { MockResponse().setBody("""[[["only one part"]],null,"fr"]""") }
        assertEquals(LyricsTranslation.Result.Unavailable, translation().translate("yt:paperboats", lines, "en"))
        assertTrue(dir.listFiles().isNullOrEmpty())
    }

    @Test
    fun `Latin lyrics need no romanizing and ask nothing`() = runBlocking {
        val result = translation().romanize("yt:paperboats", lines, "en")
        assertEquals(LyricsTranslation.RomanizationResult.AlreadyRomanized, result)
        assertTrue(seen.isEmpty())
    }

    @Test
    fun `other scripts are written in Latin letters from the pronunciation column`() = runBlocking {
        detected = "ru"
        answer = { request ->
            val q = form(request).getValue("q")
            val rm = q.replace("бумажный кораблик", "bumazhnyy korablik").replace("плыви", "plyvi")
            MockResponse().setBody(
                buildJsonArray {
                    addJsonArray { addJsonArray { add(null as String?); add(null as String?); add(null as String?); add(rm) } }
                    add(null as String?)
                    add("ru")
                }.toString(),
            )
        }
        val ru = listOf(LyricLine(0, "бумажный кораблик"), LyricLine(2_000, "плыви"))
        val result = translation(cacheDir = null).romanize("yt:ru", ru, "en")
        result as LyricsTranslation.RomanizationResult.Romanized
        assertEquals(listOf("bumazhnyy korablik", "plyvi"), result.lines.map { it.text })
        assertEquals("rm", form(seen.single())["dt"])
        assertNotNull(result.sourceLanguage)
    }
}
