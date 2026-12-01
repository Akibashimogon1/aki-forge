package com.akibashimogon.akiforge.ai.prompt;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 自愈 prompt 会把源码原样送进模型，源码里的 Vue 插值不能被模板引擎解释。
 */
class NoOpPromptTemplateFactoryTest {

    private final NoOpPromptTemplateFactory factory = new NoOpPromptTemplateFactory();

    @Test
    void keepsVueInterpolationVerbatim() {
        String template = "<template><span>{{ isAdmin ? '管理员' : '普通用户' }}</span></template>";
        String rendered = factory.create(() -> template).render(Map.<String, Object>of());

        assertEquals(template, rendered);
        assertTrue(rendered.contains("{{ isAdmin ? '管理员' : '普通用户' }}"));
    }

    @Test
    void keepsSingleBracesVerbatim() {
        String template = "const data = { id: 1 }; // {notAVariable}";
        String rendered = factory.create(() -> template).render(Map.<String, Object>of("id", 1));

        assertEquals(template, rendered);
    }
}
