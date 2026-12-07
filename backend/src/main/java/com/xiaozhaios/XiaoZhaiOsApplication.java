package com.xiaozhaios;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan("com.xiaozhaios")
@MapperScan("com.xiaozhaios.**.mapper")
public class XiaoZhaiOsApplication {

    public static void main(String[] args) {
        SpringApplication.run(XiaoZhaiOsApplication.class, args);
    }
}
