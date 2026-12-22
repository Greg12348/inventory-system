package com.libo.inventory.common.storage;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Opt in to image storage for both provider configuration and dependent beans. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@ConditionalOnProperty(prefix = "storage.image", name = "enabled", havingValue = "true")
public @interface ConditionalOnImageStorageEnabled {
}
