package com.fahadali.onemusic.downloads

import android.app.job.JobParameters
import android.os.PersistableBundle

/**
 * A [JobParameters] for a test: Android makes them itself, so the widest hidden constructor is called with empty values, the first
 * int being the job's id and the persistable bundle its [extras].
 */
internal fun jobParameters(jobId: Int = DownloadHost.JOB_RESUME, extras: PersistableBundle = PersistableBundle()): JobParameters {
    val constructor = JobParameters::class.java.declaredConstructors.maxBy { it.parameterCount }
    constructor.isAccessible = true
    var idGiven = false
    val args = constructor.parameterTypes.map<Class<*>, Any?> { type ->
        when (type) {
            Int::class.javaPrimitiveType -> if (!idGiven) jobId.also { idGiven = true } else 0
            Long::class.javaPrimitiveType -> 0L
            Boolean::class.javaPrimitiveType -> false
            PersistableBundle::class.java -> extras
            else -> null
        }
    }
    return constructor.newInstance(*args.toTypedArray<Any?>()) as JobParameters
}
