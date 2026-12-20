package shop.admin;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

@ControllerAdvice(annotations = Controller.class)
class AdminErrors {
    @ModelAttribute("gatewayCsrf")
    String csrf(@RequestHeader(value = "X-Admin-Csrf", defaultValue = "") String token) {
        return token;
    }

    @ExceptionHandler(RestClientException.class)
    String backend(RestClientException error, HttpServletResponse response, Model model) {
        if (error instanceof RestClientResponseException upstream) {
            if (upstream.getStatusCode().is4xxClientError()) {
                response.setStatus(upstream.getStatusCode().value());
                model.addAttribute("message", "요청한 정보를 확인할 수 없습니다. 입력값과 접근 권한을 확인해 주세요.");
                return "problem";
            }
        }
        response.setStatus(503);
        model.addAttribute("message", "서비스에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.");
        return "problem";
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    String imageSize(HttpServletResponse response, Model model) {
        response.setStatus(413);
        model.addAttribute("message", "2MB 이하의 상품 사진을 선택해 주세요.");
        return "problem";
    }
}
