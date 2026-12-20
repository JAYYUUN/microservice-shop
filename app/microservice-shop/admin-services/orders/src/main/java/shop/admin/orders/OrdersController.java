package shop.admin.orders;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import shop.admin.FeatureClient;
import org.springframework.security.oauth2.jwt.Jwt;

@Controller
class OrdersController {
    private final FeatureClient clients;

    OrdersController(FeatureClient clients) {
        this.clients = clients;
    }

    record Summary(String orderId, String customerId, String status, OffsetDateTime createdAt, String totalAmount) {}
    record Orders(List<Summary> items, String nextBefore) {}
    record Line(String productId, int quantity, String unitPrice) {}
    record Detail(Summary order, List<Line> items) {}

    @GetMapping("/orders")
    String list(@AuthenticationPrincipal Jwt admin, @RequestParam(defaultValue = "") String status,
                @RequestParam(required = false) Long before,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, Model model) {
        var orders = clients.backend().get().uri(uri -> {
            uri.path("/api/v1/admin/orders").queryParam("status", status);
            if (before != null) uri.queryParam("before", before);
            if (from != null) uri.queryParam("from", from);
            if (to != null) uri.queryParam("to", to);
            return uri.build();
        }).headers(headers -> headers.setBearerAuth(admin.getTokenValue())).retrieve().body(Orders.class);
        model.addAttribute("page", orders);
        model.addAttribute("status", status);
        model.addAttribute("from", from);
        model.addAttribute("to", to);
        return "orders/list";
    }

    @GetMapping("/orders/{id}")
    String detail(@AuthenticationPrincipal Jwt admin, @PathVariable long id, Model model) {
        var order = clients.backend().get().uri("/api/v1/admin/orders/{id}", id)
                .headers(headers -> headers.setBearerAuth(admin.getTokenValue())).retrieve().body(Detail.class);
        model.addAttribute("detail", order);
        return "orders/detail";
    }
}
