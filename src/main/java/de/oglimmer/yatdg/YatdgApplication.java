package de.oglimmer.yatdg;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication
@EnableAsync
public class YatdgApplication {
    public static void main(String[] args) {
        SpringApplication.run(YatdgApplication.class, args);
    }
}
