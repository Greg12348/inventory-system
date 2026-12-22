package com.libo.inventory.common.exception;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Extend in a service's own RestControllerAdvice to opt in to shared MVC errors. */
public abstract class ApiExceptionHandler {
    public record FieldError(String field, String message) {}

    protected ProblemDetail problem(HttpStatus status, String code, String message, HttpServletRequest request) {
        return problem(status, status.getReasonPhrase(), code, message, request);
    }

    protected ProblemDetail problem(HttpStatus status, String title, String code, String message,
                                    HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, message);
        problem.setTitle(title);
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("code", code);
        return problem;
    }

    protected ProblemDetail invalidInput(String message, HttpServletRequest request) {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_INPUT", message, request);
    }

    @ExceptionHandler(RateLimitExceededException.class)
    public ProblemDetail handleRateLimit(RateLimitExceededException exception, HttpServletRequest request) {
        return problem(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMIT_EXCEEDED", exception.getMessage(), request);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ProblemDetail handleParameterValidation(HandlerMethodValidationException exception,
                                                   HttpServletRequest request) {
        if (exception.isForReturnValue()) {
            throw exception;
        }
        ProblemDetail detail = invalidInput("请求参数校验失败", request);
        detail.setProperty("errors", exception.getParameterValidationResults().stream()
                .flatMap(result -> {
                    String name = parameterName(result.getMethodParameter());
                    return result.getResolvableErrors().stream()
                            .map(error -> new FieldError(error instanceof org.springframework.validation.FieldError body
                                    ? body.getField() : name, error.getDefaultMessage()));
                }).toList());
        return detail;
    }

    private static String parameterName(MethodParameter parameter) {
        PathVariable path = parameter.getParameterAnnotation(PathVariable.class);
        RequestParam query = parameter.getParameterAnnotation(RequestParam.class);
        String name = path != null ? path.value() : query != null ? query.value() : "";
        return name.isEmpty() ? parameter.getParameterName() : name;
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ProblemDetail handleInvalidParameter(MethodArgumentTypeMismatchException exception,
                                                HttpServletRequest request) {
        return invalidInput(typeMismatchMessage(exception.getName()), request);
    }

    protected String typeMismatchMessage(String name) {
        return "参数 " + name + " 格式不正确或超出允许的范围";
    }
}
