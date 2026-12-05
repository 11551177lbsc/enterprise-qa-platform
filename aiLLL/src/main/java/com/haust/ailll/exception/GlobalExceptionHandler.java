package com.haust.ailll.exception;

import com.haust.ailll.util.ResultUtil;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ResultUtil> handleInvalidInput(Exception exception) {
        return error(HttpStatus.BAD_REQUEST, "请求参数格式无效");
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ResultUtil> handleStatus(ResponseStatusException exception) {
        return error(exception.getStatusCode(), exception.getReason() == null ? "请求失败" : exception.getReason());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ResultUtil> handleBadRequest(IllegalArgumentException exception) {
        return error(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ResultUtil> handleValidation(MethodArgumentNotValidException exception) {
        String message = exception.getBindingResult().getFieldErrors().isEmpty()
                ? "请求参数校验失败"
                : exception.getBindingResult().getFieldErrors().get(0).getField() + " 参数无效";
        return error(HttpStatus.BAD_REQUEST, message);
    }

    @ExceptionHandler(SecurityException.class)
    public ResponseEntity<ResultUtil> handleForbidden(SecurityException exception) {
        return error(HttpStatus.FORBIDDEN, exception.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ResultUtil> handleException(Exception exception) {
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "服务执行失败");
    }

    private static ResponseEntity<ResultUtil> error(HttpStatusCode status, String message) {
        ResultUtil result = ResultUtil.error(message);
        result.setCode(status.value());
        return ResponseEntity.status(status).body(result);
    }
}
