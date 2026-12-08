package io.aibot.agent.office;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.io.InputStream;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Proxies the packaged office worker through the Agent origin, without handing the browser its
 * service credential. This is a local single-user surface, not a public/multi-tenant proxy.
 * It runs before the MVC multipart resolver so the attachment body and SSE are streamed.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public final class OfficeGateway extends OncePerRequestFilter {
    private static final String PREFIX = "/office";
    private static final String STATUS = "/api/office/status";
    private static final String ID = "[A-Za-z0-9_-]{1,120}";
    private static final Set<String> LOCAL_HOSTS = Set.of("127.0.0.1", "localhost", "[::1]");
    private static final Set<String> SAFE_TYPES = Set.of(
            "application/json", "application/problem+json", "text/event-stream");
    private static final String CSP = "default-src 'self'; style-src 'self' 'unsafe-inline'; "
            + "img-src 'self' data: blob:; connect-src 'self'; object-src 'none'; "
            + "base-uri 'none'; form-action 'self'; frame-ancestors 'self'";
    private static final Pattern STATIC = Pattern.compile(
            "/(?:assets/[A-Za-z0-9_.-]{1,160}|index\\.html|app-icon\\.png|aibot-document-center-cover\\.svg|favicon\\.ico)");
    private static final Pattern GET = Pattern.compile(
            "/api/(?:health|projects|threads(?:/" + ID + ")?|tasks/" + ID + "(?:/(?:events|stream))?"
            + "|files(?:/" + ID + "/(?:download|preview))?|search|registry|models|memory|schedules|backup"
            + "|knowledge(?:/settings)?|document-center/(?:doctor|original|history|" + ID + "(?:/file/[0-9]{1,5})?)"
            + "|office-plugins/(?:catalog|history|" + ID + "(?:/file/[0-9]{1,5})?))");
    private static final Pattern POST = Pattern.compile(
            "/api/(?:projects|tasks(?:/" + ID + "/(?:pause|resume|cancel|retry|stop))?"
            + "|files(?:/stream)?|models(?:/" + ID + "/test)?|memory|schedules(?:/" + ID
            + "/(?:run|enable|pause))?|document-center/run|office-plugins/run)");
    private static final Pattern PUT = Pattern.compile("/api/(?:models/" + ID + "|model-budgets/" + ID
            + "|knowledge/settings|memory/" + ID + ")");
    private static final Pattern DELETE = Pattern.compile("/api/(?:threads|files|models|memory|knowledge(?:/project)?)/" + ID);

    private final URI origin;
    private final String token;
    private final HttpClient client;

    public OfficeGateway(@Value("${AIBOT_OFFICE_ORIGIN:}") String officeOrigin,
                         @Value("${AIBOT_OFFICE_TOKEN:}") String officeToken) {
        this.origin = workerOrigin(officeOrigin);
        this.token = officeToken != null && officeToken.matches("[A-Za-z0-9_-]{24,256}") ? officeToken : null;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .proxy(HttpClient.Builder.NO_PROXY)
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    private static URI workerOrigin(String value) {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException | NullPointerException ex) {
            return null;
        }
        if (!"http".equals(uri.getScheme()) || !Set.of("127.0.0.1", "[::1]").contains(
                uri.getHost() == null ? "" : uri.getHost())
                || uri.getPort() < 1 || uri.getPort() > 65535
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !(uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))) return null;
        return URI.create("http://" + uri.getRawAuthority());
    }

    private boolean configured() {
        return origin != null && token != null;
    }

    private boolean workerReady() {
        if (!configured()) return false;
        try {
            var request = HttpRequest.newBuilder(origin.resolve("/api/health")).timeout(Duration.ofSeconds(2))
                    .header("Authorization", "Bearer " + token).GET().build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var ignored = response.body()) {
                return response.statusCode() == 200;
            }
        } catch (IOException ex) {
            return false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static String mediaType(String contentType) {
        return contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
    }

    private static URI browserOrigin(String value) {
        if (value == null || value.length() > 120) return null;
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            if (host == null || !LOCAL_HOSTS.contains(host.toLowerCase(Locale.ROOT))
                    || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                    || uri.getPort() < -1 || uri.getPort() == 0 || uri.getPort() > 65535
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || !uri.getRawPath().isEmpty()) return null;
            return uri;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static int effectivePort(URI uri) {
        return uri.getPort() != -1 ? uri.getPort() : ("https".equals(uri.getScheme()) ? 443 : 80);
    }

    static boolean browserAllowed(HttpServletRequest req, boolean readOnly) {
        String host = req.getHeader("Host");
        if (host == null || !host.matches("(?i)(?:localhost|127\\.0\\.0\\.1|\\[::1\\])(?::[0-9]{1,5})?")) return false;
        URI local = browserOrigin((req.isSecure() ? "https://" : "http://") + host);
        if (local == null) return false;
        String site = req.getHeader("Sec-Fetch-Site");
        if (site != null && !("same-origin".equals(site) || (readOnly && "none".equals(site)))) return false;
        String originHeader = req.getHeader("Origin");
        if (originHeader == null) return readOnly;
        URI caller = browserOrigin(originHeader);
        return caller != null && caller.getScheme().equals(local.getScheme())
                && caller.getHost().equalsIgnoreCase(local.getHost()) && effectivePort(caller) == effectivePort(local);
    }

    static boolean routeAllowed(String method, String path) {
        return switch (method) {
            case "GET", "HEAD" -> "/".equals(path) || STATIC.matcher(path).matches()
                    || ("GET".equals(method) && GET.matcher(path).matches());
            case "POST" -> POST.matcher(path).matches();
            case "PUT" -> PUT.matcher(path).matches();
            case "DELETE" -> DELETE.matcher(path).matches();
            default -> false;
        };
    }

    private static void responseSafety(HttpServletResponse response) {
        response.setHeader("Content-Security-Policy", CSP);
        response.setHeader("X-Frame-Options", "SAMEORIGIN");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Cache-Control", "no-store, no-transform");
        response.setHeader("Cross-Origin-Resource-Policy", "same-origin");
    }

    private static void json(HttpServletResponse response, int status, String body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(body);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String uri = request.getRequestURI().substring(request.getContextPath().length());
        boolean statusRoute = STATUS.equals(uri);
        if (!(statusRoute || PREFIX.equals(uri) || uri.startsWith(PREFIX + "/"))) {
            chain.doFilter(request, response);
            return;
        }
        responseSafety(response);
        String method = request.getMethod();
        boolean readOnly = "GET".equals(method) || "HEAD".equals(method);
        if (!browserAllowed(request, readOnly)) {
            json(response, 403, "{\"detail\":\"办公工作台仅允许同源本地访问\"}");
            return;
        }
        if (statusRoute) {
            if (!"GET".equals(method)) {
                response.setHeader("Allow", "GET");
                json(response, 405, "{\"detail\":\"只支持 GET\"}");
            } else {
                json(response, 200, "{\"configured\":" + configured() + ",\"available\":" + workerReady()
                        + ",\"path\":\"/office/\",\"desktopControl\":false}");
            }
            return;
        }
        if (PREFIX.equals(uri) && readOnly) {
            response.setStatus(308);
            response.setHeader("Location", request.getContextPath() + PREFIX + "/");
            return;
        }
        String path = uri.substring(PREFIX.length());
        if ("GET".equals(method) && "/api/desktop/capabilities".equals(path)) {
            json(response, 200, "{\"available\":false,\"enabled\":false,\"platform\":\"embedded\"}");
            return;
        }
        if ("/assets/.".equals(path) || "/assets/..".equals(path) || !routeAllowed(method, path)) {
            json(response, 404, "{\"detail\":\"办公路由不可用\"}");
            return;
        }
        if (!configured()) {
            json(response, 503, "{\"detail\":\"办公工作台服务未配置\"}");
            return;
        }
        String query = request.getQueryString();
        if (query != null && (query.length() > 8192 || query.contains("#"))) {
            json(response, 400, "{\"detail\":\"办公查询参数无效\"}");
            return;
        }
        URI target;
        try {
            target = origin.resolve(path + (query == null ? "" : "?" + query));
        } catch (IllegalArgumentException ex) {
            json(response, 400, "{\"detail\":\"办公路由无效\"}");
            return;
        }
        proxy(request, response, path, target);
    }

    private void proxy(HttpServletRequest request, HttpServletResponse servletResponse, String path, URI target)
            throws IOException {
        String method = request.getMethod();
        String type = request.getContentType();
        long length = request.getContentLengthLong();
        boolean writeBody = ("POST".equals(method) || "PUT".equals(method))
                && (length > 0 || (length < 0 && (type != null || request.getHeader("Transfer-Encoding") != null)));
        var builder = HttpRequest.newBuilder(target)
                // Timeout protects setup and request transmission; SSE is an open response stream.
                .timeout(Duration.ofMinutes(30))
                .header("Authorization", "Bearer " + token);
        HttpRequest.BodyPublisher body = HttpRequest.BodyPublishers.noBody();
        if (writeBody) {
            String expected = "/api/files/stream".equals(path) ? "application/octet-stream"
                    : "/api/files".equals(path) ? "multipart/form-data" : "application/json";
            if (type == null || type.length() > 240 || !expected.equals(mediaType(type))) {
                json(servletResponse, 415, "{\"detail\":\"办公请求格式不正确\"}");
                return;
            }
            builder.header("Content-Type", type);
            if ("/api/files/stream".equals(path)) {
                String filename = request.getHeader("X-Filename");
                if (filename == null || !filename.matches("[!-~]{1,3000}")) {
                    json(servletResponse, 400, "{\"detail\":\"缺少合法附件文件名\"}");
                    return;
                }
                builder.header("X-Filename", filename);
            }
            InputStream input = request.getInputStream();
            AtomicBoolean sent = new AtomicBoolean();
            body = HttpRequest.BodyPublishers.ofInputStream(() -> sent.compareAndSet(false, true) ? input : null);
            if (length > 0) body = HttpRequest.BodyPublishers.fromPublisher(body, length);
        }
        boolean eventStream = path.endsWith("/stream") && path.startsWith("/api/tasks/");
        if (eventStream) builder.header("Accept", "text/event-stream");
        String range = request.getHeader("Range");
        if ("GET".equals(method) && path.endsWith("/download") && range != null
                && range.matches("bytes=(?:[0-9]{1,18}-[0-9]{0,18}|-[0-9]{1,18})")) builder.header("Range", range);
        try {
            var remote = client.send(builder.method(method, body).build(), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream source = remote.body()) {
                int status = remote.statusCode();
                if (status >= 300 && status < 400) {
                    json(servletResponse, 502, "{\"detail\":\"办公工作台拒绝了内部重定向\"}");
                    return;
                }
                String remoteType = remote.headers().firstValue("Content-Type").orElse("application/octet-stream");
                var disposition = remote.headers().firstValue("Content-Disposition")
                        .filter(value -> value.length() < 3500 && value.toLowerCase(Locale.ROOT).startsWith("attachment"));
                boolean attachment = disposition.isPresent();
                if (path.startsWith("/api/") && !attachment && !SAFE_TYPES.contains(mediaType(remoteType))) {
                    json(servletResponse, 502, "{\"detail\":\"办公工作台返回了不受支持的数据格式\"}");
                    return;
                }
                if (status >= 400 && !path.startsWith("/api/")) {
                    json(servletResponse, status, "{\"detail\":\"办公界面资源不可用\"}");
                    return;
                }
                servletResponse.setStatus(status);
                servletResponse.setContentType(attachment ? "application/octet-stream" : remoteType);
                disposition.ifPresent(value -> servletResponse.setHeader("Content-Disposition", value));
                for (String name : Set.of("Content-Length", "Accept-Ranges", "Content-Range")) {
                    remote.headers().firstValue(name).ifPresent(value -> servletResponse.setHeader(name, value));
                }
                if (eventStream) servletResponse.setHeader("X-Accel-Buffering", "no");
                if ("HEAD".equals(method)) return;
                var output = servletResponse.getOutputStream();
                byte[] buffer = new byte[32 * 1024];
                for (int count; (count = source.read(buffer)) != -1;) {
                    if (count == 0) continue;
                    output.write(buffer, 0, count);
                    if (eventStream) output.flush();
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            if (!servletResponse.isCommitted()) {
                servletResponse.resetBuffer();
                json(servletResponse, 503, "{\"detail\":\"办公工作台连接已取消\"}");
            }
        } catch (IOException | IllegalArgumentException ex) {
            if (!servletResponse.isCommitted()) {
                servletResponse.resetBuffer();
                servletResponse.setHeader("Content-Length", null);
                servletResponse.setHeader("Content-Disposition", null);
                json(servletResponse, 502, "{\"detail\":\"办公工作台服务未响应\"}");
            }
        }
    }
}
