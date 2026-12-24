package pub.mkm.denoise

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.connectbot.sshlib.PublicKey
import org.connectbot.sshlib.SshSession
import org.connectbot.sshlib.SshSigning
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.random.Random

/** Against a real sshd, which allows [MAX] sessions at a time. */
class MacTest {
    @get:Rule
    val dir = TemporaryFolder()
    private lateinit var sshd: Process
    private lateinit var address: Address
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val blob = SshSigning.encodePublicKeyBlob(keys.public)

    /** A server that says back what it hears, instead of a den. */
    private val echo = ServerSocket(0)

    @Before
    fun start() {
        // GitHub's machines must have one, or this would test nothing.
        assumeTrue(File(SSHD).canExecute() || System.getenv("CI") != null)
        val host = File(dir.root, "host")
        ProcessBuilder("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", host.path).inheritIO().start().waitFor()
        val known = File(dir.root, "known").apply { writeText("${PhoneKey.TYPE} ${Base64.getEncoder().encodeToString(blob)}\n") }
        val port = ServerSocket(0).use { it.localPort }
        // Linux's nc needs -N to do what macOS's does: end when its input does.
        File(dir.root, "nc").apply { writeText("#!/bin/sh\nexec /usr/bin/nc -N \"\$@\"\n") }.setExecutable(true)
        val config = File(dir.root, "config").apply {
            writeText("Port $port\nListenAddress 127.0.0.1\nHostKey $host\nAuthorizedKeysFile $known\nMaxSessions $MAX\nStrictModes no\nUsePAM no\nPidFile ${dir.root}/pid\nSetEnv PATH=${dir.root}:/usr/bin:/bin\n")
        }
        sshd = ProcessBuilder(SSHD, "-D", "-e", "-f", config.path).inheritIO().start()
        while (runCatching { Socket("127.0.0.1", port).close() }.isFailure) Thread.sleep(50)
        address = Address(System.getProperty("user.name")!!, "127.0.0.1", port)
        Thread {
            while (true) {
                val s = runCatching { echo.accept() }.getOrNull() ?: break
                Thread { s.use { runCatching { it.getInputStream().copyTo(it.getOutputStream()) } } }.start()
            }
        }.start()
    }

    @After
    fun stop() {
        echo.close()
        if (!::sshd.isInitialized) return
        connections().forEach { signal("KILL", it) }
        sshd.destroy()
    }

    /** sshd's processes for the connections that are open. */
    private fun connections(): List<Int> {
        fun below(pid: String): List<String> = ProcessBuilder("pgrep", "-P", pid).start().inputStream.bufferedReader().readLines().flatMap { listOf(it) + below(it) }
        return below(File(dir.root, "pid").readText().trim()).map { it.toInt() }
    }

    private fun signal(name: String, pid: Int) = ProcessBuilder("kill", "-$name", "$pid").start().waitFor()

    private fun sign(data: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run {
        initSign(keys.private)
        update(data)
        SshSigning.encodeEcdsaSignature(PhoneKey.TYPE, sign())
    }

    private suspend fun connect(makeRoom: suspend () -> Unit = {}): Mac {
        suspend fun with(trusted: PublicKey?) = Mac.connect(address, blob, ::sign, trusted, makeRoom)
        return try {
            with(null)
        } catch (e: HostKeyException) {
            assertFalse(e.changed)
            with(e.key)
        }
    }

    private suspend fun Mac.den() = tcp("127.0.0.1", echo.localPort)
    private suspend fun SshSession.says(text: String) {
        write(text.toByteArray())
        assertEquals(text, withTimeout(5_000) { String(stdout.receive()) })
    }

    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(120_000) { body() } }

    /** Swiping past terminals used to end the whole connection. */
    @Test
    fun survivesCancelledTerminals() = test {
        val mac = connect()
        val random = Random(1)
        repeat(60) {
            List(3) {
                CoroutineScope(Dispatchers.Default).launch {
                    val opening = launch { runCatching { mac.den() }.getOrNull()?.close() }
                    delay(random.nextLong(12))
                    opening.cancel()
                    opening.join()
                }
            }.joinAll()
            assertFalse("dropped after $it", mac.dropped.isCompleted)
        }
        assertEquals("hi", mac.run("echo hi"))
        assertTrue(mac.alive(5_000))
        mac.disconnect()
    }

    @Test
    fun makesRoomForOneMore() = test {
        val open = ArrayDeque<SshSession>()
        val mac = connect { open.removeFirstOrNull()?.close() }
        repeat(MAX * 3) {
            open += mac.den().also { s -> s.says("den $it") }
        }
        assertTrue(open.size <= MAX)
        // The ones left still work.
        open.forEach { it.says("still here") }
        assertFalse(mac.dropped.isCompleted)
        mac.disconnect()
    }

    @Test
    fun saysWhenThereIsNoRoom() = test {
        val mac = connect()
        val open = List(MAX) { mac.den() }
        val e = assertThrows(IOException::class.java) { runBlocking { mac.den() } }
        assertEquals("The Mac allows no more terminals at once", e.message)
        open.forEach { it.says("still here") }
        mac.disconnect()
    }

    @Test
    fun noticesADrop() = test {
        val mac = connect()
        val den = mac.den()
        connections().forEach { signal("KILL", it) }
        withTimeout(5_000) { mac.dropped.await() }
        assertFalse(mac.alive(5_000))
        assertFalse(den.stdout.receiveCatching().isSuccess)
        val e = assertThrows(IOException::class.java) { runBlocking { mac.den() } }
        assertEquals("The SSH connection is gone", e.message)
        mac.disconnect()
    }

    /** As when the phone loses its network: nothing answers, and nothing says so. */
    @Test
    fun givesUpOnSilence() = test {
        val mac = connect()
        mac.den()
        val pids = connections()
        pids.forEach { signal("STOP", it) }
        try {
            assertFalse(withTimeout(5_000) { mac.alive(500) })
            // Someone who stops waiting is free at once.
            withTimeout(5_000) {
                val opening = CoroutineScope(Dispatchers.Default).launch {
                    try {
                        mac.den()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: IOException) {
                    }
                }
                delay(200)
                opening.cancel()
                opening.join()
            }
            withTimeout(10_000) { mac.disconnect() }
        } finally {
            pids.forEach { signal("CONT", it) }
        }
    }

    private companion object {
        const val SSHD = "/usr/sbin/sshd"
        const val MAX = 4
    }
}
