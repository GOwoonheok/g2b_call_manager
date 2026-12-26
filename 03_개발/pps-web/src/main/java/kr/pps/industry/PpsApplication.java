package kr.pps.industry;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class PpsApplication {
    public static void main(String[] args) {
        SpringApplication.run(PpsApplication.class, args);
    }
}
