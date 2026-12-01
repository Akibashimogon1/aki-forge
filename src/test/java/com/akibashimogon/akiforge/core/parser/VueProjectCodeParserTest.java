package com.akibashimogon.akiforge.core.parser;

import com.akibashimogon.akiforge.ai.model.VueProjectCodeResult;
import com.akibashimogon.akiforge.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VueProjectCodeParserTest {

    private final VueProjectCodeParser parser = new VueProjectCodeParser();

    @Test
    void parsesMultipleFilesAndPreservesContent() {
        String input = """
                <FILE path="index.html">
                <!doctype html>
                <html>
                    <body>首页</body>
                </html>
                </FILE>
                <FILE path="src/main.js">
                import App from './App.vue'
                createApp(App).mount('#app')
                </FILE>
                """;

        VueProjectCodeResult result = parser.parseCode(input);

        assertEquals(2, result.getFiles().size());
        assertEquals("index.html", result.getFiles().get(0).getPath());
        assertEquals("<!doctype html>\n<html>\n    <body>首页</body>\n</html>",
                result.getFiles().get(0).getContent());
        assertEquals("src/main.js", result.getFiles().get(1).getPath());
        assertEquals("import App from './App.vue'\ncreateApp(App).mount('#app')",
                result.getFiles().get(1).getContent());
    }

    @Test
    void parsesFilesInsideOuterCodeFence() {
        String input = """
                ```text
                <FILE path="index.html">
                <!doctype html>
                </FILE>
                <FILE path="package.json">
                {"scripts":{"build":"vite build"}}
                </FILE>
                ```
                """;

        VueProjectCodeResult result = parser.parseCode(input);

        assertEquals(2, result.getFiles().size());
        assertEquals("index.html", result.getFiles().get(0).getPath());
        assertEquals("package.json", result.getFiles().get(1).getPath());
    }

    @Test
    void rejectsPathTraversal() {
        String input = """
                <FILE path="../etc/passwd">
                unsafe
                </FILE>
                """;

        BusinessException exception = assertThrows(BusinessException.class, () -> parser.parseCode(input));

        assertEquals("文件路径不合法: ../etc/passwd", exception.getMessage());
    }
}
