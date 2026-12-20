package shop.admin;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FeatureHealth {
    @GetMapping("/healthz")
    String health() {
        return "ok";
    }
}
