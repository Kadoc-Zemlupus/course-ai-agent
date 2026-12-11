package com.courseagent;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@MapperScan("com.courseagent.mapper")
public class CourseAiAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(CourseAiAgentApplication.class, args);
    }
}
