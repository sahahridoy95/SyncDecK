package app.syncdeck.core

import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap

/** Announces this device with UDP broadcast on port 45454 and listens for other devices. */
class Discovery(private val self: Self, private val httpPort: Int) {
    private val devices = ConcurrentHashMap<String, Device>()
    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var running = false
    @Volatile private var gen = 0
    /** When this returns true we stop announcing (switched off / quiet hours). */
    @Volatile var mute: (() -> Boolean)? = null

    fun start() {
        if (running) return
        running = true
        val g = ++gen
        Thread({ run(g) }, "syncdeck-discovery").start()
    }

    fun stop() {
        running = false
        socket?.close()
    }

    private fun beacon(t: String): ByteArray =
        JSONObject().put("t", t).put("v", Protocol.VERSION).put("id", self.id)
            .put("name", self.name).put("type", self.type).put("port", httpPort)
            .toString().toByteArray()

    private fun broadcastAddresses(): List<InetAddress> {
        val out = ArrayList<InetAddress>()
        try {
            out.add(InetAddress.getByName("255.255.255.255"))
            val ifs = NetworkInterface.getNetworkInterfaces()
            while (ifs != null && ifs.hasMoreElements()) {
                val ni = ifs.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) ia.broadcast?.let { out.add(it) }
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun sendAll(s: DatagramSocket, data: ByteArray) {
        if (mute?.invoke() == true) return
        for (addr in broadcastAddresses()) {
            try {
                s.send(DatagramPacket(data, data.size, addr, Protocol.UDP_PORT))
            } catch (_: Exception) {
            }
        }
    }

    private fun run(g: Int) {
        while (running && g == gen) {
            try {
                val s = DatagramSocket(null)
                s.reuseAddress = true
                s.broadcast = true
                s.bind(InetSocketAddress(Protocol.UDP_PORT))
                socket = s
                Thread({ announce(s) }, "syncdeck-announce").start()
                listen(s)
            } catch (_: Exception) {
            }
            if (running && g == gen) Thread.sleep(2000) // Wi-Fi changed or socket failed: try again
        }
    }

    private fun announce(s: DatagramSocket) {
        try {
            for (wait in longArrayOf(0, 150, 250)) { // quick burst: peers appear in about 1 second
                Thread.sleep(wait)
                sendAll(s, beacon("probe"))
            }
            while (running && !s.isClosed) {
                Thread.sleep(2000)
                sendAll(s, beacon("hello"))
            }
        } catch (_: Exception) {
        }
    }

    private fun listen(s: DatagramSocket) {
        val buf = ByteArray(2048)
        while (running && !s.isClosed) {
            val p = DatagramPacket(buf, buf.size)
            s.receive(p)
            try {
                val o = JSONObject(String(p.data, 0, p.length))
                val id = o.optString("id")
                if (id.isEmpty() || id == self.id || o.optInt("v") != Protocol.VERSION) continue
                devices[id] = Device(
                    id, o.optString("name"), o.optString("type"),
                    p.address.hostAddress ?: continue, o.optInt("port", Protocol.HTTP_PORT),
                    System.currentTimeMillis()
                )
                if (o.optString("t") == "probe") {
                    val reply = beacon("hello")
                    s.send(DatagramPacket(reply, reply.size, p.address, Protocol.UDP_PORT))
                }
            } catch (_: Exception) {
            }
        }
    }

    /** Asks one address directly (for networks where broadcast does not pass). The answer arrives like any other beacon. */
    fun probe(ip: String) {
        Thread {
            try {
                val s = socket ?: return@Thread
                val b = beacon("probe")
                s.send(DatagramPacket(b, b.size, InetAddress.getByName(ip.trim()), Protocol.UDP_PORT))
            } catch (_: Exception) {
            }
        }.start()
    }

    fun online(): List<Device> {
        val now = System.currentTimeMillis()
        return devices.values.filter { now - it.lastSeen < 8000 }.sortedBy { it.name }
    }

    fun find(id: String): Device? = devices[id]
}
