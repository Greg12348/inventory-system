package com.libo.inventory.approval;

import com.libo.inventory.common.kafka.KafkaOAuth;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class AdjustmentApprovalApplication {

    public static void main(String[] args) {
        KafkaOAuth.configureDefaultAllowlist();
        SpringApplication.run(AdjustmentApprovalApplication.class, args);
    }
}

