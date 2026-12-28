package com.dlaczny.runningrhythms.data

import com.dlaczny.runningrhythms.domain.Plan
import com.dlaczny.runningrhythms.domain.Snapshot
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * How a change log entry keeps the state before the change: JSON, compressed, because a plan is over 100 KB and
 * Android stops backing the app up once the database grows past 25 MB. Entries of older versions are plain JSON.
 */
object SnapshotCodec {
    private const val PREFIX = "gz:"

    fun isPacked(text: String) = text.startsWith(PREFIX)

    fun pack(json: String): String {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(json.toByteArray()) }
        return PREFIX + Base64.getEncoder().encodeToString(out.toByteArray())
    }

    fun unpack(text: String): String =
        if (!isPacked(text)) text
        else GZIPInputStream(ByteArrayInputStream(Base64.getDecoder().decode(text.removePrefix(PREFIX)))).use { it.readBytes().decodeToString() }

    fun encode(s: Snapshot): String = pack(RrJson.encodeToString(Snapshot.serializer(), s))

    /** The state in an entry; the oldest ones kept only the plan. */
    fun decode(text: String?): Snapshot {
        if (text == null) return Snapshot()
        val json = runCatching { unpack(text) }.getOrNull() ?: return Snapshot()
        return runCatching { RrJson.decodeFromString(Snapshot.serializer(), json).takeIf { it.plan != null || it.races != null || it.shoes != null } }.getOrNull()
            ?: runCatching { Snapshot(RrJson.decodeFromString(Plan.serializer(), json)) }.getOrDefault(Snapshot())
    }
}
