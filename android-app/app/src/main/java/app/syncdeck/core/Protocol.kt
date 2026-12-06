package app.syncdeck.core

object Protocol {
    const val UDP_PORT = 45454   // discovery
    const val HTTP_PORT = 45455  // pairing / API (files + streaming arrive in Milestone 2)
    const val UDP_INPUT_PORT = 45457 // trackpad and game pad
    const val VERSION = 1
}

data class Self(val id: String, val name: String, val type: String) // type: pc | phone | tv

data class Device(
    val id: String,
    val name: String,
    val type: String,
    val ip: String,
    val port: Int,
    val lastSeen: Long
)

data class Peer(val id: String, val name: String, val type: String, val token: String)
