package io.aibot.agent.model;

import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.net.UnknownHostException;
import javax.net.ssl.SSLException;

public final class ModelErrorTranslator {
    private ModelErrorTranslator() {}
    public static String toUserMessage(int status, String body) {
        String detail = body == null ? "" : body.toLowerCase(java.util.Locale.ROOT);
        if (status == 402 || detail.contains("insufficient_balance") || detail.contains("insufficient balance") || detail.contains("余额不足") || detail.contains("billing hard limit")) return "模型服务额度不足或账户欠费。请前往服务商控制台充值，或切换到其他已配置模型。";
        if (status == 401 || detail.contains("invalid api key") || detail.contains("invalid_api_key")) return "模型 API 密钥无效或已过期。请检查密钥，或重新配置模型。";
        if (status == 403 || detail.contains("permission denied") || detail.contains("access denied")) return "当前 API 密钥没有调用该模型的权限。请检查模型权限或更换模型。";
        if (status == 404 || detail.contains("model_not_found") || detail.contains("model not found")) return "模型 ID 或接口地址不存在。请检查模型 ID 与 API 地址。";
        if (status == 408 || detail.contains("timeout") || detail.contains("timed out")) return "模型服务响应超时，请检查网络后重试。";
        if (status == 429 || detail.contains("rate_limit") || detail.contains("rate limit") || detail.contains("too many requests")) return "模型服务请求过于频繁或触发限流。请稍后重试，或切换到其他模型。";
        if (status >= 500 && status <= 599) return "模型服务暂时不可用（服务商返回 " + status + "）。请稍后重试或切换模型。";
        if (status == 0) {
            if (detail.contains("unknownhost") || detail.contains("no such host")) return "无法连接模型服务地址，请检查网络和 API 地址。";
            if (detail.contains("connectexception") || detail.contains("connection refused")) return "无法连接模型服务，请检查服务地址和网络。";
            if (detail.contains("ssl") || detail.contains("certificate")) return "模型服务安全连接失败，请检查网络代理和证书配置。";
        }
        return "模型调用失败。请检查模型配置、网络和服务商状态，或切换到其他模型。";
    }
    public static String toUserMessage(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof ModelApiException api) {
                if (api.statusCode() != 0) return toUserMessage(api.statusCode(), api.responseBody());
                if (api.getCause() != null) { current = api.getCause(); continue; }
                return toUserMessage(0, api.responseBody());
            }
            if (current instanceof HttpTimeoutException) return toUserMessage(408, "timeout");
            if (current instanceof UnknownHostException) return toUserMessage(0, "unknownhost");
            if (current instanceof ConnectException) return toUserMessage(0, "connectexception");
            if (current instanceof SSLException) return toUserMessage(0, "ssl");
            current = current.getCause();
        }
        return toUserMessage(0, error == null ? "" : error.getMessage());
    }
    public static String healthCode(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof ModelApiException api) {
                int status = api.statusCode();
                if (status == 0 && api.getCause() != null) { current = api.getCause(); continue; }
                String message = toUserMessage(status, api.responseBody());
                if (message.equals(toUserMessage(402, ""))) return "INSUFFICIENT_BALANCE";
                if (message.equals(toUserMessage(401, ""))) return "INVALID_KEY";
                if (message.equals(toUserMessage(429, ""))) return "RATE_LIMITED";
                if (status == 0 || status == 408 || (status >= 500 && status <= 599)) return "UNAVAILABLE";
                return "ERROR";
            }
            if (current instanceof HttpTimeoutException) return "UNAVAILABLE";
            current = current.getCause();
        }
        return "UNAVAILABLE";
    }
}
