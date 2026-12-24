package max.sab.musify

import max.sab.musify.data.api.ServerUrls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ServerUrlsTest {
    @Test
    fun allowsHttpsAndLocalHttp() {
        assertEquals("https://nas.example.com", ServerUrls.normalize("https://nas.example.com/"))
        assertEquals("http://192.168.1.100:8080", ServerUrls.normalize("http://192.168.1.100:8080/"))
        assertEquals("http://10.0.2.2:18080", ServerUrls.normalize("http://10.0.2.2:18080"))
    }

    @Test
    fun rejectsPublicHttpAndCredentials() {
        assertThrows(IllegalArgumentException::class.java) { ServerUrls.normalize("http://example.com") }
        assertThrows(IllegalArgumentException::class.java) { ServerUrls.normalize("https://user@nas.example.com") }
    }
}
