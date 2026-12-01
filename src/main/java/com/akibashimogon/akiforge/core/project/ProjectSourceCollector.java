package com.akibashimogon.akiforge.core.project;

import lombok.extern.slf4j.Slf4j;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 收集项目现有源码，供增量生成时注入给模型
 *
 * @author <a href="https://github.com/akiba-shimogon">akiba-shimogon</a>（2026 衍生改造，版权与授权见根目录 LICENSE）
 */
@Slf4j
public final class ProjectSourceCollector {

    /**
     * 允许注入的文件后缀
     */
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("html", "js", "json", "vue", "css");

    /**
     * 遍历时直接跳过的目录
     */
    private static final Set<String> SKIPPED_DIRECTORIES = Set.of(
            "node_modules", "dist", ".git", ".trash", ".aki-backup");

    /**
     * 入口文件优先注入，其余按路径排序
     */
    private static final List<String> ENTRY_PRIORITY = List.of(
            "index.html", "package.json", "vite.config.js", "src/main.js", "src/App.vue");

    private static final long MAX_FILE_BYTES = 128L * 1024;

    private static final long MAX_TOTAL_BYTES = 400L * 1024;

    private static final int MAX_FILES = 24;

    private static final int MAX_DEPTH = 6;

    private ProjectSourceCollector() {
    }

    /**
     * 收集项目源码并拼成 FILE 块文本
     *
     * @param projectDir 项目目录
     * @return 源码文本，目录不存在或无源码时返回空串
     */
    public static String collect(File projectDir) {
        if (projectDir == null || !projectDir.isDirectory()) {
            return "";
        }
        Path root = projectDir.toPath();
        List<String> relativePaths = listSourceFiles(root);
        if (relativePaths.isEmpty()) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        long totalBytes = 0;
        int fileCount = 0;
        for (String relativePath : relativePaths) {
            Path path = root.resolve(relativePath);
            try {
                long size = Files.size(path);
                if (size > MAX_FILE_BYTES) {
                    log.warn("源码文件超过单文件上限，跳过注入: {} ({} 字节)", relativePath, size);
                    continue;
                }
                if (totalBytes + size > MAX_TOTAL_BYTES) {
                    log.warn("源码总量超过注入上限，在 {} 处截断", relativePath);
                    break;
                }
                String content = Files.readString(path, StandardCharsets.UTF_8);
                builder.append("<FILE path=\"").append(relativePath).append("\">\n")
                        .append(content)
                        .append("\n</FILE>\n");
                totalBytes += size;
                fileCount++;
                if (fileCount >= MAX_FILES) {
                    log.warn("源码文件数量达到上限，剩余文件不再注入");
                    break;
                }
            } catch (IOException e) {
                log.warn("读取源码失败，跳过: {}", relativePath, e);
            }
        }
        log.info("注入现有源码 {} 个文件，共 {} 字节", fileCount, totalBytes);
        return builder.toString();
    }

    /**
     * 列出可注入的源码文件，按入口优先级排序
     */
    private static List<String> listSourceFiles(Path root) {
        List<String> result = new ArrayList<>();
        try {
            Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), MAX_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (!dir.equals(root) && SKIPPED_DIRECTORIES.contains(dir.getFileName().toString())) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String relativePath = root.relativize(file).toString().replace('\\', '/');
                    if (isSourceFile(relativePath)) {
                        result.add(relativePath);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            log.warn("遍历项目源码失败: {}", root, e);
            return List.of();
        }
        result.sort(Comparator.comparingInt(ProjectSourceCollector::entryPriority)
                .thenComparing(Comparator.naturalOrder()));
        return result;
    }

    private static boolean isSourceFile(String relativePath) {
        String[] segments = relativePath.split("/");
        for (int i = 0; i < segments.length - 1; i++) {
            if (SKIPPED_DIRECTORIES.contains(segments[i])) {
                return false;
            }
        }
        int dotIndex = relativePath.lastIndexOf('.');
        if (dotIndex < 0) {
            return false;
        }
        return ALLOWED_EXTENSIONS.contains(relativePath.substring(dotIndex + 1).toLowerCase(Locale.ROOT));
    }

    private static int entryPriority(String relativePath) {
        int index = ENTRY_PRIORITY.indexOf(relativePath);
        return index < 0 ? ENTRY_PRIORITY.size() : index;
    }
}
