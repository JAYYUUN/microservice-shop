package shop.admin;

import org.springframework.security.core.AuthenticatedPrincipal;

public final class AdminSession implements AuthenticatedPrincipal {
    private final String email;
    private final String accessToken;

    AdminSession(String email, String accessToken) {
        this.email = email;
        this.accessToken = accessToken;
    }

    @Override
    public String getName() {
        return email;
    }

    public String accessToken() {
        return accessToken;
    }
}
