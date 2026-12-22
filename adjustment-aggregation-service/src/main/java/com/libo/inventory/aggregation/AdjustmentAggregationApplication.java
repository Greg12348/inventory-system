package com.libo.inventory.aggregation;

import com.libo.inventory.common.kafka.KafkaOAuth;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class AdjustmentAggregationApplication {

    public static void main(String[] args) {
        KafkaOAuth.configureDefaultAllowlist();
        SpringApplication.run(AdjustmentAggregationApplication.class, args);
    }
}

