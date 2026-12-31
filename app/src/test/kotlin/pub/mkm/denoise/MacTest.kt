package pub.mkm.denoise

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.connectbot.sshlib.PublicKey
import org.connectbot.sshlib.SshSession
import org.connectbot.sshlib.SshSigning
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.coroutineContext
import kotlin.random.Random

/** Against a real sshd, which allows [MAX] sessions at a time. */
class MacTest {
    @get:Rule
    val dir = TemporaryFolder()
    private lateinit var sshd: Process
    private lateinit var address: Address
    private class Key {
        private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val blob = SshSigning.encodePublicKeyBlob(pair.public)
        val public = "${PhoneKey.TYPE} ${Base64.getEncoder().encodeToString(blob)}"

        fun sign(data: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(data)
            SshSigning.encodeEcdsaSignature(PhoneKey.TYPE, sign())
        }
    }

    private val key = Key()

    /** Which keys may log in. */
    private val known by lazy { File(dir.root, "known") }
    private lateinit var host: PublicKey

    /** A server that says back what it hears, instead of a den. */
    private val echo = ServerSocket(0)

    @Before
    fun start() {
        // GitHub's machines must have one, or this would test nothing.
        assumeTrue(File(SSHD).canExecute() || System.getenv("CI") != null)
        val host = File(dir.root, "host")
        ProcessBuilder("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", host.path).inheritIO().start().waitFor()
        known.writeText("${key.public}\n")
        val port = ServerSocket(0).use { it.localPort }
        // Linux's nc needs -N to do what macOS's does: end when its input does. On macOS, -N is something else.
        val n = if (LINUX) "-N" else ""
        // Android's Java knows no Unix sockets, so for those this takes a port instead of a path.
        File(dir.root, "nc").apply { writeText("#!/bin/sh\n[ \"\$1\" = -U ] && set -- 127.0.0.1 \"\$2\"\nexec /usr/bin/nc $n \"\$@\"\n") }.setExecutable(true)
        val config = File(dir.root, "config").apply {
            writeText("Port $port\nListenAddress 127.0.0.1\nHostKey $host\nAuthorizedKeysFile $known\nMaxSessions $MAX\nStrictModes no\nUsePAM no\nPidFile ${dir.root}/pid\nSetEnv PATH=${dir.root}:/usr/bin:/bin\n")
        }
        // Newer ones turn away whoever fails to log in too often. That would be us.
        val text = config.readText()
        config.appendText("PerSourcePenalties no\n")
        if (ProcessBuilder(SSHD, "-t", "-f", config.path).start().waitFor() != 0) config.writeText(text)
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

    private suspend fun connect(makeRoom: suspend () -> Unit = {}): Mac {
        suspend fun with(trusted: PublicKey?) = Mac.connect(address, key.blob, key::sign, trusted, makeRoom)
        return try {
            with(null)
        } catch (e: HostKeyException) {
            assertFalse(e.changed)
            host = e.key
            with(e.key)
        }
    }

    private suspend fun Mac.den() = tcp("127.0.0.1", echo.localPort)
    private suspend fun SshSession.says(text: String) {
        write(text.toByteArray())
        assertEquals(text, withTimeout(5_000) { String(stdout.receive()) })
    }

    /** An Extension, whose panel says how many have connected so far, and then what a test tells it to. */
    private class Extension : AutoCloseable {
        private val server = ServerSocket(0)
        val path = "${server.localPort}"
        val clients = CopyOnWriteArrayList<Socket>()

        init {
            Thread {
                while (true) {
                    clients += runCatching { server.accept() }.getOrNull() ?: break
                    say("""{"createSurface":{"surfaceId":"s","components":[{"id":"root","component":"Text","text":{"@path":"/t"}}],"dataModel":{"t":"${clients.size}"}}}""")
                }
            }.start()
        }

        fun say(line: String) = clients.last().getOutputStream().write("$line\n".toByteArray())

        override fun close() {
            server.close()
            clients.forEach { it.close() }
        }
    }

    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(120_000) { body() } }

    @Test
    fun keepsTheLastPanels() = test {
        val mac = connect()
        val scope = CoroutineScope(coroutineContext + Job())
        val panels = Panels(scope)
        val extensions = listOf("a", "b", "c").associateWith { Extension() }
        fun find(name: String) = panels.find("1", name, "s")
        fun PanelState.text() = panel.text(Panel.ROOT, "text")
        suspend fun PanelState.shows(text: String) = withTimeout(5_000) { while (!connected || text() != text) delay(10) }
        suspend fun look(name: String, text: String) = find(name).also {
            panels.use("1", name, it)
            it.open(mac, extensions[name]!!.path, null)
            it.shows(text)
            it.leave()
        }
        try {
            val a = look("a", "1")
            val b = look("b", "1")
            extensions["a"]!!.say("""{"updateDataModel":{"surfaceId":"s","path":"/t","value":"new"}}""")
            a.shows("new")
            find("c")
            assertSame("a swipe past another one drops nothing", a, look("a", "new"))
            assertEquals("it didn't connect again", 1, extensions["a"]!!.clients.size)

            look("c", "1")
            withTimeout(5_000) { while (b.connected) delay(10) }
            assertNotSame(b, find("b"))
            assertTrue(a.connected)

            panels.disconnect("2")
            assertTrue(a.active)
            panels.disconnect("1")
            withTimeout(5_000) { while (a.connected) delay(10) }
            assertEquals("it keeps what it shows", "new", find("a").text())
            look("a", "2")
        } finally {
            scope.cancel()
            extensions.values.forEach { it.close() }
            mac.disconnect()
        }
    }

    @Test
    fun movesToAnotherKey() = test {
        val mac = connect()
        val new = Key()
        val file = known.path
        suspend fun asks(key: Key) = Mac.accepts(address, key.blob, null, host)
        suspend fun works(key: Key) = Mac.accepts(address, key.blob, key::sign, host)
        assertTrue(asks(key))
        assertTrue(works(key))
        assertFalse(asks(new))
        assertFalse(works(new))
        assertFalse("a signature with another key is no good", Mac.accepts(address, key.blob, new::sign, host))
        assertThrows(HostKeyException::class.java) { runBlocking { Mac.accepts(address, key.blob, null, null) } }

        assertEquals(true, mac.authorize(new.public, "It's \"new\" \$HOME %s", key.public, file))
        assertEquals("only once", false, mac.authorize(new.public, "again", key.public, file))
        assertEquals("${key.public}\n${new.public} It's \"new\" \$HOME %s\n", known.readText())
        assertTrue(works(new))
        assertTrue("the old one still works", works(key))
        assertTrue(mac.lists(key.public, file))

        assertTrue(mac.forbid(key.public, file))
        assertFalse(mac.lists(key.public, file))
        assertFalse(asks(key))
        assertTrue(works(new))
        mac.disconnect()
    }

    @Test
    fun aNewKeyGetsTheOptionsOfTheOld() = test {
        val mac = connect()
        val new = Key().public
        val old = Key().public
        val file = File(dir.root, "home/.ssh/keys")
        assertEquals("makes the file", true, mac.authorize(new, "new", old, file.path))
        assertEquals("$new new\n", file.readText())
        file.writeText("# from=\"no\" $old\nssh-ed25519 AAAA other\nfrom=\"10.0.0.*,::1\",no-pty $old phone")
        assertEquals(true, mac.authorize(new, "new", old, file.path))
        assertEquals("from=\"10.0.0.*,::1\",no-pty $new new", file.readLines().last())
        assertEquals(4, file.readLines().size)
        // No old key at all.
        file.writeText("from=\"10.0.0.1\" ssh-ed25519 AAAA other\n")
        assertEquals(true, mac.authorize(new, "new", "", file.path))
        assertEquals("$new new", file.readLines().last())

        // A link stays one, and an empty key deletes nothing.
        val link = File(dir.root, "link").toPath().also { Files.createSymbolicLink(it, file.toPath()) }
        assertFalse(mac.forbid("", link.toString()))
        assertTrue(mac.forbid(new, link.toString()))
        assertTrue(Files.isSymbolicLink(link))
        assertEquals("from=\"10.0.0.1\" ssh-ed25519 AAAA other\n", file.readText())
        assertTrue(mac.forbid("ssh-ed25519 AAAA", file.path))
        assertEquals("the last one, too", "", file.readText())

        assertNull("no way to write there", mac.authorize(new, "new", old, "/dev/null/keys"))
        assertFalse(mac.forbid(new, "/dev/null/keys"))
        mac.disconnect()
    }

    @Test
    fun followsTheSizeOfATerminal() = test {
        val mac = connect()
        val pid = File(dir.root, "program")
        // Gives a program a terminal, as den does.
        val run = "stty cols 160 rows 45; echo $$ $(tty) > $pid; exec sleep 60"
        // Linux and macOS each have their own script, with other arguments.
        val command = if (LINUX) listOf("script", "-qfc", run, "/dev/null") else listOf("script", "-q", "/dev/null", "sh", "-c", run)
        val script = ProcessBuilder(command).redirectOutput(File("/dev/null")).start()
        try {
            while (!pid.exists() || pid.readText().isBlank()) delay(50)
            val (program, tty) = pid.readText().trim().split(" ")
            val seen = mutableListOf<Pair<Int, Int>>()
            mac.sizes(program.toInt(), null).distinctUntilChanged().take(2).collect {
                seen += it
                if (seen.size == 1) ProcessBuilder("sh", "-c", "stty cols 39 rows 33 < $tty").start().waitFor()
            }
            assertEquals(listOf(160 to 45, 39 to 33), seen)
            // It doesn't go on for ever over there.
            withTimeout(5_000) { while (ProcessBuilder("pgrep", "-f", "[o] tty= -p $program").start().waitFor() == 0) delay(100) }
        } finally {
            script.destroy()
        }
        mac.disconnect()
    }

    @Test
    fun uploadsAFile() = test {
        val mac = connect()
        val folder = File(dir.root, "it's here").apply { mkdir() }
        // Larger than what SSH lets us send before the other side has read some.
        val bytes = Random(1).nextBytes(5 shl 20)
        val file = File(mac.upload(Attachment(bytes, "image.png"), folder = folder.path)!!)
        assertEquals("image.png", file.name)
        assertArrayEquals(bytes, file.readBytes())
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())))
        assertNull("no such folder", mac.upload(Attachment(bytes, "image.png"), folder = "/dev/null"))
        val empty = File(mac.upload(Attachment(ByteArray(0), "empty.txt"), folder = folder.path)!!)
        assertEquals("empty.txt", empty.name)
        assertEquals(0L, empty.length())
        assertEquals("the connection survives that", "hi", mac.run("echo hi"))
        assertNull(mac.run("false", input = bytes))
        assertFalse(mac.dropped.isCompleted)
        mac.disconnect()
    }

    @Test
    fun downloadsAFile() = test {
        val mac = connect()
        val folder = File(dir.root, "it's here").apply { mkdir() }
        val bytes = Random(1).nextBytes(5 shl 20)
        val file = File(folder, "an app.apk").apply { writeBytes(bytes) }
        assertEquals(bytes.size.toLong(), mac.size(file.path))
        for (no in listOf("/no/such.apk", folder.path)) assertNull(no, mac.size(no))
        val out = java.io.ByteArrayOutputStream()
        assertTrue(mac.read("cat < ${Mac.quote(file.path)}") { out.write(it) })
        assertArrayEquals(bytes, out.toByteArray())
        assertFalse(mac.read("cat < /no/such.apk") { })
        mac.disconnect()
    }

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
        val LINUX = System.getProperty("os.name") == "Linux"
    }
}
