package pub.mkm.denoise

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import org.connectbot.sshlib.AuthHandler
import org.connectbot.sshlib.AuthPublicKey
import org.connectbot.sshlib.AuthResult
import org.connectbot.sshlib.ConnectResult
import org.connectbot.sshlib.HostKeyVerifier
import org.connectbot.sshlib.KeyboardInteractiveCallback
import org.connectbot.sshlib.PublicKey
import org.connectbot.sshlib.SessionExit
import org.connectbot.sshlib.SshClient
import org.connectbot.sshlib.SshClientConfig
import org.connectbot.sshlib.SshSession
import java.io.ByteArrayOutputStream
import java.io.IOException

/** The Mac's host key is not the one we trust: [key] is new, or, if [changed], a different one. */
class HostKeyException(val key: PublicKey, val changed: Boolean) : IOException("host key not trusted")

/** One SSH connection to the Mac. */
class Mac private constructor(private val ssh: SshClient) {
    companion object {
        /** Connects and logs in. [trusted] is the host key accepted before, or null. */
        suspend fun connect(user: String, host: String, port: Int, key: PhoneKey, trusted: PublicKey?): Mac {
            val ssh = SshClient(SshClientConfig {
                this.host = host
                this.port = port
                // By default cbssh hangs up when a command ends and nothing else is open.
                autoDisconnectOnLastChannelClose = false
                hostKeyVerifier = object : HostKeyVerifier {
                    override suspend fun verify(key: PublicKey) = key == trusted
                }
            })
            try {
                when (val r = ssh.connect()) {
                    ConnectResult.Success -> {}
                    is ConnectResult.HostKeyRejected -> throw HostKeyException(r.key, changed = trusted != null)
                    is ConnectResult.TransportError -> throw IOException("Can't reach $host:$port. Is the Mac awake, and Tailscale on? (${r.cause.message})", r.cause)
                    is ConnectResult.AlgorithmMismatch -> throw IOException(r.message)
                    is ConnectResult.ProtocolError -> throw IOException(r.message, r.cause)
                }
                when (val r = ssh.authenticate(user, KeyAuth(key))) {
                    AuthResult.Success -> {}
                    is AuthResult.Failure -> throw IOException("The Mac refused this phone's key for $user. Is it in ~/.ssh/authorized_keys?")
                    is AuthResult.Error -> throw IOException(r.message, r.cause)
                }
                return Mac(ssh)
            } catch (e: Throwable) {
                ssh.disconnect()
                throw e
            }
        }
    }

    private class KeyAuth(private val key: PhoneKey) : AuthHandler {
        override suspend fun onPublicKeysNeeded() = listOf(AuthPublicKey(PhoneKey.TYPE, key.blob))
        override suspend fun onSignatureRequest(key: AuthPublicKey, dataToSign: ByteArray) = this.key.sign(dataToSign)
        override suspend fun onKeyboardInteractivePrompt(name: String, instruction: String, prompts: List<KeyboardInteractiveCallback.Prompt>): List<String>? = null
        override suspend fun onPasswordNeeded(): String? = null
    }

    suspend fun disconnect() = ssh.disconnect()

    private suspend fun start(command: String): SshSession {
        val s = ssh.openSession() ?: throw IOException("The SSH connection is gone")
        if (!s.requestExec(command)) {
            s.close()
            throw IOException("The Mac refused to run a command")
        }
        return s
    }

    /** Runs [command] and returns what it prints, or null if it fails. */
    private suspend fun run(command: String): String? = start(command).use { s ->
        val out = String(s.stdout.readAll()).trim()
        out.takeIf { (s.exitInfo.await() as? SessionExit.Status)?.code == 0L }
    }

    /**
     * Connects to a Unix socket on the Mac.
     *
     * ponytail: runs `nc -U`, because cbssh can't open direct-streamlocal channels yet. Each
     * one is a session, and sshd allows 10 at a time (MaxSessions). Replace it when cbssh can.
     */
    private suspend fun socket(path: String) = start("nc -U '${path.replace("'", "'\\''")}'")

    /** Finds dennet and lists its Spaces. */
    suspend fun spaces(): List<Line> = coroutineScope {
        val sock = run(Dennet.PROBE)?.takeIf { it.startsWith("/") } ?: throw IOException("dennet is not running on the Mac")
        val (spaces, surfaces, dens) = listOf("spaces", "surfaces", "dens").map { resource ->
            async {
                socket(sock).use { s ->
                    s.write(Dennet.request(resource))
                    Dennet.items(s.stdout.readAll())
                }
            }
        }.awaitAll()
        Dennet.rows(spaces, surfaces, dens)
    }

    /**
     * The size of a den's terminal, as rows and columns.
     *
     * ponytail: asks the tty of den's program, because den doesn't tell its clients the size
     * yet, and doesn't notice later changes. M1 adds the size to den's event frame.
     */
    suspend fun size(pid: Int): Pair<Int, Int> {
        val out = run("sh -c 'stty size < /dev/$(ps -o tty= -p $pid | tr -d \" \")'")
        val n = out?.split(" ")?.mapNotNull { it.toIntOrNull()?.takeIf { v -> v in 1..1000 } }
        if (n?.size != 2) throw IOException("Can't find the terminal's size")
        return n[0] to n[1]
    }

    /** Watches a den: [onFrame] gets the snapshot, then live output, until the den closes. */
    suspend fun watch(path: String, cols: Int, rows: Int, onFrame: suspend (Den.Frame) -> Unit) = socket(path).use { s ->
        s.write(Den.watch(cols, rows))
        val frames = Den.Reader { s.stdout.receiveCatching().getOrNull() }
        while (true) onFrame(frames.next() ?: break)
    }
}

private suspend fun ReceiveChannel<ByteArray>.readAll(): ByteArray {
    val out = ByteArrayOutputStream()
    for (chunk in this) out.write(chunk)
    return out.toByteArray()
}
