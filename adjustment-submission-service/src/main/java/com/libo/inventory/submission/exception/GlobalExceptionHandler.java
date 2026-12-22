package com.libo.inventory.submission.exception;

import com.libo.inventory.common.exception.ApiExceptionHandler;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.converter.HttpMessageNotReadableException;

import java.util.List;

@RestControllerAdvice
public class GlobalExceptionHandler extends ApiExceptionHandler {
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ProblemDetail handleForbidden(org.springframework.security.access.AccessDeniedException exception,
                                         HttpServletRequest request) {
        return problem(HttpStatus.FORBIDDEN, "FORBIDDEN", exception.getMessage(), request);
    }

    @ExceptionHandler(org.springframework.security.authentication.AuthenticationCredentialsNotFoundException.class)
    public ProblemDetail handleUnauthenticated(
            org.springframework.security.authentication.AuthenticationCredentialsNotFoundException exception,
            HttpServletRequest request) {
        return problem(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", exception.getMessage(), request);
    }
    @ExceptionHandler(InvalidNotificationQueryException.class)
    public ProblemDetail handleInvalidNotificationQuery(InvalidNotificationQueryException exception,
                                                        HttpServletRequest request) {
        return invalidInput(exception.getMessage(), request);
    }
    @ExceptionHandler(InvalidHistoryQueryException.class)
    public ProblemDetail handleInvalidHistoryQuery(InvalidHistoryQueryException exception,
                                                   HttpServletRequest request) {
        return invalidInput(exception.getMessage(), request);
    }
    @ExceptionHandler(NotificationNotFoundException.class)
    public ProblemDetail handleNotificationNotFound(NotificationNotFoundException exception,
                                                    HttpServletRequest request) {
        return problem(HttpStatus.NOT_FOUND, "NOTIFICATION_NOT_FOUND", exception.getMessage(), request);
    }
    @ExceptionHandler(TestDataCleanupUnavailableException.class)
    public ProblemDetail handleCleanupUnavailable(TestDataCleanupUnavailableException exception,
                                                  HttpServletRequest request) {
        return problem(HttpStatus.NOT_FOUND, "TEST_DATA_CLEANUP_UNAVAILABLE", exception.getMessage(), request);
    }
    @ExceptionHandler(InvalidRejectionDescriptionException.class)
    public ProblemDetail handleInvalidRejectionDescription(InvalidRejectionDescriptionException exception,
                                                           HttpServletRequest request) {
        return invalidInput(exception.getMessage(), request);
    }
    @ExceptionHandler(SubmissionNotFoundException.class)
    public ProblemDetail handleSubmissionNotFound(SubmissionNotFoundException exception,
                                                  HttpServletRequest request) {
        return problem(HttpStatus.NOT_FOUND, "SUBMISSION_NOT_FOUND", exception.getMessage(), request);
    }

    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    public ProblemDetail duplicateOperation(org.springframework.dao.DataIntegrityViolationException exception,
            jakarta.servlet.http.HttpServletRequest request) {
        // A concurrent decision on another application can win the unique index after the pre-check.
        if (!(exception instanceof org.springframework.dao.DuplicateKeyException)
                && !(exception.getMostSpecificCause() instanceof java.sql.SQLException sql
                    && sql.getErrorCode() == 1062 && sql.getMessage().contains("operation_id"))) {
            throw exception;
        }
        return problem(HttpStatus.CONFLICT, "DUPLICATE_OPERATION", "操作 ID 冲突", request);
    }

    @ExceptionHandler(SubmissionAlreadyProcessedException.class)
    public ProblemDetail handleSubmissionAlreadyProcessed(SubmissionAlreadyProcessedException exception,
                                                          HttpServletRequest request) {
        return problem(HttpStatus.CONFLICT, "SUBMISSION_ALREADY_PROCESSED", exception.getMessage(), request);
    }

    // Body 字段校验失败时给调用方返回具体字段，方便表单定位错误。
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException exception,
                                         HttpServletRequest request) {
        ProblemDetail detail = invalidInput("请求字段校验失败", request);
        List<FieldError> errors = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldError(error.getField(), error.getDefaultMessage()))
                .toList();
        detail.setProperty("errors", errors);
        return detail;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleUnreadableBody(HttpMessageNotReadableException exception,
                                             HttpServletRequest request) {
        return invalidInput("请求 Body 缺失或 JSON 格式、字段类型、requestType 枚举值不正确", request);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ProblemDetail handleMissingParameter(MissingServletRequestParameterException exception,
                                                HttpServletRequest request) {
        return invalidInput("缺少参数 " + exception.getParameterName(), request);
    }

    @ExceptionHandler(InventoryQueryException.class)
    public ProblemDetail handleInventoryQuery(InventoryQueryException exception,
                                              HttpServletRequest request) {
        return problem(exception.getStatus(), exception.getCode(), exception.getMessage(), request);
    }
}
