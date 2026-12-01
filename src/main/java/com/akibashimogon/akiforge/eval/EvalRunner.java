package com.akibashimogon.akiforge.eval;

import com.akibashimogon.akiforge.constant.AppConstant;
import com.akibashimogon.akiforge.langgraph4j.CodeGenWorkflow;
import com.akibashimogon.akiforge.model.enums.CodeGenTypeEnum;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

@Slf4j
@Component
public class EvalRunner {

    private static final long FIRST_APP_ID = 900_000_001L;
    private static final long USER_ID = 1L;
    private static final Duration CASE_TIMEOUT = Duration.ofMinutes(10);
    private static final DateTimeFormatter REPORT_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final String CSV_HEADER = "case,actualType,expectedType,seconds,success,files,bytes,error";

    @Resource
    private EvalCaseRegistry evalCaseRegistry;

    @Resource
    private CodeGenWorkflow codeGenWorkflow;

    public Map<String, Object> runAll() {
        List<CaseResult> results = new ArrayList<>();
        long appId = FIRST_APP_ID;

        for (EvalCase evalCase : evalCaseRegistry.all()) {
            long startedAt = System.nanoTime();
            boolean success = false;
            String error = "";

            try {
                deletePreviousOutput(appId);
                Flux<String> result = codeGenWorkflow.executeWorkflowWithFlux(
                        evalCase.prompt(), appId, USER_ID, null);
                result.blockLast(CASE_TIMEOUT);
                success = true;
            } catch (Exception e) {
                error = errorMessage(e);
                log.error("评测用例 {} 执行失败: {}", evalCase.id(), error, e);
            }

            long elapsedMillis = Duration.ofNanos(System.nanoTime() - startedAt).toMillis();
            long files = 0;
            long bytes = 0;
            String actualType = "none";
            try {
                Path generatedDirectory = findGeneratedDirectory(appId);
                if (generatedDirectory == null) {
                    success = false;
                    if (error.isEmpty()) {
                        error = "未找到生成目录";
                    }
                } else {
                    actualType = resolveActualType(generatedDirectory.getFileName().toString());
                    if (!evalCase.expectedType().name().equals(actualType)) {
                        log.warn("评测用例 {} 预期类型 {}，实际类型 {}",
                                evalCase.id(), evalCase.expectedType().name(), actualType);
                    }
                    OutputStats stats = measureOutput(generatedDirectory);
                    files = stats.files();
                    bytes = stats.bytes();
                }
            } catch (IOException e) {
                success = false;
                error = appendError(error, errorMessage(e));
                log.error("统计评测用例 {} 产物失败", evalCase.id(), e);
            }

            results.add(new CaseResult(evalCase.id(), actualType, evalCase.expectedType().name(),
                    elapsedMillis, success, files, bytes, error));
            log.info("评测用例 {} 完成：类型 {}，耗时 {} ms，成功 {}，文件 {}，字节 {}",
                    evalCase.id(), actualType, elapsedMillis, success, files, bytes);
            appId++;
        }

        Path reportPath;
        try {
            reportPath = writeReport(results);
        } catch (IOException e) {
            throw new IllegalStateException("写入评测报告失败: " + errorMessage(e), e);
        }

        long successCount = results.stream().filter(CaseResult::success).count();
        double medianSeconds = medianSeconds(results);
        log.info("评测汇总：成功条数 {}/{}，中位耗时 {} 秒",
                successCount, results.size(), medianSeconds);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", results.size());
        summary.put("success", successCount);
        summary.put("medianSeconds", medianSeconds);
        summary.put("reportPath", reportPath.toString());
        return summary;
    }

    private static void deletePreviousOutput(long appId) throws IOException {
        Path outputRoot = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR);
        for (String prefix : List.of("html_", "multi_file_", "vue_project_")) {
            Path directory = outputRoot.resolve(prefix + appId);
            if (!Files.exists(directory)) {
                continue;
            }
            if (!Files.isDirectory(directory)) {
                throw new IOException("预期产物路径不是目录: " + directory);
            }
            try (Stream<Path> paths = Files.walk(directory)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    private static Path findGeneratedDirectory(long appId) throws IOException {
        Path outputRoot = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR);
        if (!Files.isDirectory(outputRoot)) {
            return null;
        }
        String suffix = "_" + appId;
        try (Stream<Path> paths = Files.list(outputRoot)) {
            return paths.filter(Files::isDirectory)
                    .filter(path -> path.getFileName().toString().endsWith(suffix))
                    .findFirst()
                    .orElse(null);
        }
    }

    private static OutputStats measureOutput(Path directory) throws IOException {
        long fileCount = 0;
        long totalBytes = 0;
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.filter(Files::isRegularFile)
                    .filter(path -> !isBuildOutput(directory.relativize(path)))
                    .toList()) {
                fileCount++;
                totalBytes += Files.size(path);
            }
        }
        return new OutputStats(fileCount, totalBytes);
    }

    private static boolean isBuildOutput(Path relativePath) {
        for (Path part : relativePath) {
            String name = part.toString();
            if (name.equalsIgnoreCase("node_modules") || name.equalsIgnoreCase("dist")) {
                return true;
            }
        }
        return false;
    }

    private static Path writeReport(List<CaseResult> results) throws IOException {
        Path reportDirectory = Path.of("docs", "eval");
        Files.createDirectories(reportDirectory);
        String fileName = "report-" + LocalDateTime.now().format(REPORT_TIMESTAMP) + ".csv";
        Path reportPath = reportDirectory.resolve(fileName);

        List<String> lines = new ArrayList<>(results.size() + 1);
        lines.add(CSV_HEADER);
        for (CaseResult result : results) {
            lines.add(String.join(",",
                    csv(result.id()),
                    csv(result.actualType()),
                    csv(result.expectedType()),
                    String.format(Locale.ROOT, "%.3f", result.elapsedMillis() / 1000.0),
                    Boolean.toString(result.success()),
                    Long.toString(result.files()),
                    Long.toString(result.bytes()),
                    csv(result.error())));
        }
        Files.write(reportPath, lines, java.nio.charset.StandardCharsets.UTF_8);
        return reportPath;
    }

    private static double medianSeconds(List<CaseResult> results) {
        List<Long> elapsedTimes = results.stream()
                .map(CaseResult::elapsedMillis)
                .sorted(Comparator.naturalOrder())
                .toList();
        if (elapsedTimes.isEmpty()) {
            return 0.0;
        }
        int middle = elapsedTimes.size() / 2;
        if (elapsedTimes.size() % 2 == 1) {
            return elapsedTimes.get(middle) / 1000.0;
        }
        return (elapsedTimes.get(middle - 1) + elapsedTimes.get(middle)) / 2000.0;
    }

    private static String csv(String value) {
        if (value.indexOf(',') < 0 && value.indexOf('"') < 0
                && value.indexOf('\n') < 0 && value.indexOf('\r') < 0) {
            return value;
        }
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private static String errorMessage(Exception exception) {
        String message = exception.getMessage();
        return exception.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }

    private static String appendError(String current, String additional) {
        return current.isEmpty() ? additional : current + "; " + additional;
    }

    /**
     * 从产物目录名（html_/multi_file_/vue_project_ + appId）反推实际生成类型。
     * 目录前缀由 CodeGenTypeEnum 的 value 决定，不另外硬编码字符串。
     */
    private static String resolveActualType(String directoryName) {
        for (CodeGenTypeEnum type : CodeGenTypeEnum.values()) {
            if (directoryName.startsWith(type.getValue() + "_")) {
                return type.name();
            }
        }
        return "none";
    }

    private record CaseResult(String id, String actualType, String expectedType,
                              long elapsedMillis, boolean success, long files, long bytes, String error) {
    }

    private record OutputStats(long files, long bytes) {
    }
}
