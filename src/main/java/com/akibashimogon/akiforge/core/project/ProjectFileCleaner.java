package com.akibashimogon.akiforge.core.project;

import lombok.extern.slf4j.Slf4j;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 清理项目中不再被引用的源码文件。
 * <p>
 * 增量生成时模型只返回变更文件，旧的结构文件会残留（例如重构后仍有旧的 {@code Users.vue}）。
 * 这里从入口文件出发解析 import 关系，把不可达的 {@code .vue}/{@code .js} 移到 {@code .trash} 目录，
 * 而不是直接删除，便于人工核对与恢复。解析不出引用关系时直接跳过，避免误删。
 *
 * @author <a href="https://github.com/Akibashimogon1">Akibashimogon1</a>（2026 衍生改造，版权与授权见根目录 LICENSE）
 */
@Slf4j
public final class ProjectFileCleaner {

    private static final Pattern IMPORT_PATTERN = Pattern.compile(
            "(?:import\\s+(?:[^;'\"\\n]*?\\s+from\\s+)?|import\\s*\\(\\s*)['\"]([^'\"]+)['\"]");

    private static final Pattern SCRIPT_SRC_PATTERN = Pattern.compile(
            "<script[^>]*\\ssrc=['\"]([^'\"]+)['\"]");

    private static final Set<String> CLEANABLE_EXTENSIONS = Set.of("vue", "js");

    private static final String ENTRY_HTML = "index.html";

    private static final String ENTRY_SCRIPT = "src/main.js";

    private static final String TRASH_DIR = ".trash";

    private static final DateTimeFormatter TRASH_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private ProjectFileCleaner() {
    }

    /**
     * 清理入口文件不可达的源码
     *
     * @param projectDir 项目目录
     * @return 被移动的文件相对路径列表
     */
    public static List<String> cleanUnreachable(File projectDir) {
        if (projectDir == null || !projectDir.isDirectory()) {
            return List.of();
        }
        Path root = projectDir.toPath();
        if (!Files.isRegularFile(root.resolve(ENTRY_HTML))) {
            log.info("项目缺少 index.html，跳过孤立文件清理");
            return List.of();
        }
        Set<String> reachable = resolveReachable(root);
        if (reachable.isEmpty()) {
            log.info("未能解析项目引用关系，跳过孤立文件清理");
            return List.of();
        }
        String trashDir = TRASH_DIR + "/" + LocalDateTime.now().format(TRASH_TIMESTAMP);
        List<String> removed = new ArrayList<>();
        for (String relativePath : listCleanableFiles(root)) {
            if (reachable.contains(relativePath)) {
                continue;
            }
            try {
                Path source = root.resolve(relativePath);
                Path target = root.resolve(trashDir).resolve(relativePath);
                Files.createDirectories(target.getParent());
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
                removed.add(relativePath);
            } catch (IOException e) {
                log.warn("移动孤立文件失败: {}", relativePath, e);
            }
        }
        if (removed.isEmpty()) {
            log.info("未发现需要清理的孤立源码文件");
        } else {
            log.info("已移出 {} 个未被引用的源码文件到 {}: {}", removed.size(), trashDir, removed);
        }
        return removed;
    }

    /**
     * 从入口文件出发解析可达文件集合
     */
    private static Set<String> resolveReachable(Path root) {
        Set<String> reachable = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        enqueueIfExists(root, reachable, queue, ENTRY_HTML);
        enqueueIfExists(root, reachable, queue, ENTRY_SCRIPT);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            Path currentFile = root.resolve(current);
            String content;
            try {
                content = Files.readString(currentFile, StandardCharsets.UTF_8);
            } catch (IOException e) {
                log.warn("读取源码失败，忽略其引用关系: {}", current, e);
                continue;
            }
            for (String reference : extractReferences(content)) {
                for (String resolved : resolveReferenceCandidates(current, reference)) {
                    enqueueIfExists(root, reachable, queue, resolved);
                }
            }
        }
        return reachable;
    }

    private static void enqueueIfExists(Path root, Set<String> reachable, Deque<String> queue, String relativePath) {
        if (relativePath == null || !Files.isRegularFile(root.resolve(relativePath))) {
            return;
        }
        if (reachable.add(relativePath)) {
            queue.add(relativePath);
        }
    }

    /**
     * 提取 import 语句与 index.html 中的 script src
     */
    private static List<String> extractReferences(String content) {
        List<String> references = new ArrayList<>();
        Matcher importMatcher = IMPORT_PATTERN.matcher(content);
        while (importMatcher.find()) {
            references.add(importMatcher.group(1));
        }
        Matcher scriptMatcher = SCRIPT_SRC_PATTERN.matcher(content);
        while (scriptMatcher.find()) {
            references.add(scriptMatcher.group(1));
        }
        return references;
    }

    /**
     * 把 import 路径解析成项目内候选相对路径，三方包引用返回空列表。
     * <p>
     * 省略扩展名的引用（Vue 里很常见，如 {@code from './views/List'}）会展开成
     * {@code .js}、{@code .vue}、{@code /index.js}、{@code /index.vue} 多个候选，
     * 由调用方按存在性筛选，避免把实际可达的文件误判成孤立文件。
     */
    private static List<String> resolveReferenceCandidates(String currentRelativePath, String reference) {
        if (reference == null || reference.isBlank()) {
            return List.of();
        }
        String cleaned = reference.split("[?#]")[0].trim();
        if (cleaned.isEmpty()) {
            return List.of();
        }
        String candidate;
        if (cleaned.startsWith("@/")) {
            candidate = "src/" + cleaned.substring(2);
        } else if (cleaned.startsWith("/")) {
            candidate = cleaned.substring(1);
        } else if (cleaned.startsWith("./") || cleaned.startsWith("../")) {
            int slashIndex = currentRelativePath.lastIndexOf('/');
            String parent = slashIndex < 0 ? "" : currentRelativePath.substring(0, slashIndex);
            candidate = normalize(parent + "/" + cleaned);
        } else {
            // 三方包引用，不属于项目内文件
            return List.of();
        }
        if (candidate == null) {
            return List.of();
        }
        if (hasExtension(candidate)) {
            return List.of(candidate);
        }
        return List.of(
                candidate + ".js",
                candidate + ".vue",
                candidate + "/index.js",
                candidate + "/index.vue",
                candidate);
    }

    private static String normalize(String path) {
        try {
            Path normalized = Paths.get(path).normalize();
            String result = normalized.toString().replace('\\', '/');
            if (result.startsWith("..")) {
                return null;
            }
            return result;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 判断路径是否带扩展名
     */
    private static boolean hasExtension(String path) {
        int slashIndex = path.lastIndexOf('/');
        int dotIndex = path.lastIndexOf('.');
        return dotIndex > slashIndex;
    }

    /**
     * 列出可清理的源码文件（src 下的 .vue/.js）
     */
    private static List<String> listCleanableFiles(Path root) {
        Path srcRoot = root.resolve("src");
        if (!Files.isDirectory(srcRoot)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.walk(srcRoot, 8)) {
            return stream.filter(Files::isRegularFile)
                    .map(path -> root.relativize(path).toString().replace('\\', '/'))
                    .filter(ProjectFileCleaner::isCleanable)
                    .sorted()
                    .toList();
        } catch (IOException e) {
            log.warn("遍历 src 目录失败: {}", srcRoot, e);
            return List.of();
        }
    }

    private static boolean isCleanable(String relativePath) {
        int dotIndex = relativePath.lastIndexOf('.');
        if (dotIndex < 0) {
            return false;
        }
        return CLEANABLE_EXTENSIONS.contains(relativePath.substring(dotIndex + 1).toLowerCase(Locale.ROOT));
    }
}
