package com.aiyifan.app.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.InetAddress

class LanProtocolTest {
    private val ip = InetAddress.getByName("192.168.0.8")
    private val peer = LanPeer(LanAddress(ip, 49317), lanSecret(), lanSecret())

    @Test
    fun `qr validates numeric private endpoint version and secrets`() {
        val code = peer.encode()
        assertEquals(code, LanPeer.parse(code).encode())
        for (invalid in listOf(
            "", code + "|", code.replace("ymtv:1", "ymtv:2"),
            code.replace("49317", "70000"), code.replace(peer.secret, "a"),
            code.replace(peer.pin, "x".repeat(64)),
        ) + listOf("localhost", "127.0.0.1", "8.8.8.8", "192.168.0.256", "169.254.0.1").map {
            code.replace("192.168.0.8", it)
        }) assertThrows(IllegalArgumentException::class.java) { LanPeer.parse(invalid) }
    }

    @Test
    fun `network prefix excludes private addresses on another subnet`() {
        val adjacent = InetAddress.getByName("192.168.1.8")
        assertTrue(sameSubnet(ip, adjacent, 23))
        assertFalse(sameSubnet(ip, adjacent, 24))
        assertFalse(sameSubnet(ip, adjacent, 0))
        assertTrue(sameSubnet(ip, ip, 32))
    }

    @Test
    fun `only matching fresh invitation can be consumed once`() {
        val invite = LanInvitation(peer, 10)
        assertFalse(invite.consume(lanSecret(), 20))
        assertTrue(invite.consume(peer.secret, 120009))
        assertFalse(invite.consume(peer.secret, 120009))
        assertFalse(LanInvitation(peer, 10).consume(peer.secret, 120010))
    }

    @Test
    fun `reconnection retains original QR endpoint and last successful sync`() {
        val moved = LanPeer(LanAddress(InetAddress.getByName("192.168.0.11"), 49317), peer.pin, peer.secret)
        val record = LanRecord(moved, peer.address, 123456L)
        val restored = LanRecord.parse(record.encode())
        assertEquals(moved.address, restored.peer.address)
        assertEquals(peer.address, restored.original)
        assertEquals(123456L, restored.syncedAt)
        assertEquals(peer.address, LanRecord.parse(peer.encode()).original)
    }

    @Test
    fun `frames preserve large utf8 and reject invalid lengths and truncated bodies`() {
        val bytes = ByteArrayOutputStream()
        val text = "单集进度".repeat(10000)
        DataOutputStream(bytes).writeFrame(text)
        assertEquals(text, DataInputStream(bytes.toByteArray().inputStream()).readFrame())
        for (size in listOf(-1, 0, 4194305)) {
            bytes.reset()
            DataOutputStream(bytes).writeInt(size)
            assertThrows(IllegalArgumentException::class.java) {
                DataInputStream(bytes.toByteArray().inputStream()).readFrame()
            }
        }
        bytes.reset()
        DataOutputStream(bytes).writeInt(128)
        assertThrows(EOFException::class.java) { DataInputStream(bytes.toByteArray().inputStream()).readFrame() }
    }
}
