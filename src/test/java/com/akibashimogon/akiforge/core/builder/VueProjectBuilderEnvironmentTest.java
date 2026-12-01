package com.akibashimogon.akiforge.core.builder;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VueProjectBuilderEnvironmentTest {

    @Test
    void removesSecretsAndPassesOnlyWhitelistedEnvironmentVariables() {
        Map<String, String> source = Map.of(
                "PATH", "safe-path",
                "HOME", "safe-home",
                "LANG", "en_US.UTF-8",
                "DEEPSEEK_API_KEY", "sensitive",
                "SERVICE_SECRET", "sensitive",
                "ACCESS_TOKEN", "sensitive",
                "USER_PASSWORD", "sensitive",
                "THIRD_PARTY_API_URL", "sensitive",
                "UNRELATED_SETTING", "not-whitelisted");

        Map<String, String> sanitized = VueProjectBuilder.buildSanitizedEnvironment(source);

        assertEquals("safe-path", sanitized.get("PATH"));
        assertEquals("safe-home", sanitized.get("HOME"));
        assertFalse(sanitized.containsKey("DEEPSEEK_API_KEY"));
        assertFalse(sanitized.containsKey("SERVICE_SECRET"));
        assertFalse(sanitized.containsKey("ACCESS_TOKEN"));
        assertFalse(sanitized.containsKey("USER_PASSWORD"));
        assertFalse(sanitized.containsKey("THIRD_PARTY_API_URL"));
        assertFalse(sanitized.containsKey("UNRELATED_SETTING"));
    }

    @Test
    void acceptsOnlyExactNpmInstallAndBuildCommands() {
        assertTrue(VueProjectBuilder.isAllowedCommand("npm install"));
        assertTrue(VueProjectBuilder.isAllowedCommand("npm.cmd run build"));
        assertFalse(VueProjectBuilder.isAllowedCommand("npm install --ignore-scripts=false"));
        assertFalse(VueProjectBuilder.isAllowedCommand("npm run build && whoami"));
        assertFalse(VueProjectBuilder.isAllowedCommand("C:\\tools\\npm.cmd install"));
    }
}
