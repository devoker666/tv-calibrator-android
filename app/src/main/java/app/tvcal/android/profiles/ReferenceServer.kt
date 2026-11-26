package app.tvcal.android.profiles

import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Serves the patch page for "profile against a reference display": the laptop opens
 * http://<phone>:<port>/ in its browser and shows whatever colour the phone asks for, so the phone knows
 * exactly what is on screen for each reading. Plain HTTP on the local network, only while the profiling
 * screen is open.
 */
class ReferenceServer {
    @Volatile private var socket: ServerSocket? = null
    @Volatile private var seq = 0
    @Volatile private var css = "rgb(0,0,0)"
    @Volatile private var note = "Waiting for the phone…"

    /** The last patch the page says it has drawn. */
    @Volatile var acked = -1
        private set

    /** When the page last asked what to show (System.nanoTime), 0 if never. */
    @Volatile var lastSeen = 0L
        private set

    val port: Int get() = socket?.localPort ?: 0
    val connected: Boolean get() = lastSeen != 0L && System.nanoTime() - lastSeen < 2_000_000_000L

    /** Starts listening; returns the port, or 0 if it couldn't. */
    fun start(): Int {
        if (socket != null) return port
        val s = listOf(8787, 8788, 0).firstNotNullOfOrNull { p -> runCatching { ServerSocket(p) }.getOrNull() } ?: return 0
        socket = s
        thread(name = "tvcal.reference", isDaemon = true) {
            while (!s.isClosed) {
                val client = try {
                    s.accept()
                } catch (e: Exception) {
                    break
                }
                thread(isDaemon = true) { runCatching { answer(client) } }
            }
        }
        return s.localPort
    }

    fun stop() {
        runCatching { socket?.close() }
        socket = null
        lastSeen = 0
    }

    /** Asks the page for a colour (with words shown only on black, before the run). Returns its number. */
    fun show(colour: String, text: String = ""): Int {
        css = colour
        note = text
        seq += 1
        return seq
    }

    private fun answer(client: Socket) {
        client.use { c ->
            c.soTimeout = 3000
            val line = c.getInputStream().bufferedReader().readLine() ?: return
            val path = line.split(" ").getOrNull(1) ?: "/"
            val (type, body) = when {
                path.startsWith("/state") -> {
                    lastSeen = System.nanoTime()
                    "application/json" to """{"seq":$seq,"css":"$css","note":"${note.replace("\"", "'")}"}"""
                }
                path.startsWith("/ack") -> {
                    path.substringAfter("seq=", "").toIntOrNull()?.let { acked = it }
                    "application/json" to "{}"
                }
                path == "/" || path.startsWith("/?") -> "text/html; charset=utf-8" to page
                else -> "text/plain" to ""
            }
            val bytes = body.toByteArray()
            val head = "HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\n" +
                "Cache-Control: no-store\r\nConnection: close\r\n\r\n"
            c.getOutputStream().apply {
                write(head.toByteArray())
                write(bytes)
                flush()
            }
        }
    }

    companion object {
        /** This phone's address on the Wi-Fi network, or null when it isn't on one. */
        fun localAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.asSequence() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()

        // The colours are plain CSS rgb(), which browsers treat as sRGB and the laptop's colour management
        // turns into the right light for its own panel.
        private val page = """
<!doctype html><html><head><meta charset="utf-8"><title>TV Calibrator reference patches</title>
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}
#t{position:fixed;inset:0;display:flex;flex-direction:column;align-items:center;justify-content:center;
color:#9aa;font:20px -apple-system,system-ui,sans-serif;text-align:center;gap:18px;padding:40px}
button{font:inherit;padding:12px 26px;border-radius:999px;border:1px solid #4bb;background:none;color:#fff}
.run{cursor:none}.run #t{display:none}</style></head>
<body><div id="t"><div id="n">Connecting to the phone…</div>
<button onclick="document.documentElement.requestFullscreen()">Full screen</button>
<div style="font-size:15px">Keep this window in front. True Tone and Night Shift off, automatic brightness off.</div></div>
<script>
let seq=-1;
async function tick(){
  try{
    const s=await (await fetch('/state',{cache:'no-store'})).json();
    if(s.seq!==seq){
      seq=s.seq;
      document.body.style.background=s.css;
      document.getElementById('n').textContent=s.note;
      document.body.className=s.note?'':'run';
      requestAnimationFrame(()=>requestAnimationFrame(()=>fetch('/ack?seq='+seq,{cache:'no-store'})));
    }
  }catch(e){document.body.className='';document.getElementById('n').textContent='Lost the phone. Is the app still open?';}
  setTimeout(tick,120);
}
tick();
</script></body></html>
""".trimIndent()
    }
}
