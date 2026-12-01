package io.aibot.agent.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ModelConnectionTesterTest {
    @Test
    void translatesInsufficientBalanceWithoutExposingProviderPayload() {
        assertEquals("模型服务额度不足或账户欠费。请前往服务商控制台充值，或切换到其他已配置模型。",
                ModelErrorTranslator.toUserMessage(402, "Insufficient Balance"));
    }
    @Test
    void translatesAuthenticationAndRateLimitFailures() {
        assertEquals("模型 API 密钥无效或已过期。请检查密钥，或重新配置模型。", ModelErrorTranslator.toUserMessage(401, "invalid api key"));
        assertEquals("模型服务请求过于频繁或触发限流。请稍后重试，或切换到其他模型。", ModelErrorTranslator.toUserMessage(429, "rate_limit_exceeded"));
    }
    @Test
    void healthClassificationMatchesProviderBillingAndAuthenticationMessages() {
        assertEquals("INSUFFICIENT_BALANCE", ModelErrorTranslator.healthCode(new ModelApiException(429, "insufficient_balance")));
        assertEquals("INVALID_KEY", ModelErrorTranslator.healthCode(new ModelApiException(400, "invalid_api_key")));
        assertEquals("RATE_LIMITED", ModelErrorTranslator.healthCode(new ModelApiException(400, "rate_limit_exceeded")));
        assertEquals("UNAVAILABLE", ModelErrorTranslator.healthCode(new ModelApiException(408, "")));
        assertEquals("UNAVAILABLE", ModelErrorTranslator.healthCode(new ModelApiException("network", new java.net.http.HttpTimeoutException("timeout"))));
    }
    @Test
    void translatesPermissionMissingModelAndServerFailuresWithoutLeakingPayload() {
        for (int status : new int[] {403, 404, 500, 502, 503, 599}) {
            String message = ModelErrorTranslator.toUserMessage(status, "private-provider-payload");
            org.junit.jupiter.api.Assertions.assertFalse(message.contains("private-provider-payload"));
            org.junit.jupiter.api.Assertions.assertTrue(message.contains(status == 403 ? "权限" : status == 404 ? "不存在" : "暂时不可用"));
        }
    }
    @Test
    void rejectsEmptySuccessfulResponses() {
        for (String reply : new String[] {null, "", "   "}) {
            var error = org.junit.jupiter.api.Assertions.assertThrows(ModelApiException.class,
                    () -> ModelConnectionTester.validateReply(reply));
            assertEquals(502, error.statusCode());
            assertEquals("UNAVAILABLE", ModelErrorTranslator.healthCode(error));
        }
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> ModelConnectionTester.validateReply("连接成功"));
    }
    @Test
    void buildsChatCompletionEndpointFromVersionedBaseUrl() {
        assertEquals("https://api.example.com/v1/chat/completions",
                ModelConnectionTester.chatEndpoint("https://api.example.com/v1/").toString());
    }

    @Test
    void preservesCompatibleModePath() {
        assertEquals("https://api.example.com/compatible-mode/v1/chat/completions",
                ModelConnectionTester.chatEndpoint("https://api.example.com/compatible-mode/v1").toString());
    }

    @Test
    void doesNotDuplicateChatCompletionPath() {
        assertEquals("https://api.example.com/custom/chat/completions",
                ModelConnectionTester.chatEndpoint("https://api.example.com/custom/chat/completions").toString());
    }
}
