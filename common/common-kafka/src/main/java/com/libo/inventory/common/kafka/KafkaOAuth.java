package com.libo.inventory.common.kafka;

public final class KafkaOAuth {
    private KafkaOAuth() {}

    /** Preserve explicit JVM allowlists. Never infer trusted URLs from client input. */
    public static void configureDefaultAllowlist() {
        System.getProperties().putIfAbsent("org.apache.kafka.sasl.oauthbearer.allowed.urls",
                "https://localhost:8445/oauth2/token");
    }
}
