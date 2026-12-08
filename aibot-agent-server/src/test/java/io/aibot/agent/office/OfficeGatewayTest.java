package io.aibot.agent.office;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class OfficeGatewayTest {
    private static final String DUMMY_TOKEN = "test-only-token-for-office-gateway";
    private final AtomicInteger upstream = new AtomicInteger();
    private final AtomicReference<String> receivedAuth = new AtomicReference<>();
    private final AtomicReference<String> receivedQuery = new AtomicReference<>();
    private final AtomicReference<byte[]> receivedDigest = new AtomicReference<>();
    private final AtomicReference<String> receivedFilename = new AtomicReference<>();
    private final AtomicReference<String> receivedCookie = new AtomicReference<>();
    private final AtomicReference<String> receivedRange = new AtomicReference<>();
    private final CountDownLatch sseOpened = new CountDownLatch(1);
    private final CountDownLatch sseFinish = new CountDownLatch(1);
    private HttpServer worker;
    private OfficeGateway gateway;

    @BeforeEach
    void start() throws IOException {
        worker = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        worker.createContext("/", exchange -> {
            upstream.incrementAndGet();
            receivedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            receivedCookie.set(exchange.getRequestHeaders().getFirst("Cookie"));
            receivedQuery.set(exchange.getRequestURI().getRawQuery());
            switch (exchange.getRequestURI().getPath()) {
                case "/_alive" -> respond(exchange, 200, "application/json", "{\"ok\":true}");
                case "/" -> {
                    exchange.getResponseHeaders().set("X-Frame-Options", "DENY");
                    exchange.getResponseHeaders().set("Content-Security-Policy", "frame-ancestors 'none'");
                    exchange.getResponseHeaders().set("Set-Cookie", "worker=test-only");
                    respond(exchange, 200, "text/html", "<!doctype html><title>Office</title>");
                }
                case "/api/files/stream" -> {
                    receivedFilename.set(exchange.getRequestHeaders().getFirst("X-Filename"));
                    try (var body = exchange.getRequestBody()) {
                        var digest = MessageDigest.getInstance("SHA-256");
                        byte[] buffer = new byte[8192];
                        for (int count; (count = body.read(buffer)) != -1;) digest.update(buffer, 0, count);
                        receivedDigest.set(digest.digest());
                    } catch (Exception ex) {
                        respond(exchange, 500, "application/json", "{}");
                        return;
                    }
                    respond(exchange, 201, "application/json", "{\"id\":\"fixture\"}");
                }
                case "/api/files/fixture/download" -> {
                    receivedRange.set(exchange.getRequestHeaders().getFirst("Range"));
                    exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"fixture.html\"");
                    exchange.getResponseHeaders().set("Content-Range", "bytes 0-3/9");
                    respond(exchange, 206, "text/html", "test");
                }
                case "/api/tasks/fixture/stream" -> {
                    exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
                    exchange.sendResponseHeaders(200, 0);
                    try (var body = exchange.getResponseBody()) {
                        body.write("event: progress\ndata: 8\n\n".getBytes(StandardCharsets.UTF_8));
                        body.flush();
                        sseOpened.countDown();
                        try {
                            if (!sseFinish.await(5, TimeUnit.SECONDS)) throw new IOException("test did not release downstream");
                        } catch (InterruptedException ex) {
                            throw new IOException(ex);
                        }
                        body.write("event: finished\ndata: 16\n\n".getBytes(StandardCharsets.UTF_8));
                    }
                }
                case "/api/projects" -> {
                    exchange.getResponseHeaders().set("Location", "/api/models");
                    respond(exchange, 302, "text/html", "redirect");
                }
                case "/api/models" -> respond(exchange, 200, "text/html", "<script>bad()</script>");
                default -> respond(exchange, 200, "application/json", "{}");
            }
        });
        worker.start();
        gateway = new OfficeGateway("http://127.0.0.1:" + worker.getAddress().getPort(), DUMMY_TOKEN);
    }

    @AfterEach
    void stop() {
        sseFinish.countDown();
        worker.stop(0);
    }

    private static void respond(HttpExchange exchange, int status, String type, String text) throws IOException {
        var body = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length);
        try (var out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static MockHttpServletRequest local(String method, String uri) {
        var req = new MockHttpServletRequest(method, uri);
        req.addHeader("Host", "127.0.0.1:18765");
        req.addHeader("Sec-Fetch-Site", "same-origin");
        if (!"GET".equals(method)) req.addHeader("Origin", "http://127.0.0.1:18765");
        return req;
    }

    private MockHttpServletResponse invoke(MockHttpServletRequest request) throws Exception {
        var response = new MockHttpServletResponse();
        gateway.doFilter(request, response, (req, res) -> fail("office route escaped its filter"));
        return response;
    }

    @Test
    void loadsFrameAndDoesNotExposeUpstreamAuthOrCookie() throws Exception {
        var request = local("GET", "/office/");
        request.addHeader("Cookie", "frontend=private");
        request.addHeader("Authorization", "untrusted-browser-value");
        var response = invoke(request);
        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("<title>Office</title>"));
        assertEquals("Bearer " + DUMMY_TOKEN, receivedAuth.get());
        assertNull(receivedCookie.get());
        assertNull(response.getHeader("Set-Cookie"));
        assertEquals("SAMEORIGIN", response.getHeader("X-Frame-Options"));
        assertTrue(response.getHeader("Content-Security-Policy").contains("frame-ancestors 'self'"));
        assertFalse(response.getContentAsString().contains(DUMMY_TOKEN));
    }

    @Test
    void statusReportsTheActualWorkerHealthWithAnOpaqueLocalPath() throws Exception {
        var response = invoke(local("GET", "/api/office/status"));
        assertEquals(200, response.getStatus());
        assertEquals("{\"configured\":true,\"available\":true,\"path\":\"/office/\",\"desktopControl\":false}",
                response.getContentAsString());
    }

    @Test
    void forwardsRawFileWithUnicodeNameAndDataWithoutForwardingCookies() throws Exception {
        var request = local("POST", "/office/api/files/stream");
        request.setContentType("application/octet-stream");
        request.setQueryString("project=inbox&q=%E6%96%87%E4%BB%B6");
        request.addHeader("X-Filename", "%E4%B8%A4%E4%BB%BD.pdf");
        byte[] file = new byte[2 * 1024 * 1024];
        Arrays.fill(file, (byte) 0xce);
        request.setContent(file);
        var response = invoke(request);
        assertEquals(201, response.getStatus());
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(file), receivedDigest.get());
        assertEquals("%E4%B8%A4%E4%BB%BD.pdf", receivedFilename.get());
        assertEquals("project=inbox&q=%E6%96%87%E4%BB%B6", receivedQuery.get());
    }

    @Test
    void forcesDownloadAndPreservesByteRanges() throws Exception {
        var request = local("GET", "/office/api/files/fixture/download");
        request.addHeader("Range", "bytes=0-3");
        var response = invoke(request);
        assertEquals(206, response.getStatus());
        assertEquals("attachment; filename=\"fixture.html\"", response.getHeader("Content-Disposition"));
        assertEquals("application/octet-stream", response.getContentType());
        assertEquals("bytes 0-3/9", response.getHeader("Content-Range"));
        assertEquals("bytes=0-3", receivedRange.get());
        assertEquals("test", response.getContentAsString());
    }

    @Test
    void passesSseChunksBeforeUpstreamCompletes() throws Exception {
        var response = new MockHttpServletResponse();
        var future = CompletableFuture.runAsync(() -> {
            try {
                gateway.doFilter(local("GET", "/office/api/tasks/fixture/stream"), response,
                        (req, res) -> fail("office SSE route escaped its filter"));
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
        });
        assertTrue(sseOpened.await(3, TimeUnit.SECONDS));
        assertTimeoutPreemptively(Duration.ofSeconds(3), () -> {
            while (!response.isCommitted()) Thread.sleep(10);
        });
        assertFalse(future.isDone(), "upstream still waiting when the first packet reached the response");
        assertEquals("no", response.getHeader("X-Accel-Buffering"));
        sseFinish.countDown();
        future.get(5, TimeUnit.SECONDS);
        assertEquals("event: progress\ndata: 8\n\nevent: finished\ndata: 16\n\n", response.getContentAsString());
    }

    @Test
    void refusesCrossOriginUnexpectedHostsAndUnsafeContent() throws Exception {
        var cross = new MockHttpServletRequest("GET", "/office/");
        cross.addHeader("Host", "localhost:18765");
        cross.addHeader("Sec-Fetch-Site", "cross-site");
        assertEquals(403, invoke(cross).getStatus());
        var host = new MockHttpServletRequest("GET", "/office/");
        host.addHeader("Host", "outside.invalid:18765");
        assertEquals(403, invoke(host).getStatus());
        var crossPort = new MockHttpServletRequest("POST", "/office/api/projects");
        crossPort.addHeader("Host", "127.0.0.1:18765");
        crossPort.addHeader("Origin", "http://127.0.0.1:8080");
        assertEquals(403, invoke(crossPort).getStatus());
        var missingOrigin = new MockHttpServletRequest("POST", "/office/api/projects");
        missingOrigin.addHeader("Host", "127.0.0.1:18765");
        assertEquals(403, invoke(missingOrigin).getStatus());
        var form = local("POST", "/office/api/projects");
        form.setContentType("application/x-www-form-urlencoded");
        form.setContent("name=no".getBytes(StandardCharsets.UTF_8));
        assertEquals(415, invoke(form).getStatus());
        assertEquals(404, invoke(local("POST", "/office/api/desktop/execute")).getStatus());
        assertEquals(404, invoke(local("GET", "/office/api/docs")).getStatus());
        assertEquals(404, invoke(local("GET", "/office/assets/..")).getStatus());
        assertEquals(0, upstream.get(), "invalid requests must not have reached the service");
    }

    @Test
    void refusesRedirectsAndUnexpectedActiveApiContent() throws Exception {
        assertEquals(502, invoke(local("GET", "/office/api/projects")).getStatus());
        assertEquals(1, upstream.get());
        assertEquals(502, invoke(local("GET", "/office/api/models")).getStatus());
        assertEquals(2, upstream.get());
    }

    @Test
    void keepsAgentAndOfficeRoutesSeparate() throws Exception {
        var response = new MockHttpServletResponse();
        gateway.doFilter(local("GET", "/api/system/?anything=1"), response,
                (req, res) -> res.getWriter().write("Agent"));
        assertEquals("Agent", response.getContentAsString());
        assertEquals(0, upstream.get());
        assertEquals(308, invoke(local("GET", "/office")).getStatus());
        var desktop = invoke(local("GET", "/office/api/desktop/capabilities"));
        assertTrue(desktop.getContentAsString().contains("\"available\":false"));
        assertEquals(0, upstream.get());
        assertTrue(OfficeGateway.routeAllowed("POST", "/api/schedules/my-id/pause"));
        assertTrue(OfficeGateway.routeAllowed("POST", "/api/schedules/my-id/enable"));
        assertTrue(OfficeGateway.routeAllowed("DELETE", "/api/knowledge/project/inbox"));
    }
}
