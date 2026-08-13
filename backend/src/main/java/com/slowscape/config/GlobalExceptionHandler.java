package com.slowscape.config;

import com.slowscape.model.ApiResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingRequestHeaderException;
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
    public ApiResponse<Void> handle(Exception e) {
        if (e instanceof NoResourceFoundException) {
            return ApiResponse.fail(4040, "资源不存在");
        }
        if (e instanceof HttpMessageNotReadableException) {
            return ApiResponse.fail(4000, "请求体格式错误");
        }
        if (e instanceof MissingRequestHeaderException) {
            return ApiResponse.fail(4010, "缺少必要的请求头");
        }
        if (e instanceof MethodArgumentTypeMismatchException) {
            return ApiResponse.fail(4000, "参数类型错误");
        }
        log.warn("[API] 未处理异常: {}", e.getMessage());
        return ApiResponse.fail(5000, "服务暂时开小差了，请稍后再试");
    }
}
