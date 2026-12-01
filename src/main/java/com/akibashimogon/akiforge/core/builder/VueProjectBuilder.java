package com.akibashimogon.akiforge.core.builder;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 构建 Vue 项目
 */
@Slf4j
@Component
public class VueProjectBuilder {

    private static final Set<String> WINDOWS_ENVIRONMENT_KEYS = Set.of(
            "PATH", "SYSTEMROOT", "SYSTEMDRIVE", "TEMP", "TMP", "HOME", "USERPROFILE", "COMSPEC", "PATHEXT", "WINDIR");
    private static final Set<String> UNIX_ENVIRONMENT_KEYS = Set.of("PATH", "HOME", "LANG");
    private static final int FAILURE_LOG_LIMIT = 2000;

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
        File projectDir = new File(projectPath);
        if (!projectDir.exists() || !projectDir.isDirectory()) {
            log.error("项目目录不存在：{}", projectPath);
            return false;
        }
        // 检查是否有 package.json 文件
        File packageJsonFile = new File(projectDir, "package.json");
        if (!packageJsonFile.exists()) {
            log.error("项目目录中没有 package.json 文件：{}", projectPath);
            return false;
        }
        log.info("开始构建 Vue 项目：{}", projectPath);
        // 执行 npm install
        if (!executeNpmInstall(projectDir)) {
            log.error("npm install 执行失败：{}", projectPath);
            return false;
        }
        // 执行 npm run build
        if (!executeNpmBuild(projectDir)) {
            log.error("npm run build 执行失败：{}", projectPath);
            return false;
        }
        // 验证 dist 目录是否生成
        File distDir = new File(projectDir, "dist");
        if (!distDir.exists() || !distDir.isDirectory()) {
            log.error("构建完成但 dist 目录未生成：{}", projectPath);
            return false;
        }
        log.info("Vue 项目构建成功，dist 目录：{}", projectPath);
        return true;
    }

    /**
     * 执行 npm install 命令
     */
    private boolean executeNpmInstall(File projectDir) {
        log.info("执行 npm install...");
        String command = String.format("%s install", buildCommand("npm"));
        return executeCommand(projectDir, command, 300); // 5分钟超时
    }

    /**
     * 执行 npm run build 命令
     */
    private boolean executeNpmBuild(File projectDir) {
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
    private boolean executeCommand(File workingDir, String command, int timeoutSeconds) {
        if (!isAllowedCommand(command)) {
            log.warn("拒绝执行非白名单命令: {}", command);
            return false;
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
                log.error("命令输出末尾: {}", getLogTail(output));
                return false;
            }
            outputReader.join();
            int exitCode = process.exitValue();
            if (exitCode == 0) {
                log.info("命令执行成功: {}", command);
                return true;
            } else {
                log.error("命令执行失败，退出码: {}，输出末尾: {}", exitCode, getLogTail(output));
                return false;
            }
        } catch (InterruptedException e) {
            if (process != null && process.isAlive()) {
                terminateProcessTree(process);
            }
            Thread.currentThread().interrupt();
            log.error("等待命令执行被中断: {}", command, e);
            return false;
        } catch (IOException | RuntimeException e) {
            if (process != null && process.isAlive()) {
                terminateProcessTree(process);
            }
            log.error("执行命令失败: {}, 错误信息: {}", command, e.getMessage(), e);
            return false;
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

    private static String getLogTail(ByteArrayOutputStream output) {
        String buildLog = output.toString(StandardCharsets.UTF_8);
        return buildLog.substring(Math.max(0, buildLog.length() - FAILURE_LOG_LIMIT));
    }

}
