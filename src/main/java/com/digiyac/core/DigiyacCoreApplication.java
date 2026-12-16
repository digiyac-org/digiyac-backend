package com.digiyac.core;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class DigiyacCoreApplication {

    public static void main(String[] args) {
        SpringApplication.run(DigiyacCoreApplication.class, args);
    }
}
