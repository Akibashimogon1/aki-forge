package com.akibashimogon.akiforge;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest
@TestPropertySource(properties = "DEEPSEEK_API_KEY=test-placeholder")
class AkiForgeApplicationTests {

    @Test
    void contextLoads() {
    }

}
