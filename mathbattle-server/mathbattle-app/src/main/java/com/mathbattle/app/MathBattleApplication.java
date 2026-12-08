package com.mathbattle.app;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "com.mathbattle")
@MapperScan("com.mathbattle.infra.persistence.mapper")
public class MathBattleApplication {
    public static void main(String[] args) {
        SpringApplication.run(MathBattleApplication.class, args);
    }
}
