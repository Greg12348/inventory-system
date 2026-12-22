package com.libo.inventory.common.web;

public final class Pagination {
    public static final int FIRST_PAGE = 0;
    public static final int MIN_SIZE = 1;
    public static final int MAX_SIZE = 100;
    public static final String DEFAULT_PAGE = "" + FIRST_PAGE;
    public static final String DEFAULT_SIZE = "20";

    private Pagination() {}

    public static boolean isValid(int page, int size) {
        return page >= FIRST_PAGE && size >= MIN_SIZE && size <= MAX_SIZE;
    }
}
