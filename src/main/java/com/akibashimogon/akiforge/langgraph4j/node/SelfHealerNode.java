package com.akibashimogon.akiforge.langgraph4j.node;

import com.akibashimogon.akiforge.ai.AiCodeGeneratorService;
import com.akibashimogon.akiforge.ai.model.VueProjectCodeResult;
import com.akibashimogon.akiforge.core.parser.VueProjectCodeParser;
import com.akibashimogon.akiforge.core.saver.VueProjectCodeFileSaverTemplate;
import com.akibashimogon.akiforge.langgraph4j.state.WorkflowContext;
import com.akibashimogon.akiforge.utils.SpringContextUtil;
import lombok.extern.slf4j.Slf4j;
import org.bsc.langgraph4j.action.AsyncNodeAction;
import org.bsc.langgraph4j.prebuilt.MessagesState;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import static org.bsc.langgraph4j.action.AsyncNodeAction.node_async;

@Slf4j
public class SelfHealerNode {

    private static final int MAX_SOURCE_FILES = 6;
    private static final int MAX_BUILD_ERROR_CHARS = 2000;

    public static AsyncNodeAction<MessagesState<String>> create() {
        return node_async(state -> {
            WorkflowContext context = WorkflowContext.getContext(state);
            log.info("执行节点: 自动修复");
            context.setCurrentStep("自动修复");

            try {
                // 自愈 prompt 由系统拼装（源码 + 构建错误日志），必然超过输入护轨的 1000 字上限，
                // 也不是用户输入，所以使用不带护轨的专用服务，避免被 PromptSafetyInputGuardrail 拦下。
                AiCodeGeneratorService generator = SpringContextUtil.getBean(
                        "selfHealerCodeGeneratorService", AiCodeGeneratorService.class);
                VueProjectCodeParser parser = SpringContextUtil.getBean(VueProjectCodeParser.class);
                VueProjectCodeFileSaverTemplate saver =
                        SpringContextUtil.getBean(VueProjectCodeFileSaverTemplate.class);

                SourceBundle source = readCurrentSource(Path.of(context.getGeneratedCodeDir()));
                String repairPrompt = buildRepairPrompt(context, source.content());
                String generatedContent = generator.generateVueProjectCodeStream(repairPrompt)
                        .collectList()
                        .map(chunks -> String.join("", chunks))
                        .block(Duration.ofMinutes(3));
                VueProjectCodeResult result = parser.parseCode(generatedContent);
                validateRepairFiles(result, source.paths());
                saver.saveCode(result, context.getAppId());

                context.setBuildFailed(false);
                context.setBuildErrorLog(null);
                log.info("Vue 项目自动修复完成");
            } catch (Exception e) {
                log.error("Vue 项目自动修复失败: {}", e.getMessage(), e);
            }

            context.setHealCount(context.getHealCount() + 1);
            return WorkflowContext.saveContext(context);
        });
    }

    private static SourceBundle readCurrentSource(Path generatedCodeDir) throws IOException {
        Path root = generatedCodeDir.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            throw new IOException("生成目录不存在: " + root);
        }

        List<Path> sourceFiles;
        try (Stream<Path> paths = Files.walk(root)) {
            sourceFiles = paths
                    .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> shouldInclude(root.relativize(path)))
                    .sorted(Comparator.comparing(path -> root.relativize(path).toString()))
                    .limit(MAX_SOURCE_FILES)
                    .toList();
        }
        if (sourceFiles.isEmpty()) {
            throw new IOException("生成目录中没有可用于修复的源码文件");
        }

        StringBuilder source = new StringBuilder();
        Set<String> sourcePaths = new HashSet<>();
        for (Path file : sourceFiles) {
            if (!source.isEmpty()) {
                source.append("\n\n");
            }
            String relativePath = root.relativize(file).toString().replace(File.separatorChar, '/');
            sourcePaths.add(relativePath);
            source.append("<FILE path=\"")
                    .append(relativePath)
                    .append("\">\n")
                    .append(Files.readString(file, StandardCharsets.UTF_8))
                    .append("\n</FILE>");
        }
        return new SourceBundle(source.toString(), Set.copyOf(sourcePaths));
    }

    private static boolean shouldInclude(Path relativePath) {
        if ("package-lock.json".equalsIgnoreCase(relativePath.getFileName().toString())) {
            return false;
        }
        for (Path segment : relativePath) {
            String name = segment.toString();
            if ("node_modules".equalsIgnoreCase(name) || "dist".equalsIgnoreCase(name)) {
                return false;
            }
        }
        return true;
    }

    private static String buildRepairPrompt(WorkflowContext context, String currentSource) {
        return "原始需求：\n"
                + Objects.toString(context.getOriginalPrompt(), "")
                + "\n\n构建错误日志（最多最近 2000 字符）：\n"
                + tail(Objects.toString(context.getBuildErrorLog(), ""), MAX_BUILD_ERROR_CHARS)
                + "\n\n当前代码：\n"
                + currentSource
                + "\n\n只输出需要修改的文件，使用 <FILE path=\"相对路径\"> ... </FILE> 格式，"
                + "不要重复输出未修改的文件。";
    }

    private static String tail(String value, int maxLength) {
        return value.substring(Math.max(0, value.length() - maxLength));
    }

    /**
     * 只允许写回“已经提供给模型”的文件，避免模型凭空新增或改写未读到的文件。
     * <p>
     * 早期实现是只要出现越界文件就整批拒绝，结果模型顺手多写一个无关文件（例如未被读取的
     * src/views/LoginView.vue）就会让整次自愈失败。这里改为丢弃越界文件、保留合法修复，
     * 只有合法文件为空时才判定自愈失败。
     */
    private static void validateRepairFiles(VueProjectCodeResult result, Set<String> sourcePaths) {
        List<VueProjectCodeResult.VueProjectFile> allowedFiles = new ArrayList<>();
        for (VueProjectCodeResult.VueProjectFile file : result.getFiles()) {
            if (sourcePaths.contains(file.getPath())) {
                allowedFiles.add(file);
            } else {
                log.warn("自愈输出包含未提供或未读取的文件，已忽略: {}", file.getPath());
            }
        }
        if (allowedFiles.isEmpty()) {
            throw new IllegalArgumentException("修复输出没有任何可写入的文件");
        }
        result.setFiles(allowedFiles);
    }

    private record SourceBundle(String content, Set<String> paths) {
    }
}
