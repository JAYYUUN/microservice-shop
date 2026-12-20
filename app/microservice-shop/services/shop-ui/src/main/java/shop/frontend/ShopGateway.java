package shop.frontend;

import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@RestController
class ShopGateway {
    private static final String CUSTOMER = "shop.customer";
    private static final int MAX_REQUEST = 64 * 1024;
    private static final int MAX_RESPONSE = 4 * 1024 * 1024;

    private final RestClient client;
    private final URI auth;
    private final URI products;
    private final URI orders;
    private final URI notifications;
    private final HttpSessionCsrfTokenRepository csrfTokens;

    ShopGateway(@Value("${shop.auth-url}") URI auth, @Value("${shop.product-url}") URI products,
                @Value("${shop.order-url}") URI orders, @Value("${shop.notification-url}") URI notifications,
                HttpSessionCsrfTokenRepository csrfTokens) {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(60));
        this.client = RestClient.builder().requestFactory(factory).build();
        this.auth = auth;
        this.products = products;
        this.orders = orders;
        this.notifications = notifications;
        this.csrfTokens = csrfTokens;
    }

    private record Customer(String id, String accessToken, Instant expiresAt) {}
    record LoginResult(String accessToken) {}
    record SessionView(String customerId, String csrfToken) {}
    record AccountView(String customerId) {}

    @GetMapping("/healthz")
    String health() {
        return "ok";
    }

    @GetMapping("/api/v1/auth/session")
    SessionView session(HttpServletRequest request, CsrfToken csrf) {
        var customer = sessionCustomer(request);
        return new SessionView(customer == null ? null : customer.id(), csrf.getToken());
    }

    @PostMapping("/api/v1/auth/logout")
    ResponseEntity<AccountView> logout(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) session.invalidate();
        String cookieName = request.getServletContext().getSessionCookieConfig().getName();
        var expired = ResponseCookie.from(cookieName, "").path("/").maxAge(Duration.ZERO)
                .httpOnly(true).secure(request.isSecure()).sameSite("Lax").build();
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, expired.toString()).body(new AccountView(null));
    }

    @PostMapping(value = "/api/v1/auth/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> login(HttpServletRequest request, HttpServletResponse response) throws IOException {
        var payload = request.getInputStream().readNBytes(MAX_REQUEST + 1);
        if (payload.length > MAX_REQUEST) return tooLarge();
        try {
            return client.post().uri(auth.resolve("/api/v1/auth/login")).contentType(MediaType.APPLICATION_JSON)
                    .body(payload).exchange((outbound, upstream) -> {
                        if (!upstream.getStatusCode().is2xxSuccessful()) return copy(upstream);
                        LoginResult result = upstream.bodyTo(LoginResult.class);
                        var customer = customerFrom(result);
                        if (customer == null) return unavailable();
                        request.getSession();
                        request.changeSessionId();
                        request.getSession(false).setAttribute(CUSTOMER, customer);
                        csrfTokens.saveToken(null, request, response);
                        return ResponseEntity.ok(new AccountView(customer.id()));
                    });
        } catch (RestClientException error) {
            return unavailable();
        }
    }

    @PostMapping(value = "/api/v1/auth/signup", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> signup(HttpServletRequest request) throws IOException {
        return forward(auth, request, null);
    }

    @GetMapping({"/api/v1/products", "/api/v1/products/{id:[0-9]+}", "/api/v1/products/{id:[0-9]+}/image"})
    ResponseEntity<?> products(HttpServletRequest request) throws IOException {
        return forward(products, request, null);
    }

    @RequestMapping(path = "/api/v1/orders", method = {RequestMethod.GET, RequestMethod.POST})
    ResponseEntity<?> orders(HttpServletRequest request) throws IOException {
        return protectedRequest(orders, request);
    }

    @GetMapping("/api/v1/orders/{id:[0-9]+}")
    ResponseEntity<?> order(HttpServletRequest request) throws IOException {
        return protectedRequest(orders, request);
    }

    @GetMapping("/api/v1/notifications")
    ResponseEntity<?> notifications(HttpServletRequest request) throws IOException {
        return protectedRequest(notifications, request);
    }

    private ResponseEntity<?> protectedRequest(URI backend, HttpServletRequest request) throws IOException {
        var customer = sessionCustomer(request);
        if (customer == null) {
            return ResponseEntity.status(401).body(Map.of("code", "UNAUTHORIZED", "message", "로그인이 필요합니다."));
        }
        return forward(backend, request, customer);
    }

    private ResponseEntity<?> forward(URI backend, HttpServletRequest request, Customer customer) throws IOException {
        String path = request.getRequestURI();
        String query = request.getQueryString();
        URI target = backend.resolve(path + (query == null ? "" : "?" + query));
        var outbound = client.method(HttpMethod.valueOf(request.getMethod())).uri(target);
        if (customer != null) outbound.headers(headers -> headers.setBearerAuth(customer.accessToken()));
        if (request.getMethod().equals("POST")) {
            if (request.getContentType() == null ||
                    !MediaType.APPLICATION_JSON.isCompatibleWith(MediaType.parseMediaType(request.getContentType()))) {
                return ResponseEntity.status(415).body(Map.of("code", "INVALID_REQUEST", "message", "JSON 요청이 필요합니다."));
            }
            var payload = request.getInputStream().readNBytes(MAX_REQUEST + 1);
            if (payload.length > MAX_REQUEST) return tooLarge();
            outbound.contentType(MediaType.APPLICATION_JSON).body(payload);
        }
        try {
            return outbound.exchange((sent, upstream) -> {
                if (customer != null && upstream.getStatusCode().value() == 401) {
                    var session = request.getSession(false);
                    if (session != null && session.getAttribute(CUSTOMER) == customer) {
                        session.removeAttribute(CUSTOMER);
                    }
                }
                return copy(upstream);
            });
        } catch (RestClientException error) {
            return unavailable();
        }
    }

    private ResponseEntity<?> copy(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse upstream)
            throws IOException {
        var response = ResponseEntity.status(upstream.getStatusCode());
        var headers = upstream.getHeaders();
        if (headers.getContentType() != null) response.contentType(headers.getContentType());
        if (headers.getCacheControl() != null) response.header("Cache-Control", headers.getCacheControl());
        URI location = headers.getLocation();
        if (location != null && !location.isAbsolute() && location.getRawAuthority() == null
                && location.getPath() != null && location.getPath().startsWith("/api/v1/orders/")) {
            response.location(location);
        }
        byte[] body = upstream.getBody().readNBytes(MAX_RESPONSE + 1);
        return body.length <= MAX_RESPONSE ? response.body(body) : unavailable();
    }

    private Customer sessionCustomer(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null || !(session.getAttribute(CUSTOMER) instanceof Customer customer)) return null;
        if (customer.expiresAt().isAfter(Instant.now())) return customer;
        session.removeAttribute(CUSTOMER);
        return null;
    }

    private Customer customerFrom(LoginResult result) {
        if (result == null || result.accessToken() == null) return null;
        try {
            // The token comes from the configured auth service and is verified by the downstream services.
            var claims = SignedJWT.parse(result.accessToken()).getJWTClaimsSet();
            var expires = claims.getExpirationTime();
            String id = claims.getSubject();
            if (id != null && id.matches("[1-9][0-9]*") && expires != null && expires.toInstant().isAfter(Instant.now())) {
                return new Customer(id, result.accessToken(), expires.toInstant());
            }
        } catch (ParseException ignored) {
            // Reject a malformed response from auth.
        }
        return null;
    }

    private ResponseEntity<Map<String, String>> tooLarge() {
        return ResponseEntity.status(413).body(Map.of("code", "REQUEST_TOO_LARGE", "message", "요청 크기가 너무 큽니다."));
    }

    private ResponseEntity<Map<String, String>> unavailable() {
        return ResponseEntity.status(502).body(Map.of("code", "SERVICE_UNAVAILABLE", "message", "잠시 후 다시 시도해 주세요."));
    }
}
