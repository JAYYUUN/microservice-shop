package shop.inventory;

import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

final class ApiError extends RuntimeException {
    final int status;
    final String code;
    final Map<String, ?> details;

    ApiError(int status, String code, String message) {
        this(status, code, message, null);
    }

    ApiError(int status, String code, String message, Map<String, ?> details) {
        super(message);
        this.status = status;
        this.code = code;
        this.details = details;
    }
}

@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler(ApiError.class)
    ResponseEntity<Map<String, Object>> apiError(ApiError error) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", error.code);
        body.put("message", error.getMessage());
        if (error.details != null) {
            body.put("details", error.details);
        }
        var response = ResponseEntity.status(error.status);
        if (error.code.equals("UNAUTHORIZED")) {
            response.header("WWW-Authenticate", "Bearer");
        }
        return response.body(body);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class,
            HandlerMethodValidationException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<Map<String, Object>> invalidInput() {
        return apiError(new ApiError(400, "INVALID_REQUEST", "입력값을 확인해 주세요."));
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<Map<String, Object>> databaseError(RuntimeException error) {
        LoggerFactory.getLogger(ApiErrors.class).warn("Database operation failed ({})", error.getClass().getSimpleName());
        return apiError(new ApiError(503, "INVENTORY_UNAVAILABLE", "잠시 후 다시 시도해 주세요."));
    }
}
