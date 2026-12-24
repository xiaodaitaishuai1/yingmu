package com.aiyifan.app.core.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.BindException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

internal class LanLink(
    context: Context,
    private val tv: Boolean,
    private val exchange: suspend (String?) -> String,
) {
    private val app = context.applicationContext
    private val binding = LanBinding(context.noBackupFilesDir, tv)
    private val discovery by lazy { LanDiscovery(app) }
    private val identity by lazy { LanIdentity() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val code = MutableStateFlow<String?>(null)
    private val message = MutableStateFlow("未配对")
    private val bound = MutableStateFlow(false)
    val qr = code.asStateFlow()
    val status = message.asStateFlow()
    val paired = bound.asStateFlow()

    private val synced = MutableStateFlow<Long?>(null)
    val lastSync = synced.asStateFlow()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var record: LanRecord? = null
    private val peer get() = record?.peer
    val bindingSession: String
        get() = MessageDigest.getInstance("SHA-256").digest(checkNotNull(peer).secret.toByteArray()).hexString()

    // For instrumented tests only. Never include exception text, device addresses or frame contents.
    @Volatile internal var failureType: String? = null
        private set

    private fun rememberFailure(error: Exception) {
        failureType = generateSequence<Throwable>(error) { it.cause }.take(4).joinToString(" / ") { cause ->
            val location = cause.stackTrace.firstOrNull { it.className.startsWith("com.aiyifan.app.core.sync.") }
            "${cause.javaClass.simpleName}@${location?.methodName}:${location?.lineNumber}"
        }
    }
    private val visibilityRevision = AtomicLong()
    @Volatile private var requestedVisible = false
    @Volatile private var showing = false
    private enum class Action { START, STOP, VISIBILITY, PAIR, UNPAIR }
    private class Command(val action: Action, val qr: String? = null, val revision: Long = 0)
    private val actions = Channel<Command>(Channel.UNLIMITED)

    fun start() { actions.trySend(Command(Action.START)) }
    fun stop() {
        code.value = null
        actions.trySend(Command(Action.STOP))
    }
    fun showPairing() {
        if (!tv || requestedVisible) return
        requestedVisible = true
        actions.trySend(Command(Action.VISIBILITY, revision = visibilityRevision.incrementAndGet()))
    }
    fun hidePairing() {
        if (!tv || !requestedVisible) return
        requestedVisible = false
        code.value = null
        actions.trySend(Command(Action.VISIBILITY, revision = visibilityRevision.incrementAndGet()))
    }
    fun pair(qr: String) { if (!tv) actions.trySend(Command(Action.PAIR, qr)) }
    fun syncNow() { if (!tv && bound.value) wake.trySend(Unit) }
    fun unpair() { actions.trySend(Command(Action.UNPAIR)) }

    init {
        scope.launch {
            runCatching { binding.read() }.onSuccess {
                record = it
                synced.value = it?.syncedAt
                bound.value = it != null
                if (it != null) message.value = "已配对，等待连接"
            }.onFailure { message.value = "无法读取绑定，请重新配对" }

            var running = false
            var worker: Job? = null
            var revocation: Job? = null
            // Only one worker may touch the binding or merge data at a time.
            for (command in actions) {
                val action = command.action
                if (action == Action.START && running) continue
                if (action == Action.PAIR && peer != null) continue
                if (action == Action.VISIBILITY) {
                    if (command.revision != visibilityRevision.get()) continue
                    showing = requestedVisible
                    if (peer != null) continue
                }
                worker?.cancelAndJoin()
                code.value = null
                when (action) {
                    Action.START -> running = true
                    Action.STOP -> {
                        running = false
                        revocation?.cancelAndJoin()
                    }
                    Action.UNPAIR -> {
                        val old = record
                        try {
                            save(null)
                            message.value = "已解除绑定"
                            if (running && !tv && old != null) revocation = launch {
                                runCatching { contact(old, "UNPAIR") }
                            }
                        } catch (_: Exception) {
                            message.value = "解除绑定失败，请重试"
                        }
                    }
                    else -> Unit
                }
                if (!running) continue
                worker = launch {
                    if (tv) listen() else poll(command.qr)
                }
            }
        }
    }

    private fun save(value: LanRecord?) {
        binding.write(value)
        record = value
        synced.value = value?.syncedAt
        bound.value = value != null
    }

    private fun synchronizedAt(address: LanAddress) {
        val saved = checkNotNull(record)
        val now = System.currentTimeMillis()
        val updated = LanPeer(address, saved.peer.pin, saved.peer.secret)
        // Keep exact time in memory. Avoid rewriting the keystore-backed file each poll.
        if (address != saved.peer.address || saved.syncedAt?.div(60_000) != now / 60_000) {
            save(LanRecord(updated, saved.original, now))
        }
        synced.value = now
        val time = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(now))
        message.value = "已同步 · $time"
    }

    private suspend fun listen() {
        while (currentCoroutineContext().isActive && (showing || peer != null)) {
            try {
                val lan = checkNotNull(LanNetwork.current(app))
                if (peer != null && peer?.pin != identity.pin) {
                    save(null)
                    message.value = "电视证书已更新，请重新扫码配对"
                    if (!showing) return
                }
                val server = identity.tls.serverSocketFactory.createServerSocket() as SSLServerSocket
                server.use {
                    it.reuseAddress = true
                    it.soTimeout = 900
                    try {
                        it.bind(InetSocketAddress(lan.link.address, peer?.address?.port ?: 49317), 4)
                    } catch (_: BindException) {
                        it.bind(InetSocketAddress(lan.link.address, 0), 4)
                    }
                    val address = LanAddress(lan.link.address, it.localPort)
                    discovery.publish(identity.pin, it.localPort).use { serve(lan, server, address) }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                rememberFailure(error)
                message.value = "连接不可用，请检查局域网或重新配对"
            } finally {
                code.value = null
            }
            delay(2_000)
        }
    }

    private suspend fun serve(lan: LanNetwork, server: SSLServerSocket, address: LanAddress) {
        val revision = visibilityRevision.get()
        var invitation: LanInvitation? = null
        if (peer != null) message.value = "已配对，等待手机连接"
        while (showing || peer != null) {
            currentCoroutineContext().ensureActive()
            if (LanNetwork.current(app) != lan) return
            if (showing && requestedVisible && peer == null && invitation?.valid(SystemClock.elapsedRealtime()) != true) {
                invitation = LanInvitation(LanPeer(address, identity.pin, lanSecret()), SystemClock.elapsedRealtime())
                if (!requestedVisible || revision != visibilityRevision.get() || !currentCoroutineContext().isActive) return
                code.value = invitation.peer.encode()
                message.value = "请用手机扫码，二维码每 2 分钟更新"
            }
            val socket = try {
                server.accept() as SSLSocket
            } catch (_: SocketTimeoutException) {
                continue
            }
            try {
                socket.withDeadline {
                    if (!lan.contains(socket.inetAddress) || LanNetwork.current(app) != lan) return@withDeadline
                    socket.useClientMode = false
                    val wire = Wire(socket)
                    val request = wire.input.readFrame(160).split(' ')
                    require(request.size == 2)
                    val (verb, token) = request
                    if (verb == "PAIR") {
                        val valid = requestedVisible && revision == visibilityRevision.get() &&
                            showing && peer == null && code.value != null &&
                            invitation?.consume(token, SystemClock.elapsedRealtime()) == true
                        if (!valid) return@withDeadline wire.output.writeFrame("DENIED")
                        code.value = null
                        val newPeer = LanPeer(address, identity.pin, lanSecret())
                        wire.output.writeFrame(newPeer.secret)
                        check(wire.input.readFrame(16) == "SAVED")
                        currentCoroutineContext().ensureActive()
                        check(requestedVisible && showing && LanNetwork.current(app) == lan)
                        save(LanRecord(newPeer))
                        message.value = "已配对"
                        wire.output.writeFrame("OK")
                    } else {
                        val existing = peer
                        if (existing == null || !sameSecret(token, existing.secret)) {
                            return@withDeadline wire.output.writeFrame("DENIED")
                        }
                        when (verb) {
                            "SYNC" -> {
                                wire.output.writeFrame("OK")
                                val data = wire.input.readFrame()
                                currentCoroutineContext().ensureActive()
                                wire.output.writeFrame(exchange(data))
                                check(wire.input.readFrame(16) == "SAVED")
                                synchronizedAt(address)
                            }
                            "UNPAIR" -> {
                                save(null)
                                message.value = "已解除绑定"
                                wire.output.writeFrame("OK")
                            }
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                rememberFailure(error)
            }
        }
    }

    private class InvalidInvitation : Exception()

    private suspend fun poll(scanned: String?) {
        if (scanned != null && peer == null) {
            message.value = "正在配对"
            try {
                contact(LanRecord(LanPeer.parse(scanned)), "PAIR")
            } catch (_: InvalidInvitation) {
                message.value = "二维码已失效，请重新扫码"
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                rememberFailure(error)
                message.value = "配对失败，请检查局域网并重新扫码"
            }
        }
        if (record == null) return
        val manager = app.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var previous: Pair<Network, List<android.net.LinkAddress>>? = null
            private var active = manager?.activeNetwork

            override fun onAvailable(network: Network) {
                if (network != active) wake.trySend(Unit)
                active = network
            }

            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
                val current = network to properties.linkAddresses
                if (previous != null && previous != current) wake.trySend(Unit)
                previous = current
            }

            override fun onLost(network: Network) {
                if (active == network) active = null
                wake.trySend(Unit)
            }
        }
        runCatching { manager?.registerDefaultNetworkCallback(callback) }
        try {
            var manual = false
            while (currentCoroutineContext().isActive) {
                val target = record ?: return
                if (manual || synced.value == null) message.value = "正在同步"
                try {
                    contact(target, "SYNC")
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    rememberFailure(error)
                    message.value = "电视暂不可用，稍后自动重试"
                }
                if (record == null) return
                manual = withTimeoutOrNull(10_000) { wake.receive() } != null
            }
        } finally {
            runCatching { manager?.unregisterNetworkCallback(callback) }
        }
    }

    private suspend fun contact(saved: LanRecord, verb: String) {
        val target = saved.peer
        val lan = checkNotNull(LanNetwork.current(app))
        val tls = pinnedTls(target.pin)
        var authenticated = false
        suspend fun request(address: LanAddress) {
            require(lan.contains(address.ip) && LanNetwork.current(app) == lan)
            val raw = Socket(Proxy.NO_PROXY)
            raw.withDeadline {
                lan.network.bindSocket(raw)
                raw.connect(InetSocketAddress(address.ip, address.port), 2500)
                val socket = tls.socketFactory.createSocket(raw, address.ip.hostAddress, address.port, true)
                socket.use {
                    val wire = Wire(it as SSLSocket)
                    authenticated = true
                    wire.output.writeFrame("$verb ${target.secret}")
                    val reply = wire.input.readFrame(80)
                    when (verb) {
                        "PAIR" -> {
                            if (reply == "DENIED") throw InvalidInvitation()
                            val paired = LanPeer(address, target.pin, reply)
                            currentCoroutineContext().ensureActive()
                            save(LanRecord(paired))
                            wire.output.writeFrame("SAVED")
                            check(wire.input.readFrame(16) == "OK")
                            message.value = "已配对"
                        }
                        "SYNC" -> {
                            if (reply == "DENIED") {
                                save(null)
                                message.value = "电视已解除绑定，请重新扫码"
                                return@withDeadline
                            }
                            check(reply == "OK")
                            wire.output.writeFrame(exchange(null))
                            val response = wire.input.readFrame()
                            currentCoroutineContext().ensureActive()
                            exchange(response)
                            wire.output.writeFrame("SAVED")
                            synchronizedAt(address)
                        }
                    }
                }
            }
        }
        val addresses = listOf(target.address, saved.original).distinct()
        for (address in addresses) {
            try {
                return request(address)
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                // A transaction may have committed once TLS succeeded. Never replay it here.
                if (authenticated || verb == "PAIR") throw failure
            }
        }
        val found = checkNotNull(discovery.find(target.pin, lan))
        check(found !in addresses)
        request(found)
    }

    private class Wire(socket: SSLSocket) {
        init {
            socket.soTimeout = 8_000
            socket.enabledProtocols = socket.supportedProtocols.filter {
                it == "TLSv1.2" || it == "TLSv1.3"
            }.toTypedArray()
            socket.startHandshake()
        }
        val input = DataInputStream(socket.inputStream.buffered())
        val output = DataOutputStream(socket.outputStream.buffered())
    }

    // SO_TIMEOUT only bounds individual reads. Also bound stalled writes and slow senders.
    private suspend fun Socket.withDeadline(block: suspend () -> Unit) = coroutineScope {
        use {
            val watchdog = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    delay(20_000)
                } finally {
                    runCatching { this@withDeadline.close() }
                }
            }
            try {
                block()
            } finally {
                watchdog.cancel()
            }
        }
    }
}
