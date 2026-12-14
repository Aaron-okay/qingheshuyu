package cn.labmanager.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<?> business(BusinessException exception) {
        return ResponseEntity.status(exception.getStatus())
                .body(Map.of("message", exception.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<?> validation(MethodArgumentNotValidException exception) {
        return ResponseEntity.badRequest()
                .body(
                        Map.of(
                                "message",
                                exception
                                        .getBindingResult()
                                        .getAllErrors()
                                        .get(0)
                                        .getDefaultMessage()));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<?> integrity(DataIntegrityViolationException exception) {
        LOGGER.warn(
                "Database constraint rejected operation: {}", exception.getClass().getSimpleName());
        return ResponseEntity.status(409).body(Map.of("message", "数据已存在或关联发生变化，请刷新后重试"));
    }

    @ExceptionHandler({IllegalArgumentException.class, MaxUploadSizeExceededException.class})
    public ResponseEntity<?> invalid(Exception exception) {
        return ResponseEntity.badRequest().body(Map.of("message", "参数或文件格式不正确，请检查输入（文件最大 5 MB）"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> unexpected(Exception exception) {
        LOGGER.error("Request failed", exception);
        return ResponseEntity.internalServerError().body(Map.of("message", "操作未完成，请稍后重试"));
    }
}
