package pub.mkm.denoise

import org.junit.Assert.assertEquals
import org.junit.Test

class ChangesTest {
    @Test
    fun readsWhatUsersNotice() {
        val log = "a1\nfeat: send while\n\nOne line\nand more.\n\n- this\n- that\n\nCo-Authored-By: Me <me@example.com>\n\u001e\n" +
            "b2\ndocs: SSH keys\n\u001e\nc3\nfix(den): a crash\n\u001e\nd4\nAdd the PRD\n\u001e\n"
        assertEquals(
            listOf(Change("a1", false, "Send while", "One line and more.\n\n- this\n- that"), Change("c3", true, "A crash", "")),
            Change.read(log),
        )
    }
}
