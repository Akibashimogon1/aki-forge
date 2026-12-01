package com.akibashimogon.akiforge.core.builder;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

/**
 * 构建 Vue 项目。
 * <p>
 * 支持通过环境变量 AKI_INJECT_BUILD_FAILURE=true 注入一次真实构建失败，
 * 用于验证 project_builder -> self_healer 的自愈闭环。该开关默认关闭，生产不开启。
 */
@Slf4j
@Component
public class VueProjectBuilder {

    private static final Set<String> WINDOWS_ENVIRONMENT_KEYS = Set.of(
            "PATH", "SYSTEMROOT", "SYSTEMDRIVE", "TEMP", "TMP", "HOME", "USERPROFILE", "COMSPEC", "PATHEXT", "WINDIR");
    private static final Set<String> UNIX_ENVIRONMENT_KEYS = Set.of("PATH", "HOME", "LANG");
    private static final int FAILURE_LOG_LIMIT = 2000;
    private static final int BUILD_OUTCOME_LOG_LIMIT = 4000;
    /**
     * 记录上次成功安装依赖时的 package.json 哈希
     */
    private static final String INSTALL_HASH_FILE = ".aki-install-hash";
    // 每个进程只注入一次：否则自愈后的二次构建会被再次写坏，自愈永远无法通过
    private static final AtomicBoolean BUILD_FAILURE_INJECTED = new AtomicBoolean(false);

    /**
     * 异步构建 Vue 项目
     *
     * @param projectPath
     */
    public void buildProjectAsync(String projectPath) {
        Thread.ofVirtual().name("vue-builder-" + System.currentTimeMillis())
                .start(() -> {
                    try {
                        buildProject(projectPath);
                    } catch (Exception e) {
                        log.error("异步构建 Vue 项目时发生异常: {}", e.getMessage(), e);
                    }
                });
    }

    /**
     * 构建 Vue 项目
     *
     * @param projectPath 项目根目录路径
     * @return 是否构建成功
     */
    public boolean buildProject(String projectPath) {
        return buildProjectWithLog(projectPath).success();
    }

    public BuildOutcome buildProjectWithLog(String projectPath) {
        StringBuilder buildLog = new StringBuilder();
        if (projectPath == null || projectPath.isBlank()) {
            return buildOutcome(false, "项目目录路径不能为空");
        }
        File projectDir = new File(projectPath);
        if (!projectDir.exists() || !projectDir.isDirectory()) {
            log.error("项目目录不存在：{}", projectPath);
            return buildOutcome(false, "项目目录不存在：" + projectPath);
        }
        // 检查是否有 package.json 文件
        File packageJsonFile = new File(projectDir, "package.json");
        if (!packageJsonFile.exists()) {
            log.error("项目目录中没有 package.json 文件：{}", projectPath);
            return buildOutcome(false, "项目目录中没有 package.json 文件：" + projectPath);
        }
        log.info("开始构建 Vue 项目：{}", projectPath);
        appendLog(buildLog, "开始构建 Vue 项目：" + projectPath);
        // 依赖没变且 node_modules 已存在时跳过 npm install，增量修改可省 5~8 秒
        if (shouldSkipInstall(projectDir)) {
            appendLog(buildLog, "package.json 未变化且 node_modules 已存在，跳过 npm install");
        } else {
            // 执行 npm install
            CommandOutcome installOutcome = executeNpmInstall(projectDir);
            appendLog(buildLog, installOutcome.log());
            if (!installOutcome.success()) {
                log.error("npm install 执行失败：{}", projectPath);
                appendLog(buildLog, "npm install 执行失败");
                return buildOutcome(false, buildLog.toString());
            }
            writeInstallHash(projectDir);
        }
        // 故障注入：仅用于验证自愈链路，默认关闭
        injectBuildFailureIfRequested(projectDir, buildLog);
        // 执行 npm run build
        CommandOutcome buildOutcome = executeNpmBuild(projectDir);
        appendLog(buildLog, buildOutcome.log());
        if (!buildOutcome.success()) {
            log.error("npm run build 执行失败：{}", projectPath);
            appendLog(buildLog, "npm run build 执行失败");
            return buildOutcome(false, buildLog.toString());
        }
        // 验证 dist 目录是否生成
        File distDir = new File(projectDir, "dist");
        if (!distDir.exists() || !distDir.isDirectory()) {
            log.error("构建完成但 dist 目录未生成：{}", projectPath);
            appendLog(buildLog, "构建完成但 dist 目录未生成：" + projectPath);
            return buildOutcome(false, buildLog.toString());
        }
        log.info("Vue 项目构建成功，dist 目录：{}", projectPath);
        appendLog(buildLog, "Vue 项目构建成功，dist 目录：" + distDir.getAbsolutePath());
        return buildOutcome(true, buildLog.toString());
    }

    /**
     * 可控故障注入：向第一个会被编译、且位于自愈读取范围内的源码文件追加非法语句，
     * 制造一次真实构建失败，用来验证 project_builder -> self_healer 的闭环。
     * 默认关闭，只有 AKI_INJECT_BUILD_FAILURE=true 时才生效，不改变任何正常构建行为。
     */
    private void injectBuildFailureIfRequested(File projectDir, StringBuilder buildLog) {
        if (!Boolean.parseBoolean(System.getenv("AKI_INJECT_BUILD_FAILURE"))) {
            return;
        }
        if (!BUILD_FAILURE_INJECTED.compareAndSet(false, true)) {
            log.warn("故障注入：本进程已注入过一次，本次跳过（避免把自愈后的构建再次写坏）");
            return;
        }
        File target = pickInjectableSourceFile(projectDir);
        if (target == null) {
            log.warn("故障注入：未找到可注入的源码文件，本次跳过");
            return;
        }
        try (FileWriter writer = new FileWriter(target, StandardCharsets.UTF_8, true)) {
            writer.write(System.lineSeparator() + "<<<injected-build-failure" + System.lineSeparator());
        } catch (IOException e) {
            log.warn("故障注入：写入失败，本次跳过，原因: {}", e.getMessage());
            return;
        }
        String injectedPath = projectDir.toPath().relativize(target.toPath()).toString();
        log.warn("故障注入：已向 {} 追加非法语句，用于制造构建失败", injectedPath);
        appendLog(buildLog, "故障注入：已向 " + injectedPath + " 追加非法语句，用于验证自愈链路");
    }

    /**
     * 选注入目标：优先 src/main.js，其次 src/App.vue。
     * main.js 内容最简单（只有挂载逻辑），模型修复时不必处理 Vue 模板插值；
     * 两者在 SelfHealerNode 按相对路径字典序取前 6 个源码文件时都在范围内，
     * 保证模型能看到被注入的坏代码。
     */
    private static File pickInjectableSourceFile(File projectDir) {
        for (String candidate : List.of("src/main.js", "src/App.vue")) {
            File file = new File(projectDir, candidate);
            if (file.isFile()) {
                return file;
            }
        }
        File sourceRoot = new File(projectDir, "src");
        if (!sourceRoot.isDirectory()) {
            return null;
        }
        try (Stream<Path> paths = Files.walk(sourceRoot.toPath())) {
            return paths.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                        return name.endsWith(".vue") || name.endsWith(".js");
                    })
                    .min(Comparator.comparing(path -> sourceRoot.toPath().relativize(path).toString()))
                    .map(Path::toFile)
                    .orElse(null);
        } catch (IOException e) {
            log.warn("故障注入：扫描源码文件失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 依赖未变化时跳过 npm install
     * <p>
     * 判断依据是 package.json 的内容哈希：只有上次安装时记录过同一个哈希、且
     * node_modules 仍然存在，才认为依赖可以直接复用。
     */
    private boolean shouldSkipInstall(File projectDir) {
        File nodeModulesDir = new File(projectDir, "node_modules");
        File packageJsonFile = new File(projectDir, "package.json");
        File hashFile = new File(projectDir, INSTALL_HASH_FILE);
        if (!nodeModulesDir.isDirectory() || !packageJsonFile.isFile() || !hashFile.isFile()) {
            return false;
        }
        String currentHash = sha256(packageJsonFile);
        if (currentHash.isEmpty()) {
            return false;
        }
        try {
            String recordedHash = Files.readString(hashFile.toPath(), StandardCharsets.UTF_8).trim();
            boolean same = currentHash.equals(recordedHash);
            if (same) {
                log.info("package.json 未变化，跳过 npm install：{}", projectDir.getAbsolutePath());
            }
            return same;
        } catch (IOException e) {
            log.warn("读取依赖哈希失败，重新安装依赖: {}", hashFile.getAbsolutePath(), e);
            return false;
        }
    }

    private void writeInstallHash(File projectDir) {
        String hash = sha256(new File(projectDir, "package.json"));
        if (hash.isEmpty()) {
            return;
        }
        try {
            Files.writeString(new File(projectDir, INSTALL_HASH_FILE).toPath(), hash, StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("写入依赖哈希失败: {}", projectDir.getAbsolutePath(), e);
        }
    }

    private static String sha256(File file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(Files.readAllBytes(file.toPath())));
        } catch (Exception e) {
            log.warn("计算文件哈希失败: {}", file.getAbsolutePath(), e);
            return "";
        }
    }

    /**
     * 执行 npm install 命令
     */
    private CommandOutcome executeNpmInstall(File projectDir) {
        log.info("执行 npm install...");
        String command = String.format("%s install", buildCommand("npm"));
        return executeCommand(projectDir, command, 300); // 5分钟超时
    }

    /**
     * 执行 npm run build 命令
     */
    private CommandOutcome executeNpmBuild(File projectDir) {
        log.info("执行 npm run build...");
        String command = String.format("%s run build", buildCommand("npm"));
        return executeCommand(projectDir, command, 180); // 3分钟超时
    }

    /**
     * 根据操作系统构造命令
     *
     * @param baseCommand
     * @return
     */
    private String buildCommand(String baseCommand) {
        if (isWindows()) {
            return baseCommand + ".cmd";
        }
        return baseCommand;
    }

    /**
     * 操作系统检测
     *
     * @return
     */
    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase().contains("windows");
    }

    /**
     * 执行命令
     *
     * @param workingDir     工作目录
     * @param command        命令字符串
     * @param timeoutSeconds 超时时间（秒）
     * @return 是否执行成功
     */
    private CommandOutcome executeCommand(File workingDir, String command, int timeoutSeconds) {
        if (!isAllowedCommand(command)) {
            log.warn("拒绝执行非白名单命令: {}", command);
            return new CommandOutcome(false, "拒绝执行非白名单命令: " + command);
        }

        Process process = null;
        try {
            log.info("在目录 {} 中执行命令: {}", workingDir.getAbsolutePath(), command);
            String[] commandParts = command.trim().split("\\s+");
            Map<String, String> sanitizedEnvironment = buildSanitizedEnvironment(System.getenv());
            List<String> processCommand = new ArrayList<>();
            if (isWindows()) {
                processCommand.add(findEnvironmentValue(sanitizedEnvironment, "ComSpec", "cmd.exe"));
                processCommand.add("/c");
                processCommand.add(String.join(" ", commandParts));
            } else {
                processCommand.addAll(Arrays.asList(commandParts));
            }
            ProcessBuilder processBuilder = new ProcessBuilder(processCommand)
                    .directory(workingDir)
                    .redirectErrorStream(true);
            processBuilder.environment().clear();
            processBuilder.environment().putAll(sanitizedEnvironment);
            process = processBuilder.start();

            Process outputProcess = process;
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            Thread outputReader = Thread.ofVirtual().name("vue-builder-output-reader").start(() -> {
                try (InputStream input = outputProcess.getInputStream()) {
                    input.transferTo(output);
                } catch (IOException e) {
                    log.warn("读取构建输出失败: {}", e.getMessage());
                }
            });

            // 等待进程完成，设置超时
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                log.error("命令执行超时（{}秒），强制终止进程", timeoutSeconds);
                terminateProcessTree(process);
                outputReader.join();
                String outputLog = output.toString(StandardCharsets.UTF_8);
                log.error("命令输出末尾: {}", getLogTail(outputLog, FAILURE_LOG_LIMIT));
                return new CommandOutcome(false, outputLog);
            }
            outputReader.join();
            int exitCode = process.exitValue();
            String outputLog = output.toString(StandardCharsets.UTF_8);
            if (exitCode == 0) {
                log.info("命令执行成功: {}", command);
                return new CommandOutcome(true, outputLog);
            } else {
                log.error("命令执行失败，退出码: {}，输出末尾: {}",
                        exitCode, getLogTail(outputLog, FAILURE_LOG_LIMIT));
                return new CommandOutcome(false, outputLog);
            }
        } catch (InterruptedException e) {
            if (process != null && process.isAlive()) {
                terminateProcessTree(process);
            }
            Thread.currentThread().interrupt();
            log.error("等待命令执行被中断: {}", command, e);
            return new CommandOutcome(false, e.getMessage());
        } catch (IOException | RuntimeException e) {
            if (process != null && process.isAlive()) {
                terminateProcessTree(process);
            }
            log.error("执行命令失败: {}, 错误信息: {}", command, e.getMessage(), e);
            return new CommandOutcome(false, e.getMessage());
        }
    }

    static Map<String, String> buildSanitizedEnvironment(Map<String, String> source) {
        Set<String> allowedKeys = isWindows() ? WINDOWS_ENVIRONMENT_KEYS : UNIX_ENVIRONMENT_KEYS;
        Map<String, String> sanitizedEnvironment = new HashMap<>();
        source.forEach((name, value) -> {
            String normalizedName = name.toUpperCase(Locale.ROOT);
            if (allowedKeys.contains(normalizedName) && !containsSensitiveName(normalizedName)) {
                sanitizedEnvironment.put(name, value);
            }
        });
        return sanitizedEnvironment;
    }

    static boolean isAllowedCommand(String command) {
        if (command == null || command.isBlank()) {
            return false;
        }
        String[] parts = command.trim().split("\\s+");
        if (!("npm".equals(parts[0]) || "npm.cmd".equals(parts[0]))) {
            return false;
        }
        return (parts.length == 2 && "install".equals(parts[1]))
                || (parts.length == 3 && "run".equals(parts[1]) && "build".equals(parts[2]));
    }

    private static boolean containsSensitiveName(String name) {
        return name.contains("KEY")
                || name.contains("SECRET")
                || name.contains("TOKEN")
                || name.contains("PASSWORD")
                || name.contains("API");
    }

    private static String findEnvironmentValue(Map<String, String> environment, String name, String defaultValue) {
        return environment.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(defaultValue);
    }

    private static void terminateProcessTree(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    private static BuildOutcome buildOutcome(boolean success, String buildLog) {
        return new BuildOutcome(success, getLogTail(buildLog, BUILD_OUTCOME_LOG_LIMIT));
    }

    private static void appendLog(StringBuilder buildLog, String message) {
        if (message != null && !message.isBlank()) {
            if (!buildLog.isEmpty()) {
                buildLog.append(System.lineSeparator());
            }
            buildLog.append(message);
        }
    }

    private static String getLogTail(String buildLog, int maxLength) {
        if (buildLog == null) {
            return "";
        }
        return buildLog.substring(Math.max(0, buildLog.length() - maxLength));
    }

    public static record BuildOutcome(boolean success, String log) {
    }

    private record CommandOutcome(boolean success, String log) {
    }

}
