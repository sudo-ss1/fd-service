package com.octabyte.fd;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class FdServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(FdServiceApplication.class, args);
    }
}
