package io.aibot.agent.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;

class LocalSecretCipherTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void encryptsAndDecryptsSecretsWithoutPersistingPlaintext() {
        LocalSecretCipher cipher = new LocalSecretCipher(temporaryDirectory.toString());
        String plaintext = "sk-aibot-test-secret";
        String encrypted = cipher.encrypt(plaintext);

        assertNotEquals(plaintext, encrypted);
        assertEquals(plaintext, cipher.decrypt(encrypted));
        assertNotEquals(encrypted, cipher.encrypt(plaintext));
    }
}
