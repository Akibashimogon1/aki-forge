package com.akibashimogon.akiforge.langgraph4j.ai;

import com.akibashimogon.akiforge.langgraph4j.model.QualityResult;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuleBasedCodeQualityCheckServiceTest {

    private final RuleBasedCodeQualityCheckService service = new RuleBasedCodeQualityCheckService();

    @Test
    void acceptsValidHtml() {
        QualityResult result = service.checkCodeQuality(validHtml());

        assertTrue(result.getIsValid());
        assertTrue(result.getErrors().isEmpty());
        assertTrue(result.getSuggestions().isEmpty());
    }

    @Test
    void rejectsHtmlWithoutClosingHtmlTag() {
        QualityResult result = service.checkCodeQuality(validHtml().replace("</html>", ""));

        assertFalse(result.getIsValid());
        assertTrue(result.getErrors().stream().anyMatch(error -> error.contains("</html>")));
    }

    @Test
    void rejectsExternalImageUrls() {
        QualityResult result = service.checkCodeQuality(
                validHtml().replace("</body>", "<img src=\"https://images.unsplash.com/photo.jpg\"></body>"));

        assertFalse(result.getIsValid());
        assertTrue(result.getErrors().stream().anyMatch(error -> error.contains("images.unsplash.com")));
        assertTrue(result.getSuggestions().stream().anyMatch(suggestion -> suggestion.contains("CSS")));
    }

    @Test
    void rejectsEmptyContent() {
        QualityResult result = service.checkCodeQuality("");

        assertFalse(result.getIsValid());
    }

    @Test
    void rejectsUnclosedStyleOnLastNonEmptyLine() {
        String truncated = validHtml().replace("</body>\n</html>", "<style>body { color: red; }");
        QualityResult result = service.checkCodeQuality(truncated);

        assertFalse(result.getIsValid());
        assertTrue(result.getErrors().stream().anyMatch(error -> error.contains("疑似截断")));
    }

    private String validHtml() {
        return """
                <!doctype html>
                <html>
                <head><title>门店页面</title></head>
                <body>
                <main>
                <h1>营业时间</h1>
                <p>周一至周五上午九点至下午六点，周末上午十点至晚上八点。</p>
                <p>如需预约或了解节假日安排，请提前联系门店，我们会提供最新信息。</p>
                <p>欢迎到店体验咖啡与轻食，感谢您的支持。</p>
                </main>
                </body>
                </html>
                """;
    }
}
