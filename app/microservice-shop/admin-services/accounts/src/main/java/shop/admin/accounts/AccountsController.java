package shop.admin.accounts;

import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import shop.admin.FeatureClient;
import org.springframework.security.oauth2.jwt.Jwt;

@Controller
class AccountsController {
    private final FeatureClient clients;

    AccountsController(FeatureClient clients) {
        this.clients = clients;
    }

    record Account(String customerId, String email, boolean admin, OffsetDateTime createdAt) {}
    record Accounts(List<Account> items, String nextBefore) {}

    @GetMapping("/accounts")
    String accounts(@AuthenticationPrincipal Jwt admin, @RequestParam(defaultValue = "") String email,
                    @RequestParam(required = false) Long before, Model model) {
        var accounts = clients.backend().get().uri(uri -> {
            uri.path("/api/v1/auth/admin/accounts").queryParam("email", email);
            if (before != null) uri.queryParam("before", before);
            return uri.build();
        }).headers(headers -> headers.setBearerAuth(admin.getTokenValue())).retrieve().body(Accounts.class);
        model.addAttribute("page", accounts);
        model.addAttribute("email", email);
        return "accounts/list";
    }
}
