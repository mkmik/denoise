package pub.mkm.denoise

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.connectbot.sshlib.AuthHandler
import org.connectbot.sshlib.AuthPublicKey
import org.connectbot.sshlib.AuthResult
import org.connectbot.sshlib.ConnectResult
import org.connectbot.sshlib.HostKeyVerifier
import org.connectbot.sshlib.KeyboardInteractiveCallback
import org.connectbot.sshlib.PingResult
import org.connectbot.sshlib.PublicKey
import org.connectbot.sshlib.SessionExit
import org.connectbot.sshlib.SshClient
import org.connectbot.sshlib.SshClientConfig
import org.connectbot.sshlib.SshSession
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory

/** The Mac's host key is not the one we trust: [key] is new, or, if [changed], a different one. */
class HostKeyException(val key: PublicKey, val changed: Boolean) : IOException("host key not trusted")

/** The Mac doesn't know this phone's key. Trying again won't help. */
class RefusedException(message: String) : IOException(message)

/** One SSH connection to the Mac. */
class Mac private constructor(private val ssh: SshClient, private val makeRoom: suspend () -> Unit) {
    companion object {
        /**
         * Connects and logs in with the public key [blob], for which [sign] signs. [trusted] is
         * the host key accepted before, or null. [makeRoom] closes something that is open, if it
         * can: sshd allows only so many commands at a time (MaxSessions, 10 unless changed).
         */
        suspend fun connect(address: Address, blob: ByteArray, sign: (ByteArray) -> ByteArray, trusted: PublicKey?, makeRoom: suspend () -> Unit): Mac {
            val ssh = open(address, trusted)
            try {
                when (val r = ssh.authenticate(address.user, KeyAuth(blob, sign))) {
                    AuthResult.Success -> {}
                    is AuthResult.Failure -> throw RefusedException("The Mac refused this phone's key for ${address.user}. Is it in ~/.ssh/authorized_keys?")
                    is AuthResult.Error -> throw IOException(r.message, r.cause)
                }
                return Mac(ssh, makeRoom)
            } catch (e: Throwable) {
                ssh.disconnect()
                throw e
            }
        }

        /**
         * Whether the machine lets the public key [blob] in. With [sign] it logs in to find out.
         * Without, it only asks, which needs no unlock and starts nothing there.
         */
        suspend fun accepts(address: Address, blob: ByteArray, sign: ((ByteArray) -> ByteArray)?, trusted: PublicKey?): Boolean {
            val ssh = open(address, trusted)
            try {
                // Only a key that would do has to sign.
                var good = false
                val r = ssh.authenticate(address.user, KeyAuth(blob) { data ->
                    good = sign == null
                    sign?.invoke(data)
                })
                if (r is AuthResult.Error) throw IOException(r.message, r.cause)
                return good || r == AuthResult.Success
            } finally {
                // Also when nobody waits any more, but not for long: the network can be dead.
                withContext(NonCancellable) { withTimeoutOrNull(2_000) { ssh.disconnect() } }
            }
        }

        /** Connects, up to where one has to log in. */
        private suspend fun open(address: Address, trusted: PublicKey?): SshClient {
            val (_, host, port) = address
            val ssh = SshClient(SshClientConfig {
                this.host = host
                this.port = port
                enableCompression = true
                // By default cbssh hangs up when a command ends and nothing else is open.
                autoDisconnectOnLastChannelClose = false
                hostKeyVerifier = object : HostKeyVerifier {
                    override suspend fun verify(key: PublicKey) = key == trusted
                }
            })
            try {
                // cbssh opens the socket on the caller's thread, and Android forbids that on the main one.
                when (val r = withContext(Dispatchers.IO) { ssh.connect() }) {
                    ConnectResult.Success -> {}
                    is ConnectResult.HostKeyRejected -> throw HostKeyException(r.key, changed = trusted != null)
                    is ConnectResult.TransportError -> throw IOException("Can't reach $host:$port. Is the Mac awake, and Tailscale on? (${r.cause.message})", r.cause)
                    is ConnectResult.AlgorithmMismatch -> throw IOException(r.message)
                    is ConnectResult.ProtocolError -> throw IOException(r.message, r.cause)
                }
                return ssh
            } catch (e: Throwable) {
                ssh.disconnect()
                throw e
            }
        }

        /** Reaches a Host the way dennet does (dialSSH in its internal/server/remote.go). */
        private const val HOP = "ssh -o BatchMode=yes -o ServerAliveInterval=15"

        /** [s] as one word for a shell. */
        fun quote(s: String) = "'${s.replace("'", "'\\''")}'"
    }

    /** Logs in with one key. If [sign] returns null, not even with that. */
    private class KeyAuth(private val blob: ByteArray, private val sign: (ByteArray) -> ByteArray?) : AuthHandler {
        override suspend fun onPublicKeysNeeded() = listOf(AuthPublicKey(PhoneKey.TYPE, blob))
        override suspend fun onSignatureRequest(key: AuthPublicKey, dataToSign: ByteArray) = sign(dataToSign)
        override suspend fun onKeyboardInteractivePrompt(name: String, instruction: String, prompts: List<KeyboardInteractiveCallback.Prompt>): List<String>? = null
        override suspend fun onPasswordNeeded(): String? = null
    }

    /** For what has to go on when the one who asked for it is cancelled. Never cancelled itself. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val gone = CompletableDeferred<Unit>()
    private val watching = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        ssh.disconnectedFlow.first()
        gone.complete(Unit)
    }

    /** Completes when the connection drops. A dead network says nothing, so ask [alive] now and then too. */
    val dropped: Deferred<Unit> get() = gone

    suspend fun disconnect() {
        gone.complete(Unit)
        watching.cancel()
        ssh.disconnect()
    }

    /** Whether the Mac answers within [millis]. */
    suspend fun alive(millis: Long): Boolean {
        // Apart from us, because cbssh may not let go of a ping on a dead connection.
        val answer = scope.async {
            runCatching {
                when (ssh.ping()) {
                    is PingResult.Success -> true
                    PingResult.NotSupported -> run("true") != null
                    else -> false
                }
            }.getOrDefault(false)
        }
        return !gone.isCompleted && withTimeoutOrNull(millis) { answer.await() } ?: false
    }

    /**
     * Runs [command]. When the caller is cancelled in the middle of this, it still goes on to the
     * end, and is then closed. cbssh can forget a session that it is told to cancel while it opens.
     * The Mac's answer then looks like a mistake to it, and it hangs up the whole connection.
     * Only when the Mac refuses it does it stop there, to leave the room to those still wanted.
     */
    private suspend fun start(command: String): SshSession {
        val wanted = AtomicBoolean(true)
        val opening = scope.async { open(command, wanted::get) }
        try {
            return opening.await()
        } catch (e: CancellationException) {
            wanted.set(false)
            scope.launch { runCatching { opening.await() }.getOrNull()?.close() }
            throw e
        }
    }

    private suspend fun open(command: String, wanted: () -> Boolean): SshSession {
        for (i in 0 until 20) {
            val s = ssh.openSession()
            if (s == null) {
                // sshd refused, or nothing is there any more. What was closed takes a moment to end.
                if (gone.isCompleted || !wanted()) break
                if (i % 5 == 0) makeRoom()
                delay(100)
                continue
            }
            try {
                if (!s.requestExec(command)) throw IOException("The Mac refused to run a command")
                return s
            } catch (e: Throwable) {
                s.close()
                // Not ours: nobody cancels us.
                throw if (e is CancellationException) IOException("The SSH connection is gone", e) else e
            }
        }
        throw IOException(if (gone.isCompleted) "The SSH connection is gone" else "The Mac allows no more terminals at once")
    }

    /**
     * Runs [command] and returns what it prints, or null if it fails. [via] is the ssh
     * destination of a Host to run it on, or null for the Mac itself. The command can read [input].
     */
    suspend fun run(command: String, via: String? = null, input: ByteArray? = null): String? = read(command, via, input)?.let { String(it).trim() }

    suspend fun read(command: String, via: String? = null, input: ByteArray? = null): ByteArray? {
        val out = ByteArrayOutputStream()
        return if (read(command, via, input, out::write)) out.toByteArray() else null
    }

    /** Hands what [command] prints to [take], piece by piece, and returns whether it went well. */
    suspend fun read(command: String, via: String? = null, input: ByteArray? = null, take: (ByteArray) -> Unit): Boolean =
        start(on(via, command)).use { s ->
            coroutineScope {
                // At the same time, because the command may end without reading all of it. How it ends says whether that is bad.
                val writing = input?.let { launch { runCatching { s.write(it) } } }
                for (chunk in s.stdout) take(chunk)
                writing?.cancel()
                (s.exitInfo.await() as? SessionExit.Status)?.code == 0L
            }
        }

    private fun on(via: String?, command: String) = if (via == null) command else "$HOP -- ${quote(via)} ${quote(command)}"

    /**
     * Connects to a Unix socket, on the Mac or, [via] it, on a Host.
     *
     * ponytail: runs `nc -U`, because cbssh can't open direct-streamlocal channels yet. Each
     * one is a session, and sshd allows 10 at a time (MaxSessions). [Terminals] closes old ones
     * when that is too few. Replace it when cbssh can.
     */
    suspend fun socket(path: String, via: String? = null): SshSession =
        start(if (via == null) "nc -U ${quote(path)}" else "$HOP -W ${quote(path)} -- ${quote(via)}")

    /** Connects to a TCP port, as seen from the Mac or from a Host. */
    suspend fun tcp(host: String, port: Int, via: String? = null): SshSession =
        start(if (via == null) "nc ${quote(host)} $port" else "$HOP -W ${quote("$host:$port")} -- ${quote(via)}")

    /**
     * The size of a den's terminal, as columns and rows: now, and again every second for as long
     * as someone collects it. After that, the next line that it prints ends it.
     *
     * ponytail: asks the tty of den's program, for dens started before den told its clients
     * the size. Drop it when no such den is left.
     */
    fun sizes(pid: Int, via: String?): Flow<Pair<Int, Int>> = flow {
        val ask = "sh -c 't=/dev/$(ps -o tty= -p $pid | tr -d \" \"); while s=$(stty size < \$t) && echo \"\$s\"; do sleep 1; done'"
        start(on(via, ask)).use { s ->
            var text = ""
            for (chunk in s.stdout) {
                val lines = (text + String(chunk)).split("\n")
                text = lines.last()
                for (line in lines.dropLast(1)) {
                    val n = line.trim().split(" ").mapNotNull { it.toIntOrNull() }
                    if (n.size == 2) emit(n[1] to n[0])
                }
            }
        }
    }
}

/** Lets OkHttp use what [open] opens as if it were a socket. The host is up to [open]. */
class SshSockets(private val open: suspend (port: Int) -> SshSession) : SocketFactory() {
    override fun createSocket(): Socket = SshSocket(open)
    override fun createSocket(host: String?, port: Int) = createSocket()
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int) = createSocket()
    override fun createSocket(host: InetAddress?, port: Int) = createSocket()
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int) = createSocket()
}

private class SshSocket(private val open: suspend (port: Int) -> SshSession) : Socket() {
    @Volatile private var session: SshSession? = null
    @Volatile private var closed = false
    @Volatile private var timeout = 0

    /** OkHttp interrupts its threads to cancel, and expects an IOException then. */
    private fun <T> blocking(body: suspend () -> T): T = try {
        runBlocking { body() }
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw InterruptedIOException("interrupted").initCause(e)
    }

    override fun connect(endpoint: SocketAddress?) = connect(endpoint, 0)
    override fun connect(endpoint: SocketAddress?, timeout: Int) {
        val s = blocking { open((endpoint as InetSocketAddress).port) }
        session = s
        if (closed) {
            s.close()
            throw SocketException("closed")
        }
    }

    private val input = object : InputStream() {
        private var chunk = ByteArray(0)
        private var pos = 0

        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (pos == chunk.size) {
                val s = session?.takeUnless { closed } ?: throw SocketException("closed")
                val wait = timeout
                val next = blocking {
                    if (wait == 0) s.stdout.receiveCatching()
                    else withTimeoutOrNull(wait.toLong()) { s.stdout.receiveCatching() }
                } ?: throw SocketTimeoutException()
                chunk = next.getOrNull() ?: return -1
                pos = 0
            }
            val n = minOf(len, chunk.size - pos)
            chunk.copyInto(b, off, pos, pos + n)
            pos += n
            return n
        }

        override fun available() = chunk.size - pos
        override fun close() = this@SshSocket.close()
    }

    private val output = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            val s = session?.takeUnless { closed } ?: throw SocketException("closed")
            try {
                blocking { s.write(b.copyOfRange(off, off + len)) }
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                throw IOException(e)
            }
        }

        override fun close() = this@SshSocket.close()
    }

    override fun getInputStream(): InputStream = input
    override fun getOutputStream(): OutputStream = output
    override fun close() {
        closed = true
        session?.close()
    }

    override fun isConnected() = session != null
    override fun isClosed() = closed
    override fun isBound() = isConnected
    override fun isInputShutdown() = closed
    override fun isOutputShutdown() = closed
    override fun shutdownInput() {}
    override fun shutdownOutput() {}
    override fun setSoTimeout(timeout: Int) {
        this.timeout = timeout
    }

    override fun getSoTimeout() = timeout
    override fun setTcpNoDelay(on: Boolean) {}
    override fun getRemoteSocketAddress(): SocketAddress = InetSocketAddress.createUnresolved("mac", 0)
    override fun toString() = "SshSocket"
}
