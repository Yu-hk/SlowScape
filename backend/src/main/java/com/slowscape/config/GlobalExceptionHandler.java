package com.slowscape.config;

import com.slowscape.model.ApiResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常兜底 — 把未捕获异常统一转成 ApiResponse 结构，
 * 保证前端 fetch().json() 永远能拿到合法 JSON，而不是 500 HTML 页面。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handle(Exception e) {
        if (e instanceof NoResourceFoundException) {
            return fail(HttpStatus.NOT_FOUND, 4040, "资源不存在");
        }
        if (e instanceof HttpMessageNotReadableException) {
            return fail(HttpStatus.BAD_REQUEST, 4000, "请求体格式错误");
        }
        if (e instanceof MethodArgumentNotValidException validation) {
            String message = validation.getBindingResult().getFieldErrors().stream()
                    .findFirst().map(error -> error.getDefaultMessage()).orElse("请求参数不合法");
            return fail(HttpStatus.BAD_REQUEST, 4000, message);
        }
        if (e instanceof MissingRequestHeaderException) {
            return fail(HttpStatus.UNAUTHORIZED, 4010, "缺少必要的请求头");
        }
        if (e instanceof MethodArgumentTypeMismatchException) {
            return fail(HttpStatus.BAD_REQUEST, 4000, "参数类型错误");
        }
        log.error("[API] 未处理异常", e);
        return fail(HttpStatus.INTERNAL_SERVER_ERROR, 5000, "服务暂时开小差了，请稍后再试");
    }

    private static ResponseEntity<ApiResponse<Void>> fail(HttpStatus status, int code, String message) {
        return ResponseEntity.status(status).body(ApiResponse.fail(code, message));
    }
}
