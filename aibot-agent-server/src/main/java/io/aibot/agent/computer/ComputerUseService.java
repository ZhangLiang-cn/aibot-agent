package io.aibot.agent.computer;

import java.awt.AWTException;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;

@Service
public class ComputerUseService {
    private final JdbcTemplate jdbc;
    private final ConcurrentHashMap<String, CompletableFuture<String>> approvals = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Map<String, Object>> approvalDetails = new ConcurrentHashMap<>();
    private final java.util.Set<String> taskApprovedConversations = ConcurrentHashMap.newKeySet();
    private volatile Robot robot;

    public ComputerUseService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Object> status() {
        Rectangle bounds = screenBounds();
        return Map.of(
            "enabled", bool("computer_control_enabled", false),
            "screenCaptureEnabled", bool("computer_screen_capture_enabled", false),
            "inputControlEnabled", bool("computer_input_control_enabled", false),
            "approvalMode", value("computer_approval_mode", "ask"),
            "available", !GraphicsEnvironment.isHeadless(),
            "screenWidth", bounds.width,
            "screenHeight", bounds.height,
            "platform", System.getProperty("os.name", "unknown")
        );
    }

    public Map<String, Object> updatePermission(PermissionRequest request) {
        if (request == null) throw bad("电脑权限设置不能为空");
        if (!List.of("ask", "automatic").contains(request.approvalMode()))
            throw bad("操作授权模式不合法");
        boolean desktopAvailable = !GraphicsEnvironment.isHeadless();
        if (request.enabled() && !desktopAvailable)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "未检测到可交互桌面会话。请在已登录的 Windows 桌面中启动 AIBOT，然后点击“重新检测桌面会话”。");
        save("computer_control_enabled", Boolean.toString(request.enabled()));
        save("computer_screen_capture_enabled", Boolean.toString(request.enabled() && desktopAvailable && request.screenCaptureEnabled()));
        save("computer_input_control_enabled", Boolean.toString(request.enabled() && desktopAvailable && request.inputControlEnabled()));
        save("computer_approval_mode", request.approvalMode());
        // Any permission change invalidates outstanding and task-wide approvals.
        taskApprovedConversations.clear();
        approvals.values().forEach(future -> future.complete("deny"));
        return status();
    }

    public List<Map<String, Object>> toolDefinitions() {
        Map<String, Object> empty = Map.of("type", "object", "properties", Map.of(), "additionalProperties", false);
        Map<String, Object> point = Map.of("type", "object",
            "properties", Map.of(
                "x", Map.of("type", "integer", "minimum", 0, "maximum", 1000),
                "y", Map.of("type", "integer", "minimum", 0, "maximum", 1000),
                "button", Map.of("type", "string", "enum", List.of("left", "right")),
                "clickCount", Map.of("type", "integer", "enum", List.of(1, 2))
            ),
            "required", List.of("x", "y"), "additionalProperties", false);
        Map<String, Object> type = Map.of("type", "object",
            "properties", Map.of("text", Map.of("type", "string", "maxLength", 4000)),
            "required", List.of("text"), "additionalProperties", false);
        Map<String, Object> key = Map.of("type", "object",
            "properties", Map.of("key", Map.of("type", "string", "enum",
                List.of("ENTER", "TAB", "ESC", "BACKSPACE", "DELETE", "SPACE", "UP", "DOWN", "LEFT", "RIGHT",
                    "HOME", "END", "CTRL+A", "CTRL+C", "CTRL+V", "CTRL+S", "ALT+TAB", "CTRL+SHIFT+ESC"))),
            "required", List.of("key"), "additionalProperties", false);
        Map<String, Object> scroll = Map.of("type", "object",
            "properties", Map.of(
                "direction", Map.of("type", "string", "enum", List.of("up", "down")),
                "amount", Map.of("type", "integer", "minimum", 1, "maximum", 5)
            ),
            "required", List.of("direction", "amount"), "additionalProperties", false);
        java.util.ArrayList<Map<String, Object>> tools = new java.util.ArrayList<>();
        if (!enabled()) return tools;
        if (bool("computer_screen_capture_enabled", false))
            tools.add(function("computer_screenshot", "读取当前主显示器截图。仅在用户已授权屏幕读取时使用。", empty));
        if (bool("computer_input_control_enabled", false)) {
            tools.add(function("computer_click", "在当前屏幕上点击坐标。坐标使用 0 到 1000 的归一化比例。", point));
            tools.add(function("computer_type", "在当前焦点位置输入文本。", type));
            tools.add(function("computer_press_key", "按下白名单中的键或快捷键。", key));
            tools.add(function("computer_scroll", "在当前鼠标位置滚动屏幕。", scroll));
        }
        return tools;
    }

    public Map<String, Object> execute(String name, JsonNode args, String conversationId, SseEmitter emitter) {
        if (!enabled()) throw forbidden("用户尚未允许 AIBOT 控制本地电脑");
        if (args == null || !args.isObject()) throw bad("电脑操作参数格式不正确");
        try {
            return switch (name) {
                case "computer_screenshot" -> screenshot();
                case "computer_click" -> click(args, conversationId, emitter);
                case "computer_type" -> type(args, conversationId, emitter);
                case "computer_press_key" -> pressKey(args, conversationId, emitter);
                case "computer_scroll" -> scroll(args, conversationId, emitter);
                default -> throw bad("不支持的电脑操作");
            };
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "电脑操作失败：" + safe(ex));
        }
    }

    public boolean respondApproval(String id, String decision) {
        if (!List.of("allow_once", "allow_task", "deny").contains(decision)) throw bad("授权决定不合法");
        CompletableFuture<String> future = approvals.get(id);
        if (future == null) return false;
        return future.complete(decision);
    }

    public Map<String, Object> approval(String id) {
        return approvalDetails.getOrDefault(id, Map.of());
    }

    public void finishConversation(String conversationId) {
        if (conversationId != null) taskApprovedConversations.remove(conversationId);
    }

    private Map<String, Object> click(JsonNode args, String conversationId, SseEmitter emitter) throws Exception {
        requireInput();
        approve("点击屏幕坐标", "computer_click", Map.of("x", args.path("x").asInt(), "y", args.path("y").asInt()), conversationId, emitter);
        requireInput();
        Rectangle b = screenBounds();
        int x = coordinate(args.path("x").asInt(), b.width) + b.x;
        int y = coordinate(args.path("y").asInt(), b.height) + b.y;
        String button = args.path("button").asString("left");
        int mask = "right".equals(button) ? InputEvent.BUTTON3_DOWN_MASK : InputEvent.BUTTON1_DOWN_MASK;
        Robot r = robot();
        r.mouseMove(x, y);
        int count = Math.max(1, Math.min(2, args.path("clickCount").asInt(1)));
        for (int i = 0; i < count; i++) {
            r.mousePress(mask); r.delay(70); r.mouseRelease(mask); r.delay(90);
        }
        return Map.of("success", true, "action", "click", "x", x, "y", y, "button", button, "clickCount", count);
    }

    private Map<String, Object> type(JsonNode args, String conversationId, SseEmitter emitter) throws Exception {
        requireInput();
        String text = args.path("text").asString("");
        if (text.isBlank() || text.length() > 4000) throw bad("输入文本不能为空且不能超过 4000 个字符");
        approve("输入文本（" + Math.min(text.length(), 40) + " 字符预览）", "computer_type",
            Map.of("preview", text.substring(0, Math.min(text.length(), 80))), conversationId, emitter);
        requireInput();
        Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
        java.awt.datatransfer.Transferable previous = null;
        try { previous = clipboard.getContents(null); } catch (Exception ignored) {}
        clipboard.setContents(new StringSelection(text), null);
        Robot r = robot();
        r.keyPress(KeyEvent.VK_CONTROL); r.keyPress(KeyEvent.VK_V);
        r.keyRelease(KeyEvent.VK_V); r.keyRelease(KeyEvent.VK_CONTROL);
        r.delay(180);
        if (previous != null) try { clipboard.setContents(new ClipboardTransferable(previous), null); } catch (Exception ignored) {}
        return Map.of("success", true, "action", "type", "characters", text.length());
    }

    private Map<String, Object> pressKey(JsonNode args, String conversationId, SseEmitter emitter) throws Exception {
        requireInput();
        String key = args.path("key").asString("").toUpperCase(java.util.Locale.ROOT);
        approve("按键 " + key, "computer_press_key", Map.of("key", key), conversationId, emitter);
        requireInput();
        int[] keys = keyCodes(key);
        Robot r = robot();
        for (int i = 0; i < keys.length - 1; i++) r.keyPress(keys[i]);
        r.keyPress(keys[keys.length - 1]); r.delay(70); r.keyRelease(keys[keys.length - 1]);
        for (int i = keys.length - 2; i >= 0; i--) r.keyRelease(keys[i]);
        return Map.of("success", true, "action", "press_key", "key", key);
    }

    private Map<String, Object> scroll(JsonNode args, String conversationId, SseEmitter emitter) throws Exception {
        requireInput();
        String direction = args.path("direction").asString("");
        int amount = Math.max(1, Math.min(5, args.path("amount").asInt(1)));
        if (!List.of("up", "down").contains(direction)) throw bad("滚动方向不合法");
        approve("滚动屏幕 " + direction, "computer_scroll", Map.of("direction", direction, "amount", amount), conversationId, emitter);
        requireInput();
        robot().mouseWheel("down".equals(direction) ? amount : -amount);
        return Map.of("success", true, "action", "scroll", "direction", direction, "amount", amount);
    }

    private Map<String, Object> screenshot() throws Exception {
        if (!bool("computer_screen_capture_enabled", false)) throw forbidden("屏幕读取权限未开启");
        if (GraphicsEnvironment.isHeadless()) throw forbidden("当前运行环境没有可用的桌面会话");
        Rectangle bounds = screenBounds();
        BufferedImage captured = robot().createScreenCapture(bounds);
        int maxWidth = 1600;
        if (captured.getWidth() > maxWidth) {
            double ratio = (double) maxWidth / captured.getWidth();
            BufferedImage scaled = new BufferedImage(maxWidth, (int) Math.round(captured.getHeight() * ratio), BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = scaled.createGraphics();
            graphics.drawImage(captured, 0, 0, scaled.getWidth(), scaled.getHeight(), null);
            graphics.dispose();
            captured = scaled;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(captured, "png", out);
        return Map.of("success", true, "action", "screenshot", "width", captured.getWidth(),
            "height", captured.getHeight(), "imageBase64", Base64.getEncoder().encodeToString(out.toByteArray()));
    }

    private void approve(String title, String tool, Map<String, Object> args, String conversationId, SseEmitter emitter) {
        if ("automatic".equals(value("computer_approval_mode", "ask"))) return;
        if (conversationId != null && taskApprovedConversations.contains(conversationId)) return;
        if (emitter == null) throw forbidden("当前操作需要用户授权");
        String id = UUID.randomUUID().toString();
        CompletableFuture<String> future = new CompletableFuture<>();
        approvals.put(id, future);
        Map<String, Object> details = new HashMap<>();
        details.put("id", id); details.put("title", title); details.put("tool", tool); details.put("arguments", args);
        details.put("expiresInSeconds", 120);
        approvalDetails.put(id, details);
        try {
            emitter.send(SseEmitter.event().name("computer_approval").data(details));
            String decision = future.get(120, TimeUnit.SECONDS);
            if ("deny".equals(decision)) throw forbidden("用户拒绝了电脑操作");
            requireInput();
            if ("allow_task".equals(decision) && conversationId != null) taskApprovedConversations.add(conversationId);
        } catch (java.util.concurrent.TimeoutException ex) {
            throw forbidden("电脑操作授权超时，已取消");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw forbidden("电脑操作授权已中断");
        } catch (Exception ex) {
            if (ex instanceof ResponseStatusException rse) throw rse;
            throw forbidden("无法取得电脑操作授权");
        } finally {
            approvals.remove(id); approvalDetails.remove(id);
        }
    }

    private void requireInput() {
        if (!enabled()) throw forbidden("电脑控制权限已关闭");
        if (!bool("computer_input_control_enabled", false)) throw forbidden("鼠标和键盘控制权限未开启");
    }

    private boolean enabled() { return bool("computer_control_enabled", false); }
    private boolean bool(String key, boolean fallback) { return Boolean.parseBoolean(value(key, Boolean.toString(fallback))); }
    private String value(String key, String fallback) {
        try { return jdbc.query("SELECT value FROM app_settings WHERE key=?", (rs, row) -> rs.getString(1), key).stream().findFirst().orElse(fallback); }
        catch (Exception ex) { return fallback; }
    }
    private void save(String key, String value) {
        jdbc.update("INSERT INTO app_settings(key,value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value", key, value);
    }
    private Rectangle screenBounds() {
        if (GraphicsEnvironment.isHeadless()) return new Rectangle(0, 0, 0, 0);
        return GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration().getBounds();
    }
    private int coordinate(int normalized, int size) {
        if (normalized < 0 || normalized > 1000) throw bad("坐标必须在 0 到 1000 之间");
        return Math.max(0, Math.min(size - 1, (int) Math.round(normalized * (size - 1) / 1000.0)));
    }
    private Robot robot() throws AWTException {
        if (GraphicsEnvironment.isHeadless()) throw forbidden("当前运行环境没有可用的桌面会话");
        if (robot == null) synchronized (this) { if (robot == null) robot = new Robot(); }
        return robot;
    }
    private int[] keyCodes(String key) {
        return switch (key) {
            case "ENTER" -> new int[]{KeyEvent.VK_ENTER};
            case "TAB" -> new int[]{KeyEvent.VK_TAB};
            case "ESC" -> new int[]{KeyEvent.VK_ESCAPE};
            case "BACKSPACE" -> new int[]{KeyEvent.VK_BACK_SPACE};
            case "DELETE" -> new int[]{KeyEvent.VK_DELETE};
            case "SPACE" -> new int[]{KeyEvent.VK_SPACE};
            case "UP" -> new int[]{KeyEvent.VK_UP};
            case "DOWN" -> new int[]{KeyEvent.VK_DOWN};
            case "LEFT" -> new int[]{KeyEvent.VK_LEFT};
            case "RIGHT" -> new int[]{KeyEvent.VK_RIGHT};
            case "HOME" -> new int[]{KeyEvent.VK_HOME};
            case "END" -> new int[]{KeyEvent.VK_END};
            case "CTRL+A" -> new int[]{KeyEvent.VK_CONTROL, KeyEvent.VK_A};
            case "CTRL+C" -> new int[]{KeyEvent.VK_CONTROL, KeyEvent.VK_C};
            case "CTRL+V" -> new int[]{KeyEvent.VK_CONTROL, KeyEvent.VK_V};
            case "CTRL+S" -> new int[]{KeyEvent.VK_CONTROL, KeyEvent.VK_S};
            case "ALT+TAB" -> new int[]{KeyEvent.VK_ALT, KeyEvent.VK_TAB};
            case "CTRL+SHIFT+ESC" -> new int[]{KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_ESCAPE};
            default -> throw bad("按键不在允许列表中");
        };
    }
    private Map<String, Object> function(String name, String description, Map<String, Object> parameters) {
        return Map.of("type", "function", "function", Map.of("name", name, "description", description, "parameters", parameters));
    }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    private static ResponseStatusException forbidden(String message) { return new ResponseStatusException(HttpStatus.FORBIDDEN, message); }
    private static String safe(Exception ex) { String m = ex.getMessage(); return m == null || m.isBlank() ? ex.getClass().getSimpleName() : m.substring(0, Math.min(240, m.length())); }

    public record PermissionRequest(boolean enabled, boolean screenCaptureEnabled, boolean inputControlEnabled, String approvalMode) {}
    public record ApprovalResponse(String decision) {}

    private static final class ClipboardTransferable implements java.awt.datatransfer.Transferable {
        private final java.awt.datatransfer.Transferable delegate;
        private ClipboardTransferable(java.awt.datatransfer.Transferable delegate) { this.delegate = delegate; }
        public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() { return delegate.getTransferDataFlavors(); }
        public boolean isDataFlavorSupported(DataFlavor flavor) { return delegate.isDataFlavorSupported(flavor); }
        public Object getTransferData(DataFlavor flavor) throws java.awt.datatransfer.UnsupportedFlavorException, java.io.IOException {
            return delegate.getTransferData(flavor);
        }
    }
}
