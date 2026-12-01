package com.akibashimogon.akiforge.controller;

import com.akibashimogon.akiforge.constant.AppConstant;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * 静态资源访问
 */
@RestController
@RequestMapping("/static")
public class StaticResourceController {

    // 应用生成根目录（用于浏览）
    private static final String PREVIEW_ROOT_DIR = AppConstant.CODE_OUTPUT_ROOT_DIR;
    private static final Pattern DEPLOY_KEY_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    /**
     * 提供静态资源访问，支持目录重定向
     * 访问格式：http://localhost:8123/api/static/{deployKey}[/{fileName}]
     */
    @GetMapping("/{deployKey}/**")
    public ResponseEntity<Resource> serveStaticResource(
            @PathVariable String deployKey,
            HttpServletRequest request) {
        if (deployKey == null || !DEPLOY_KEY_PATTERN.matcher(deployKey).matches()) {
            return ResponseEntity.badRequest().build();
        }
        try {
            // 获取资源路径
            String handlerPath = (String) request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);
            String routePrefix = "/static/" + deployKey;
            if (handlerPath == null || !handlerPath.startsWith(routePrefix)) {
                return ResponseEntity.badRequest().build();
            }
            String resourcePath;
            try {
                resourcePath = UriUtils.decode(
                        handlerPath.substring(routePrefix.length()), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                return ResponseEntity.badRequest().build();
            }
            // 如果是目录访问（不带斜杠），重定向到带斜杠的URL
            if (resourcePath.isEmpty()) {
                HttpHeaders headers = securityHeaders();
                headers.add("Location", request.getRequestURI() + "/");
                return new ResponseEntity<>(headers, HttpStatus.MOVED_PERMANENTLY);
            }
            // 默认返回 index.html
            if (resourcePath.equals("/")) {
                resourcePath = "/index.html";
            }
            Path root = Path.of(PREVIEW_ROOT_DIR).toAbsolutePath().normalize();
            Path target = root.resolve(deployKey + resourcePath).normalize();
            if (!target.startsWith(root)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }
            // 检查文件是否存在
            if (!Files.exists(target)) {
                return ResponseEntity.notFound().build();
            }
            // 返回文件资源
            Resource resource = new FileSystemResource(target.toFile());
            HttpHeaders headers = securityHeaders();
            headers.set("Content-Type", getContentTypeWithCharset(target.toString()));
            return ResponseEntity.ok()
                    .headers(headers)
                    .body(resource);
        } catch (InvalidPathException e) {
            return ResponseEntity.badRequest().build();
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    /**
     * 生成页与主站同源，必须给静态资源预设安全边界。
     * <p>
     * nosniff：防浏览器把文本类产物按 MIME 嗅探成脚本执行；
     * frame-ancestors 'self'：防外部站点把生成页嵌成 iframe 做点击劫持；
     * no-referrer：防生成页里的外链请求把部署地址带出去。
     */
    private static HttpHeaders securityHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Content-Security-Policy", "frame-ancestors 'self'");
        headers.set("Referrer-Policy", "no-referrer");
        return headers;
    }

    /**
     * 根据文件扩展名返回带字符编码的 Content-Type
     */
    private String getContentTypeWithCharset(String filePath) {
        if (filePath.endsWith(".html")) return "text/html; charset=UTF-8";
        if (filePath.endsWith(".css")) return "text/css; charset=UTF-8";
        if (filePath.endsWith(".js")) return "application/javascript; charset=UTF-8";
        if (filePath.endsWith(".png")) return "image/png";
        if (filePath.endsWith(".jpg")) return "image/jpeg";
        return "application/octet-stream";
    }
}
