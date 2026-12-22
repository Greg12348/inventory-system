package com.libo.inventory.common.web;

import org.springframework.data.domain.Page;

/** Keep Spring Data types out of the JSON contract used by HTTP clients. */
public final class SpringDataPages {
    private SpringDataPages() {}

    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(page.getContent(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }
}
