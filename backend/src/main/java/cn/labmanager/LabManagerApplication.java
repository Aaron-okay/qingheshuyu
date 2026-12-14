package cn.labmanager;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@MapperScan("cn.labmanager.persistence.mapper")
@EnableScheduling
public class LabManagerApplication {
    public static void main(String[] args) {
        SpringApplication.run(LabManagerApplication.class, args);
    }
}
