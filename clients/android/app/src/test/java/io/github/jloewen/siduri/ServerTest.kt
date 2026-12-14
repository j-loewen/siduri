package io.github.jloewen.siduri

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerTest {
    @Test
    fun readsAddresses() {
        val cases = JSONArray(File("../../address-cases.json").readText())
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val input = case.getString("input")
            val expected = case.optJSONArray("try")?.let { list -> List(list.length()) { list.getString(it) } }
            assertEquals("\"$input\"", expected, Server.candidates(input))
        }
    }

    /** A web server answering path -> (status line and headers, body); everything else is 404. */
    private fun serve(vararg answers: Pair<String, Pair<String, String>>): String {
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (true) {
                socket.accept().use { client ->
                    val reader = client.getInputStream().bufferedReader()
                    val path = reader.readLine()?.split(' ')?.getOrNull(1)
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    val (head, body) = answers.toMap()[path] ?: ("404 Not Found" to "")
                    client.getOutputStream().write("HTTP/1.1 $head\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                }
            }
        }
        return "http://127.0.0.1:${socket.localPort}"
    }

    private fun found(server: String) = Server.Result.Found(server)

    private fun failed(error: Server.Error) = Server.Result.Failed(error)

    @Test
    fun recognizesSiduri() {
        val server = serve("/api/health" to ("200 OK" to """{"ok":true,"app":"siduri"}"""))
        assertEquals(found(server), Server.find("$server/recipes"))
    }

    @Test
    fun recognizesVersionsBefore12() {
        val health = "/api/health" to ("200 OK" to """{"ok":true}""")
        val server = serve(health, "/manifest.webmanifest" to ("200 OK" to """{"name":"Siduri"}"""))
        assertEquals(found(server), Server.find(server))
        val other = serve(health, "/manifest.webmanifest" to ("200 OK" to """{"name":"Magpie"}"""))
        assertEquals(failed(Server.Error.NOT_SIDURI), Server.find(other))
    }

    @Test
    fun followsRedirectsToTheFinalAddress() {
        val server = serve("/api/health" to ("200 OK" to """{"ok":true,"app":"siduri"}"""))
        val old = serve("/api/health" to ("301 Moved Permanently\r\nLocation: $server/api/health" to ""))
        assertEquals(found(server), Server.find(old))
    }

    @Test
    fun reportsWhatIsWrong() {
        val other = serve("/api/health" to ("200 OK" to "<html>hello</html>"))
        assertEquals(failed(Server.Error.NOT_SIDURI), Server.find(other))
        assertEquals(failed(Server.Error.INVALID), Server.find("my brewery"))
        assertEquals(failed(Server.Error.UNREACHABLE), Server.find("http://127.0.0.1:1"))
    }
}
