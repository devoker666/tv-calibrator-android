package app.tvcal.android.lab

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.tvcal.android.camera.CameraMeter
import app.tvcal.android.profiles.DeviceModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder

// Lab mode: matching a new phone model to the pro calibrator.
//
// The Mac lab tool (upstream's mac-lab "TV Calibrator", with a colorimeter) runs "Train the iPhone
// camera": it plays patches, measures each with the colorimeter, and asks the paired phone for a camera
// reading of the same patch. This file is the phone's side of that conversation - the same protocol the
// iPhone app speaks, taking readings with this app's own camera code, so the profile that comes out
// matches exactly what the app runs. Reached from Settings > About.

data class FoundMac(val name: String, val ip: String, val port: Int, val hostName: String? = null) {
    val id: String get() = name + ip
}

class LabLink(private val context: Context, val camera: CameraMeter) {
    var found by mutableStateOf<List<FoundMac>>(emptyList())
        private set
    var host by mutableStateOf<String?>(null)
        private set
    var port by mutableStateOf(8765)
        private set
    var token by mutableStateOf<String?>(null)
        private set
    var macName by mutableStateOf("your Mac")
        private set
    var connected by mutableStateOf(false)
        private set
    var lastError by mutableStateOf("")
        private set
    var readingsSent by mutableStateOf(0)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pollJob: Job? = null
    private var lastSeq = -1
    private var lastMeasure = -1
    private var measuring = false
    private val prefs = context.applicationContext.getSharedPreferences("tvcal", Context.MODE_PRIVATE)
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var discovery: NsdManager.DiscoveryListener? = null
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private val deviceName: String by lazy {
        runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: DeviceModel.identifier
    }

    init {
        host = prefs.getString("lab.host", null)
        port = prefs.getInt("lab.port", 8765)
        token = prefs.getString("lab.token", null)
        macName = prefs.getString("lab.macName", null) ?: "your Mac"
    }

    val isPaired: Boolean get() = host != null && token != null

    fun start() {
        if (isPaired) startPolling() else startBrowsing()
        camera.onLog = { line -> sendLog(line) }
    }

    fun stop() {
        pollJob?.cancel()
        pollJob = null
        stopBrowsing()
        connected = false
        camera.onLog = null
    }

    // finding the Mac (it advertises _tvcal._tcp with its address)

    private fun stopBrowsing() {
        discovery?.let { d -> runCatching { nsd?.stopServiceDiscovery(d) } }
        discovery = null
        resolveQueue.clear()
        resolving = false
    }

    fun startBrowsing() {
        stopBrowsing()
        val manager = nsd ?: return
        found = emptyList()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                scope.launch {
                    resolveQueue.addLast(info)
                    resolveNext()
                }
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                scope.launch { found = found.filter { it.name != info.serviceName } }
            }
        }
        discovery = listener
        runCatching { manager.discoverServices("_tvcal._tcp", NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    /** Android resolves one service at a time. */
    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving) return
        val next = resolveQueue.removeFirstOrNull() ?: return
        val manager = nsd ?: return
        resolving = true
        runCatching {
            manager.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    scope.launch {
                        resolving = false
                        resolveNext()
                    }
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    val txt = info.attributes.mapValues { it.value?.decodeToString() }
                    val ip = txt["ip"] ?: info.host?.hostAddress
                    scope.launch {
                        if (ip != null) {
                            val mac = FoundMac(info.serviceName, ip, txt["port"]?.toIntOrNull() ?: info.port.takeIf { it > 0 } ?: 8765,
                                txt["host"])
                            found = (found.filter { it.id != mac.id } + mac).sortedBy { it.name }
                        }
                        resolving = false
                        resolveNext()
                    }
                }
            })
        }.onFailure {
            resolving = false
        }
    }

    /** Pairs with the code shown in the Mac app's sidebar. Returns null on success, or a message. */
    suspend fun pair(mac: FoundMac, code: String): String? {
        var lastProblem: String? = null
        for (candidate in listOfNotNull(mac.ip, mac.hostName)) {
            val problem = pair(candidate, mac.port, code) ?: return null
            lastProblem = problem
            if (problem != unreachable) return problem
        }
        return lastProblem
    }

    suspend fun pair(host: String, port: Int, code: String): String? {
        val h = host.trim()
        if (h.isEmpty() || h.any { it.isWhitespace() || it == '/' }) return "That address doesn't look right."
        val body = JsonObject(mapOf("code" to JsonPrimitive(code), "device" to JsonPrimitive(deviceName)))
        val (status, text) = try {
            request("http://$h:$port/api/phone/pair", body)
        } catch (e: Exception) {
            return unreachable
        }
        val obj = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
        val tok = obj?.get("token")?.jsonPrimitive?.contentOrNull
        if (status == 200 && tok != null) {
            this.host = h
            this.port = port
            this.token = tok
            this.macName = obj["mac"]?.jsonPrimitive?.contentOrNull ?: h
            prefs.edit().putString("lab.host", h).putInt("lab.port", port).putString("lab.token", tok)
                .putString("lab.macName", macName).apply()
            stopBrowsing()
            startPolling()
            return null
        }
        return obj?.get("error")?.jsonPrimitive?.contentOrNull ?: "The Mac didn't accept the code."
    }

    fun forget() {
        pollJob?.cancel()
        pollJob = null
        host = null
        token = null
        connected = false
        prefs.edit().remove("lab.host").remove("lab.port").remove("lab.token").remove("lab.macName").apply()
        startBrowsing()
    }

    // following the Mac

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                delay(pollOnce())
            }
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private suspend fun pollOnce(): Long {
        val host = host ?: return 1000
        val token = token ?: return 1000
        val url = "http://$host:$port/api/phone/pattern?t=${enc(token)}&ext=0&device=${enc(deviceName)}" +
            "&cam=${if (camera.ready) "1" else "0"}&model=${enc(DeviceModel.identifier)}"
        try {
            val (status, text) = request(url, null)
            if (status == 403) {      // the Mac forgot this phone
                forget()
                return 1000
            }
            val obj = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return 1000
            connected = true
            lastError = ""
            val seq = obj["seq"]?.jsonPrimitive?.intOrNull
            if (seq != null && seq != lastSeq) {
                lastSeq = seq
                post("/api/phone/ack", mapOf("seq" to JsonPrimitive(seq)))
            }
            val m = obj["measure"]?.jsonPrimitive?.intOrNull
            if (m != null && m > lastMeasure && !measuring) {
                lastMeasure = m
                measuring = true
                scope.launch { answerMeasurement(m) }
            }
            return 120
        } catch (e: Exception) {
            connected = false
            lastError = if (e is SocketTimeoutException)
                "No answer from $host:$port. Check the Mac's firewall and that both are on the same Wi-Fi."
            else (e.message ?: "Couldn't reach the Mac.")
            return 1000
        }
    }

    private suspend fun request(url: String, body: JsonElement?): Pair<Int, String> = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 3000
            c.readTimeout = 3000
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val status = c.responseCode
            val stream = if (status in 200..299) c.inputStream else c.errorStream
            status to (stream?.use { it.readBytes().decodeToString() } ?: "")
        } finally {
            c.disconnect()
        }
    }

    private suspend fun post(path: String, body: Map<String, JsonElement>) {
        val host = host ?: return
        val token = token ?: return
        runCatching { request("http://$host:$port$path?t=${enc(token)}", JsonObject(body)) }
    }

    /** The Mac asked for a camera reading: take it and send the raw numbers back. */
    private suspend fun answerMeasurement(seq: Int) {
        try {
            val (reading, problem) = camera.measure()
            val body = LinkedHashMap<String, JsonElement>()
            body["seq"] = JsonPrimitive(seq)
            body["ok"] = JsonPrimitive(reading != null)
            body["model"] = JsonPrimitive(DeviceModel.identifier)
            // the Mac tool calls this field "ios": it's just the phone's system version
            body["ios"] = JsonPrimitive("Android ${Build.VERSION.RELEASE}")
            if (reading != null) {
                body["rgb"] = JsonArray(reading.rgb.map { JsonPrimitive(it) })
                body["duration"] = JsonPrimitive(reading.duration)
                body["uneven"] = JsonPrimitive(reading.uneven)
                body["peak"] = JsonPrimitive(reading.peak)
                body["iso"] = JsonPrimitive(reading.settings.iso ?: 0.0)
                body["format"] = JsonPrimitive(reading.settings.format ?: "")
                body["lens"] = JsonPrimitive(reading.settings.lens ?: "")
                reading.settings.aperture?.let { body["aperture"] = JsonPrimitive(it) }
                readingsSent += 1
            } else {
                body["error"] = JsonPrimitive(problem ?: "No reading.")
            }
            post("/api/phone/reading", body)
        } finally {
            measuring = false
        }
    }

    /** Sends a line to the Mac's ~/tvcal/phone.log, for troubleshooting. */
    fun sendLog(line: String) {
        if (!connected) return
        scope.launch {
            post("/api/phone/log", mapOf("line" to JsonPrimitive(line), "model" to JsonPrimitive(DeviceModel.identifier)))
        }
    }

    companion object {
        const val unreachable = "Couldn't reach the Mac. Check that TV Calibrator is open on it and both are on the same Wi-Fi."
    }
}
