package com.zmt.codemother;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
@Disabled("需要本地 MySQL 与 Redis 才能加载上下文；B9 建集成测试基线时改为 Testcontainers 或 profile 隔离后恢复")
class CodeMotherApplicationTests {

    @Test
    void contextLoads() {
    }

}
