package pub.mkm.denoise

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
import javax.net.SocketFactory

/** The Mac's host key is not the one we trust: [key] is new, or, if [changed], a different one. */
class HostKeyException(val key: PublicKey, val changed: Boolean) : IOException("host key not trusted")

/** The Mac doesn't know this phone's key. Trying again won't help. */
class RefusedException(message: String) : IOException(message)

/** One SSH connection to the Mac. */
class Mac private constructor(private val ssh: SshClient) {
    companion object {
        /** Connects and logs in. [trusted] is the host key accepted before, or null. */
        suspend fun connect(user: String, host: String, port: Int, key: PhoneKey, trusted: PublicKey?): Mac {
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
                when (val r = ssh.authenticate(user, KeyAuth(key))) {
                    AuthResult.Success -> {}
                    is AuthResult.Failure -> throw RefusedException("The Mac refused this phone's key for $user. Is it in ~/.ssh/authorized_keys?")
                    is AuthResult.Error -> throw IOException(r.message, r.cause)
                }
                return Mac(ssh)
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

    private class KeyAuth(private val key: PhoneKey) : AuthHandler {
        override suspend fun onPublicKeysNeeded() = listOf(AuthPublicKey(PhoneKey.TYPE, key.blob))
        override suspend fun onSignatureRequest(key: AuthPublicKey, dataToSign: ByteArray) = this.key.sign(dataToSign)
        override suspend fun onKeyboardInteractivePrompt(name: String, instruction: String, prompts: List<KeyboardInteractiveCallback.Prompt>): List<String>? = null
        override suspend fun onPasswordNeeded(): String? = null
    }

    suspend fun disconnect() = ssh.disconnect()

    /** Returns when the connection drops. A dead network says nothing, so ask [alive] now and then too. */
    suspend fun dropped() {
        ssh.disconnectedFlow.first()
    }

    /** Whether the Mac still answers. */
    suspend fun alive(): Boolean = withTimeoutOrNull(4_000) {
        when (ssh.ping()) {
            is PingResult.Success -> true
            PingResult.NotSupported -> runCatching { run("true") }.getOrNull() != null
            else -> false
        }
    } ?: false

    private suspend fun start(command: String): SshSession {
        val s = ssh.openSession() ?: throw IOException("The SSH connection is gone, or has too many terminals open")
        try {
            if (!s.requestExec(command)) throw IOException("The Mac refused to run a command")
        } catch (e: Throwable) {
            s.close()
            throw e
        }
        return s
    }

    /**
     * Runs [command] and returns what it prints, or null if it fails. [via] is the ssh
     * destination of a Host to run it on, or null for the Mac itself.
     */
    suspend fun run(command: String, via: String? = null): String? = read(command, via)?.let { String(it).trim() }

    suspend fun read(command: String, via: String? = null): ByteArray? =
        start(if (via == null) command else "$HOP -- ${quote(via)} ${quote(command)}").use { s ->
            val out = ByteArrayOutputStream()
            for (chunk in s.stdout) out.write(chunk)
            out.toByteArray().takeIf { (s.exitInfo.await() as? SessionExit.Status)?.code == 0L }
        }

    /**
     * Connects to a Unix socket, on the Mac or, [via] it, on a Host.
     *
     * ponytail: runs `nc -U`, because cbssh can't open direct-streamlocal channels yet. Each
     * one is a session, and sshd allows 10 at a time (MaxSessions). denoise needs one for
     * dennet and one or two for the tab on screen. Replace it when cbssh can.
     */
    suspend fun socket(path: String, via: String? = null): SshSession =
        start(if (via == null) "nc -U ${quote(path)}" else "$HOP -W ${quote(path)} -- ${quote(via)}")

    /** Connects to a TCP port, as seen from the Mac or from a Host. */
    suspend fun tcp(host: String, port: Int, via: String? = null): SshSession =
        start(if (via == null) "nc ${quote(host)} $port" else "$HOP -W ${quote("$host:$port")} -- ${quote(via)}")

    /**
     * The size of a den's terminal, as columns and rows.
     *
     * ponytail: asks the tty of den's program, for dens started before den told its clients
     * the size. It doesn't notice later changes. Drop it when no such den is left.
     */
    suspend fun size(pid: Int, via: String?): Pair<Int, Int> {
        val out = run("sh -c 'stty size < /dev/$(ps -o tty= -p $pid | tr -d \" \")'", via)
        val n = out?.split(" ")?.mapNotNull { it.toIntOrNull() }
        if (n?.size != 2) throw IOException("Can't find the terminal's size")
        return n[1] to n[0]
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
