package kr.dongguk.waitclass.web;

import kr.dongguk.waitclass.error.BusinessException;
import kr.dongguk.waitclass.tx.TxRetryExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.LinkedHashMap;
import java.util.Map;

/** 모든 오류를 {"error": 코드, "message": 설명} JSON으로 응답. 트랜잭션은 이미 롤백된 상태다. */
@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Map<String, Object>> business(BusinessException e) {
        Map<String, Object> body = body(e.getCode(), e.getMessage());
        int retries = TxRetryExecutor.lastRetries();
        if (retries > 0) body.put("retries", retries);
        return ResponseEntity.status(e.getStatus()).body(body);
    }

    /** DB 제약조건 위반: 응용 프로그램 검사를 우회해도 DB가 최종 방어선 (REQ-14) */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, Object>> integrity(DataIntegrityViolationException e) {
        String state = TxRetryExecutor.sqlState(e);
        String detail = e.getMostSpecificCause().getMessage().split("\n")[0];
        return switch (state == null ? "" : state) {
            case "23505" -> ResponseEntity.status(HttpStatus.CONFLICT).body(body("UNIQUE_VIOLATION", detail));
            case "23514" -> ResponseEntity.badRequest().body(body("CHECK_VIOLATION", detail));
            case "23503" -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(body("FOREIGN_KEY_VIOLATION", detail));
            case "23502" -> ResponseEntity.badRequest().body(body("NOT_NULL_VIOLATION", detail));
            default -> ResponseEntity.badRequest().body(body("INTEGRITY_VIOLATION", detail));
        };
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
    public ResponseEntity<Map<String, Object>> badRequest(Exception e) {
        return ResponseEntity.badRequest().body(body("INVALID_INPUT", "요청 형식이 올바르지 않습니다."));
    }

    /** 없는 주소 (경로 변형 포함) → 404 */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> notFound(NoResourceFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(body("NOT_FOUND", "없는 주소입니다."));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> unexpected(Exception e) {
        log.warn("처리 중 오류 → 트랜잭션 롤백: {}", e.toString());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body("INTERNAL_ERROR", e.getMessage()));
    }

    private static Map<String, Object> body(String code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", code);
        m.put("message", message);
        return m;
    }
}
