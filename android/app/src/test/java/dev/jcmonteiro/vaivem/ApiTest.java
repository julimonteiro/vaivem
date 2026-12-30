package dev.jcmonteiro.vaivem;

import static org.junit.Assert.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class ApiTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    /** Answers each request with the next scripted reply and records what it got. */
    static class Fake implements Closeable {
        final ServerSocket socket = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        final Deque<String[]> replies = new ArrayDeque<>();
        final List<String> seen = Collections.synchronizedList(new ArrayList<>());

        Fake() throws IOException {
            Thread t = new Thread(() -> {
                while (!socket.isClosed()) {
                    try (Socket s = socket.accept()) {
                        InputStream in = new BufferedInputStream(s.getInputStream());
                        String first = line(in), h, range = "";
                        int length = 0;
                        while (!(h = line(in)).isEmpty()) {
                            String l = h.toLowerCase(Locale.ROOT);
                            if (l.startsWith("content-length:")) length = Integer.parseInt(l.substring(15).trim());
                            if (l.startsWith("range:")) range = l.substring(6).trim();
                        }
                        String body = new String(in.readNBytes(length), StandardCharsets.UTF_8);
                        seen.add(first.replace(" HTTP/1.1", "") + (range.isEmpty() ? "" : " " + range) + " " + body);
                        String[] r = replies.pop();
                        byte[] out = r[1].getBytes(StandardCharsets.UTF_8);
                        s.getOutputStream().write(("HTTP/1.1 " + r[0] + " x\r\nContent-Length: " + out.length
                                + "\r\nConnection: close\r\n\r\n").getBytes());
                        s.getOutputStream().write(out);
                    } catch (IOException ignored) {
                    }
                }
            });
            t.setDaemon(true);
            t.start();
        }

        static String line(InputStream in) throws IOException {
            StringBuilder b = new StringBuilder();
            for (int c; (c = in.read()) >= 0 && c != '\n'; ) if (c != '\r') b.append((char) c);
            return b.toString();
        }

        Fake reply(int code, String body) { replies.add(new String[] {"" + code, body}); return this; }
        String url() { return "http://127.0.0.1:" + socket.getLocalPort(); }
        @Override public void close() throws IOException { socket.close(); }
    }

    private File file(String content) throws IOException {
        File f = tmp.newFile();
        Files.write(f.toPath(), content.getBytes());
        return f;
    }

    @Test public void uploadResumesFrom409Offset() throws Exception {
        try (Fake s = new Fake().reply(200, "{\"offset\":0,\"done\":false}")
                .reply(409, "{\"offset\":3,\"done\":false}").reply(200, "{\"offset\":6,\"done\":true}")) {
            new Api(s.url(), "k").upload("id1", file("abcdef"), "a.txt", null);
            assertEquals("PUT /v1/uploads/id1?offset=3 def", s.seen.get(2));
        }
    }

    @Test public void uploadRetriesSameId() throws Exception {
        try (Fake s = new Fake().reply(200, "{\"offset\":6,\"done\":true}")) {
            new Api(s.url(), "k").upload("id1", file("abcdef"), "a.txt", null);
            assertEquals(1, s.seen.size());
            assertTrue(s.seen.get(0).contains("\"id\":\"id1\""));
        }
    }

    @Test public void downloadResumesWithRange() throws Exception {
        try (Fake s = new Fake().reply(206, "def")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            new Api(s.url(), "k").download("x", out, 3);
            assertEquals("def", out.toString());
            assertTrue(s.seen.get(0).contains("bytes=3-"));
        }
    }

    @Test public void serverIgnoringRangeIsAnError() throws Exception {
        try (Fake s = new Fake().reply(200, "abcdef")) {
            assertThrows(Api.Failed.class, () -> new Api(s.url(), "k").download("x", new ByteArrayOutputStream(), 3));
        }
    }

    @Test public void errorsCarryTheStatus() throws Exception {
        try (Fake s = new Fake().reply(401, "no")) {
            Api.Failed f = assertThrows(Api.Failed.class, () -> new Api(s.url(), "k").text("id", "oi"));
            assertEquals(401, f.status);
        }
    }

    @Test public void onlyHttpsLeavesThePhone() {
        for (String bad : new String[] {"http://vaivem.example.com:8443", "http://127.0.0.1.evil.com", "ftp://x", "vaivem.example.com"})
            assertThrows(bad, IllegalArgumentException.class, () -> new Api(bad, "k"));
        new Api("https://vaivem.example.com:8443/", "k");
    }

    @Test public void onlyAMalformedRequestIsHopeless() {
        for (int s : new int[] {400, 413}) assertTrue(Api.hopeless(s));
        for (int s : new int[] {0, 403, 404, 408, 409, 500, 502, 503, 507}) assertFalse(s + "", Api.hopeless(s));
    }

    /** Runs only when VAIVEM_IT_URL and VAIVEM_IT_CODE point at a real server. */
    @Test public void againstTheRealServer() throws Exception {
        String url = System.getenv("VAIVEM_IT_URL");
        Assume.assumeNotNull(url);
        String key = Api.pair(url, System.getenv("VAIVEM_IT_CODE"));
        Api api = new Api(url, key);
        byte[] big = new byte[9 << 20];
        new Random(1).nextBytes(big);
        File f = tmp.newFile();
        Files.write(f.toPath(), big);
        String id = "00112233445566778899aabbccddeeff";
        api.upload(id, f, "do celular ção.bin", null);
        api.upload(id, f, "do celular ção.bin", null);
        api.text("ffeeddccbbaa99887766554433221100", "olá \"mundo\" 👋");
        List<Api.Item> out = api.outbox(0);
        assertEquals("do mac", out.get(0).text);
        api.ack(out.get(0).id);
        assertTrue(api.outbox(0).isEmpty());
    }
}
