package com.fahadali.onemusic.party

import android.os.SystemClock
import com.fahadali.onemusic.engine.party.PartySession
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.engine.settings.Keys
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.CopyOnWriteArrayList

/** A server for the app's own session in a test: it answers the first message with [answer] and keeps what the phone says. */
class FakeSession(private val answer: String?) {
    val said = CopyOnWriteArrayList<String>()
    private val web = MockWebServer()
    private var line: WebSocket? = null

    init {
        web.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                line = webSocket
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                said += text
                if (said.size == 1) answer?.let(webSocket::send)
            }
        }))
        web.start()
        val address = "ws://127.0.0.1:${web.port}/listen"
        val graph = Screens.app().graph
        graph.settings[Keys.PARTY_SERVER] = "music.example.com"
        graph.settings[Keys.PARTY_NAME] = "Sara"
        graph.party = PartySession(MainScope(), { address }, SystemClock::elapsedRealtime) { OkHttpClient() }
    }

    fun tells(message: String) {
        line?.send(message)
        Screens.settle(300)
    }

    /** The phone is in the session the server answers with. */
    fun enter(host: Boolean) = apply {
        val party = Screens.app().graph.party
        MainScope().launch { if (host) party.start("Sara") else party.join("K7M2QX", "Sara") }
        repeat(40) { if (!party.state.value.inParty) Screens.settle(100) }
        check(party.state.value.inParty) { "not in the session" }
    }

    companion object {
        /** A session of [names]; the first is its host, and this phone is number [you]. */
        fun of(vararg names: String, you: Int = 0, locked: Boolean = false, away: Int = -1, lost: Int = -1): FakeSession {
            val people = names.mapIndexed { i, name -> """{"id":"m$i","name":"$name","host":${i == 0},"connected":${i != lost},"away":${i == away}}""" }
            return FakeSession(
                """{"t":"welcome","v":1,"code":"K7M2QX","you":"m$you","token":"t","members":$people,"locked":$locked,"now":1,
                "playback":{"seq":0,"track":null,"playing":false,"starting":false,"pos":0,"at":0},"queue":{"seq":0,"items":[]}}""",
            ).enter(host = you == 0)
        }
    }
}
