package com.libo.inventory.exception;

import com.libo.inventory.common.exception.ApiExceptionHandler;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 统一处理库存不存在及非法输入，不拦截其他类型的异常。 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ApiExceptionHandler {

    @ExceptionHandler(InventoryNotFoundException.class)
    public ProblemDetail handleNotFound(InventoryNotFoundException exception,
                                      HttpServletRequest request) {
        return problem(HttpStatus.NOT_FOUND, "Inventory not found", "INVENTORY_NOT_FOUND",
                exception.getMessage(), request);
    }

    @Override
    protected ProblemDetail invalidInput(String message, HttpServletRequest request) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid input", "INVALID_INPUT", message, request);
    }

    @Override
    protected String typeMismatchMessage(String name) {
        return "参数 " + name + " 必须是有效的整数，且不能超出允许的数值范围";
    }
}
