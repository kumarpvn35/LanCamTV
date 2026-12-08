package com.lancam.tv.net

import android.net.Uri
import android.util.Log
import com.lancam.tv.data.DvrConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

data class DeviceInfo(val name: String, val model: String, val serial: String, val firmware: String, val mac: String)
data class Channel(val number: Int, val name: String)
data class Hdd(val id: String, val name: String, val status: String, val capacityMb: Long, val freeMb: Long)

data class RecordingSegment(val start: LocalDateTime, val end: LocalDateTime, val type: String) {
    val isEvent: Boolean get() = type.lowercase() !in setOf("", "timing", "cmr", "manual", "continuous", "all")
    val label: String get() = when (type.lowercase()) {
        "", "timing", "cmr", "continuous" -> "Continuous"
        "vmd", "motion" -> "Motion"
        "alarminput", "alarm" -> "Alarm"
        "manual" -> "Manual"
        "linedetection" -> "Line crossing"
        "fielddetection" -> "Intrusion"
        "allevent", "eventall" -> "Event"
        else -> type
    }
}

/** A detection event from the DVR's alarm log or its live alert feed. [channel] is null when unknown. */
data class DvrEvent(val time: LocalDateTime, val end: LocalDateTime?, val channel: Int?, val type: String) {
    val label: String get() = eventLabel(type)
}

fun eventLabel(type: String): String {
    val kind = type.substringBefore(':')
    val target = type.substringAfter(':', "").lowercase()
    val base = baseLabel(kind)
    return when {
        target.isEmpty() -> base
        "human" in target || "person" in target -> "$base · Person"
        "vehicle" in target || "car" in target -> "$base · Vehicle"
        else -> base
    }
}

private fun baseLabel(type: String): String {
    val t = type.lowercase()
    return when {
        "motion" in t || t == "vmd" -> "Motion"
        "line" in t -> "Line crossing"
        "intrusion" in t || "field" in t -> "Intrusion"
        "region" in t && "exit" in t -> "Region exit"
        "region" in t -> "Region entrance"
        "human" in t || "person" in t || "pir" in t -> "Person"
        "vehicle" in t -> "Vehicle"
        "face" in t -> "Face"
        "tamper" in t || "shelter" in t || "cover" in t -> "Video tampering"
        "videoloss" in t || "video loss" in t -> "Video loss"
        "alarm" in t || t == "io" -> "Alarm input"
        "scene" in t -> "Scene change"
        else -> type.ifBlank { "Event" }
    }
}

class IsapiException(val code: Int, message: String) : IOException(message)

fun Throwable.userMessage(): String = when (this) {
    is IsapiException -> when (code) {
        401 -> "Wrong username or password. The DVR locks the account after several failed tries."
        403 -> "This user has no permission for that on the DVR."
        404 -> "The DVR does not support this feature (HTTP 404)."
        else -> message ?: "DVR error $code"
    }
    is ConnectException, is SocketTimeoutException, is UnknownHostException ->
        "Can't reach the DVR. Check the IP address, the HTTP port and that the TV is on the same network."
    else -> message ?: javaClass.simpleName
}

/**
 * Talks to a Hikvision-compatible DVR/NVR on the local network using its documented ISAPI
 * web API (HTTP + Digest auth) and builds RTSP URLs for live view and recorded playback.
 */
class IsapiClient(val cfg: DvrConfig) {
    private val auth = DigestAuth(cfg.username, cfg.password)
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .addInterceptor(auth)
        .authenticator(auth)
        .build()
    private val base = "http://${cfg.host}:${cfg.httpPort}"
    private val snapshotGate = Semaphore(2)
    private val xmlType = "application/xml; charset=UTF-8".toMediaType()

    private suspend fun request(method: String, path: String, body: String? = null): ByteArray =
        withContext(Dispatchers.IO) {
            val b = Request.Builder().url(base + path)
            if (body == null && method == "GET") b.get() else b.method(method, (body ?: "").toRequestBody(xmlType))
            http.newCall(b.build()).execute().use { r ->
                if (!r.isSuccessful) throw IsapiException(r.code, "DVR returned HTTP ${r.code} for $path")
                r.body?.bytes() ?: ByteArray(0)
            }
        }

    private suspend fun xml(method: String, path: String, body: String? = null): Element =
        parseXml(String(request(method, path, body), Charsets.UTF_8))

    suspend fun deviceInfo(): DeviceInfo {
        val e = xml("GET", "/ISAPI/System/deviceInfo")
        return DeviceInfo(
            name = e.text("deviceName") ?: "DVR",
            model = e.text("model") ?: "",
            serial = e.text("serialNumber") ?: "",
            firmware = listOfNotNull(e.text("firmwareVersion"), e.text("firmwareReleasedDate")).joinToString(" "),
            mac = e.text("macAddress") ?: "",
        )
    }

    /** Cameras, numbered as the DVR numbers them (stream id 101 = camera 1 main, 102 = camera 1 sub). */
    suspend fun channels(): List<Channel> {
        val fromStreams = runCatching {
            xml("GET", "/ISAPI/Streaming/channels").all("StreamingChannel").mapNotNull { sc ->
                val id = sc.text("id")?.toIntOrNull() ?: return@mapNotNull null
                if (id % 100 != 1) return@mapNotNull null
                if (sc.text("enabled") == "false") return@mapNotNull null
                val n = id / 100
                Channel(n, sc.text("channelName")?.takeIf { it.isNotBlank() } ?: "Camera $n")
            }
        }.getOrNull()
        if (!fromStreams.isNullOrEmpty()) return fromStreams.distinctBy { it.number }.sortedBy { it.number }

        // Fallback for firmwares that don't list streaming channels.
        val analog = runCatching {
            xml("GET", "/ISAPI/System/Video/inputs/channels").all("VideoInputChannel").mapNotNull { v ->
                val n = v.text("id")?.toIntOrNull() ?: return@mapNotNull null
                Channel(n, v.text("name")?.takeIf { it.isNotBlank() } ?: "Camera $n")
            }
        }.getOrDefault(emptyList())
        if (analog.isNotEmpty()) return analog
        throw IOException("The DVR did not report any cameras.")
    }

    suspend fun snapshot(channel: Int): ByteArray = snapshotGate.withPermit {
        request("GET", "/ISAPI/Streaming/channels/${channel}01/picture")
    }

    suspend fun storage(): List<Hdd> =
        xml("GET", "/ISAPI/ContentMgmt/Storage").all("hdd").map { h ->
            Hdd(
                id = h.text("id") ?: "",
                name = h.text("hddName") ?: "HDD",
                status = h.text("status") ?: "",
                capacityMb = h.text("capacity")?.toLongOrNull() ?: 0,
                freeMb = h.text("freeSpace")?.toLongOrNull() ?: 0,
            )
        }

    /** Pan/tilt/zoom speeds are -100..100; send 0,0,0 to stop. */
    suspend fun ptz(channel: Int, pan: Int, tilt: Int, zoom: Int) {
        request(
            "PUT", "/ISAPI/PTZCtrl/channels/$channel/continuous",
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><PTZData><pan>$pan</pan><tilt>$tilt</tilt><zoom>$zoom</zoom></PTZData>"
        )
    }

    /** All recordings of one camera on one day (DVR local time), oldest first. */
    suspend fun searchDay(channel: Int, day: LocalDate): List<RecordingSegment> {
        val out = mutableListOf<RecordingSegment>()
        val searchId = UUID.randomUUID().toString().uppercase()
        val start = day.atStartOfDay().format(ISO)
        val end = day.atTime(23, 59, 59).format(ISO)
        var position = 0
        for (page in 0 until 50) {
            val body = """<?xml version="1.0" encoding="UTF-8"?>
<CMSearchDescription>
<searchID>$searchId</searchID>
<trackList><trackID>${channel}01</trackID></trackList>
<timeSpanList><timeSpan><startTime>$start</startTime><endTime>$end</endTime></timeSpan></timeSpanList>
<maxResults>50</maxResults>
<searchResultPostion>$position</searchResultPostion>
<metadataList><metadataDescriptor>//recordType.meta.std-cgi.com</metadataDescriptor></metadataList>
</CMSearchDescription>"""
            val root = xml("POST", "/ISAPI/ContentMgmt/search", body)
            val items = root.all("searchMatchItem")
            for (it in items) {
                val s = parseTime(it.text("startTime")) ?: continue
                val e = parseTime(it.text("endTime")) ?: continue
                val type = it.text("metadataDescriptor")?.substringAfterLast('/') ?: ""
                out += RecordingSegment(s, e, type)
            }
            position += items.size
            if (root.text("responseStatusStrg") != "MORE" || items.isEmpty()) break
        }
        return out.distinct().sortedBy { it.start }
    }

    /**
     * Detection events for one day from the DVR's alarm log (all cameras, oldest first). This works even
     * when the DVR records continuously, as long as detection is switched on for the cameras.
     * "Started"/"Stopped" log pairs are joined into one event with an end time.
     */
    suspend fun searchEvents(day: LocalDate): List<DvrEvent> {
        data class Raw(val time: LocalDateTime, val channel: Int?, val type: String, val stop: Boolean)
        val raws = mutableListOf<Raw>()
        val searchId = UUID.randomUUID().toString().uppercase()
        val start = day.atStartOfDay().format(ISO)
        val end = day.atTime(23, 59, 59).format(ISO)
        var position = 0
        for (page in 0 until 40) {
            val body = """<?xml version="1.0" encoding="UTF-8"?>
<CMSearchDescription>
<searchID>$searchId</searchID>
<metaId>log.std-cgi.com/Alarm</metaId>
<timeSpanList><timeSpan><startTime>$start</startTime><endTime>$end</endTime></timeSpan></timeSpanList>
<maxResults>100</maxResults>
<searchResultPostion>$position</searchResultPostion>
</CMSearchDescription>"""
            val root = xml("POST", "/ISAPI/ContentMgmt/logSearch", body)
            val items = root.all("searchMatchItem")
            if (page == 0) Log.d(TAG, "logSearch: ${items.size} items; first: ${items.firstOrNull()?.let(::describe)}")
            for (it in items) {
                val d = it.all("logDescriptor").firstOrNull() ?: it
                val time = parseTime(d.text("StartDateTime") ?: d.text("startTime") ?: d.text("time") ?: d.text("dateTime"))
                    ?: continue
                // e.g. "log.hikvision.com/Alarm/motionStart/1" or ".../Alarm/Motion Detection Started"
                val segs = (d.text("metaId") ?: "").split('/')
                val at = segs.indexOfFirst { it.equals("Alarm", ignoreCase = true) }
                val minor = (if (at >= 0) segs.getOrNull(at + 1) else segs.lastOrNull { it.any(Char::isLetter) })?.trim().orEmpty()
                if (minor.isBlank()) continue
                val lower = minor.lowercase()
                if ("exception" in lower || "login" in lower || "logout" in lower) continue
                val stop = Regex("(stop|stopped|end|ended)$").containsMatchIn(lower.trim())
                val base = minor.replace(Regex("(?i)\\s*(started|start|stopped|stop|ended|end)$"), "").trim()
                // Smart DVRs add the target, e.g. additionInformation=Human / Vehicle.
                val target = d.text("additionInformation")?.takeIf { it.isNotBlank() && it.length <= 20 }
                val type = if (target != null) "$base:$target" else base
                raws += Raw(time, channelOf(d), type, stop)
            }
            position += items.size
            if (root.text("responseStatusStrg") != "MORE" || items.isEmpty()) break
        }
        // Join each start with the next stop of the same camera and type.
        val sorted = raws.sortedBy { it.time }
        val used = BooleanArray(sorted.size)
        val out = mutableListOf<DvrEvent>()
        for ((i, r) in sorted.withIndex()) {
            if (r.stop) continue
            var endAt: LocalDateTime? = null
            for (j in i + 1 until sorted.size) {
                val s = sorted[j]
                if (!used[j] && s.stop && s.channel == r.channel &&
                    s.type.substringBefore(':').equals(r.type.substringBefore(':'), ignoreCase = true)
                ) {
                    used[j] = true; endAt = s.time; break
                }
            }
            out += DvrEvent(r.time, endAt, r.channel, r.type)
        }
        // Motion fires in bursts: merge events of the same camera and kind less than 15 s apart.
        val merged = mutableListOf<DvrEvent>()
        for (e in out.sortedBy { it.time }) {
            val i = merged.indexOfLast { it.channel == e.channel && it.label == e.label }
            val prev = merged.getOrNull(i)
            if (prev != null && !e.time.isAfter((prev.end ?: prev.time).plusSeconds(15))) {
                val newEnd = listOfNotNull(prev.end, e.end, e.time).maxOrNull()
                merged[i] = prev.copy(end = newEnd)
            } else merged += e
        }
        return merged
    }

    /**
     * The DVR's live alert feed (multipart XML). Emits active detection alerts until cancelled and
     * reconnects after network errors. It stops for good if the DVR rejects the login, so a wrong
     * password can't lock the account by retrying.
     */
    fun alerts(): Flow<DvrEvent> = flow {
        val streamHttp = http.newBuilder().readTimeout(90, TimeUnit.SECONDS).build()
        var backoff = 5_000L
        while (true) {
            try {
                val req = Request.Builder().url("$base/ISAPI/Event/notification/alertStream").get().build()
                streamHttp.newCall(req).execute().use { r ->
                    if (r.code == 401 || r.code == 403 || r.code == 404) throw IsapiException(r.code, "alertStream HTTP ${r.code}")
                    if (!r.isSuccessful) throw IOException("alertStream HTTP ${r.code}")
                    backoff = 5_000L
                    val src = r.body?.source() ?: throw IOException("no body")
                    val buf = StringBuilder()
                    var inAlert = false
                    while (true) {
                        val line = src.readUtf8Line() ?: break
                        if (!inAlert && line.contains("<EventNotificationAlert")) { inAlert = true; buf.setLength(0) }
                        if (inAlert) buf.append(line).append('\n')
                        if (inAlert && line.contains("</EventNotificationAlert>")) {
                            inAlert = false
                            parseAlert(buf.substring(buf.indexOf("<EventNotificationAlert")))?.let { emit(it) }
                        }
                    }
                }
            } catch (e: IsapiException) {
                Log.w(TAG, "Live alerts unavailable: ${e.message}")
                return@flow
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "alertStream dropped: ${e.javaClass.simpleName}; retrying")
            }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(60_000L)
        }
    }.flowOn(Dispatchers.IO)

    private fun parseAlert(xmlText: String): DvrEvent? = runCatching {
        val e = parseXml(xmlText)
        val state = e.text("eventState")?.lowercase()
        val type = e.text("eventType") ?: return null
        // Inactive alerts include the DVR's ~10 s "videoloss inactive" heartbeat.
        if (state != "active") return null
        val time = parseTime(e.text("dateTime")) ?: LocalDateTime.now()
        DvrEvent(time, null, channelOf(e), type)
    }.getOrNull()

    /** Camera number from whichever field this firmware uses ("1", "A1", "D2", "Camera 01"…). */
    private fun channelOf(e: Element): Int? {
        for (tag in listOf("channelID", "dynChannelID", "channel", "localID", "channelNo", "inputIOPortID")) {
            val v = e.text(tag) ?: continue
            Regex("\\d+").find(v)?.value?.toIntOrNull()?.let { if (it in 1..256) return it }
        }
        val all = e.textContent ?: return null
        return Regex("(?i)(?:camera\\s*|\\[?[AD])(\\d{1,3})\\b").find(all)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun describe(e: Element): String {
        val parts = mutableListOf<String>()
        val nl = e.getElementsByTagName("*")
        for (i in 0 until minOf(nl.length, 24)) {
            val n = nl.item(i) as Element
            if (n.childNodes.length == 1) parts += "${n.tagName}=${n.textContent.trim().take(60)}"
        }
        return parts.joinToString(", ")
    }

    fun liveUrl(channel: Int, subStream: Boolean): String =
        "${rtspBase()}/Streaming/Channels/${channel}0${if (subStream) 2 else 1}"

    fun playbackUrl(channel: Int, from: LocalDateTime, to: LocalDateTime): String =
        "${rtspBase()}/Streaming/tracks/${channel}01/?starttime=${from.format(RTSP_TIME)}&endtime=${to.format(RTSP_TIME)}"

    private fun rtspBase() =
        "rtsp://${Uri.encode(cfg.username)}:${Uri.encode(cfg.password)}@${cfg.host}:${cfg.rtspPort}"

    companion object {
        private const val TAG = "LanCam"
        private val ISO: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
        private val RTSP_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

        /** DVRs report wall-clock time (often with a misleading 'Z'); keep it as local time. */
        fun parseTime(s: String?): LocalDateTime? =
            s?.trim()?.takeIf { it.length >= 19 }?.let { runCatching { LocalDateTime.parse(it.substring(0, 19)) }.getOrNull() }
    }
}

internal fun parseXml(s: String): Element =
    DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
        .newDocumentBuilder().parse(InputSource(StringReader(s.trimStart('﻿', ' ', '\n', '\r')))).documentElement

internal fun Element.all(tag: String): List<Element> {
    val nl = getElementsByTagName(tag)
    return (0 until nl.length).map { nl.item(it) as Element }
}

internal fun Element.text(tag: String): String? = all(tag).firstOrNull()?.textContent?.trim()
