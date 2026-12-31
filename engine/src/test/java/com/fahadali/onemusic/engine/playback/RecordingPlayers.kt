package com.fahadali.onemusic.engine.playback

import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.lang.reflect.Proxy

/**
 * Players for plain JVM tests: every call is written to [log] as "name.method(args)", and getters answer from [answers] (by method
 * name; a function answer gets the call's arguments), else with the type's default. Answered calls are not logged.
 */
internal object RecordingPlayers {

    fun player(log: MutableList<String>, name: String, answers: Map<String, Any?> = emptyMap()): Player =
        recording(Player::class.java, log, name, answers)

    fun exoPlayer(log: MutableList<String>, name: String, answers: Map<String, Any?> = emptyMap()): ExoPlayer =
        recording(ExoPlayer::class.java, log, name, answers)

    private fun <T> recording(type: Class<T>, log: MutableList<String>, name: String, answers: Map<String, Any?>): T =
        type.cast(
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
                val shown = args.orEmpty().joinToString(",") { arg -> if (arg is List<*>) "list${arg.size}" else arg.toString() }
                if (method.name in answers) {
                    val answer = answers[method.name]
                    @Suppress("UNCHECKED_CAST")
                    return@newProxyInstance if (answer is Function1<*, *>) (answer as (Array<Any?>) -> Any?)(arrayOf<Any?>(*args.orEmpty())) else answer
                }
                if (!method.name.startsWith("get") && !method.name.startsWith("is") && !method.name.startsWith("has")) {
                    log += "$name.${method.name}($shown)"
                }
                when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Float.TYPE -> 0f
                    else -> null
                }
            },
        )
}
