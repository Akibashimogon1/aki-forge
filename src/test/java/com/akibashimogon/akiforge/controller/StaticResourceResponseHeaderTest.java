package com.akibashimogon.akiforge.controller;

import com.akibashimogon.akiforge.constant.AppConstant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 静态资源的响应头与路径边界测试。
 * 生成页与主站同源，响应头决定了它在浏览器里的权限边界，因此单独覆盖。
 */
class StaticResourceResponseHeaderTest {

    private final StaticResourceController controller = new StaticResourceController();
    private final String deployKey = "hdr" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

    @AfterEach
    void cleanUp() throws IOException {
        Path directory = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR, deployKey);
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(directory)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // 清理失败不影响断言结果
                }
            });
        }
    }

    @Test
    void servesExistingHtmlWithSecurityHeaders() throws IOException {
        Path directory = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR, deployKey);
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("index.html"), "<html><body>probe</body></html>", StandardCharsets.UTF_8);

        ResponseEntity<?> response = serve("/static/" + deployKey + "/index.html");

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("text/html; charset=UTF-8", response.getHeaders().getFirst("Content-Type"));
        assertSecurityHeaders(response);
    }

    @Test
    void directoryAccessRedirectKeepsSecurityHeaders() {
        ResponseEntity<?> response = serve("/static/" + deployKey);

        assertEquals(HttpStatus.MOVED_PERMANENTLY, response.getStatusCode());
        assertEquals("/api/static/" + deployKey + "/", response.getHeaders().getFirst("Location"));
        assertSecurityHeaders(response);
    }

    @Test
    void missingFileReturnsNotFoundWithoutSecurityHeaders() {
        ResponseEntity<?> response = serve("/static/" + deployKey + "/not-exist.html");

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertNull(response.getHeaders().getFirst("Content-Security-Policy"));
    }

    @Test
    void rejectsTraversalOutsidePreviewRoot() {
        ResponseEntity<?> response = serve("/static/" + deployKey + "/../../application.yml");

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertNull(response.getBody());
    }

    @Test
    void rejectsIllegalDeployKey() {
        ResponseEntity<?> response = serve("/static/../application.yml");

        assertTrue(response.getStatusCode() == HttpStatus.BAD_REQUEST || response.getStatusCode() == HttpStatus.NOT_FOUND);
    }

    private ResponseEntity<?> serve(String handlerPath) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api" + handlerPath);
        request.setAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE, handlerPath);
        String[] parts = handlerPath.split("/");
        String key = parts.length > 2 ? parts[2] : "";
        return controller.serveStaticResource(key, request);
    }

    private static void assertSecurityHeaders(ResponseEntity<?> response) {
        assertEquals("nosniff", response.getHeaders().getFirst("X-Content-Type-Options"));
        assertEquals("frame-ancestors 'self'", response.getHeaders().getFirst("Content-Security-Policy"));
        assertEquals("no-referrer", response.getHeaders().getFirst("Referrer-Policy"));
    }
}
