package shop.auth;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.text.ParseException;
import java.time.OffsetDateTime;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
public class AuthApplication {
    public static void main(String[] args) {
        SpringApplication.run(AuthApplication.class, args);
    }
}

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {
    private static final int TOKEN_LIFETIME_SECONDS = 900;
    private final JdbcClient jdbc;
    private final String issuer;
    private final RSAPrivateCrtKey key;
    private final RSASSAVerifier adminVerifier;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(12);
    private final String dummyHash = passwords.encode("unused-password-hash");

    AuthController(JdbcClient jdbc, @Value("${JWT_ISSUER:microservice-shop/auth}") String issuer,
                   @Value("${JWT_PRIVATE_KEY_FILE}") String privateKeyFile) throws Exception {
        this.jdbc = jdbc;
        this.issuer = issuer;
        var keys = KeyFactory.getInstance("RSA");
        this.key = (RSAPrivateCrtKey) keys.generatePrivate(
                new PKCS8EncodedKeySpec(Files.readAllBytes(Path.of(privateKeyFile))));
        this.adminVerifier = new RSASSAVerifier((RSAPublicKey) keys.generatePublic(
                new RSAPublicKeySpec(key.getModulus(), key.getPublicExponent())));
    }

    record Signup(@Email @NotBlank @Size(max = 254) String email, @NotBlank @Size(min = 8, max = 72) String password) {}
    record Login(@NotBlank @Size(max = 254) String email, @NotBlank @Size(max = 72) String password) {}
    record Customer(long id, String hash, boolean admin) {}

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Long> signup(@Valid @RequestBody Signup input) {
        if (input.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiError(400, "INVALID_REQUEST", "비밀번호는 UTF-8 기준 72바이트 이하여야 합니다.");
        }
        long id = jdbc.sql("""
                INSERT INTO customers(email, password_hash) VALUES (:email, :hash)
                ON CONFLICT (email) DO NOTHING RETURNING customer_id
                """).param("email", normalize(input.email())).param("hash", passwords.encode(input.password()))
                .query(Long.class).optional().orElseThrow(
                        () -> new ApiError(409, "EMAIL_ALREADY_REGISTERED", "이미 등록된 이메일입니다."));
        return Map.of("customerId", id);
    }

    @PostMapping("/login")
    Map<String, Object> login(@Valid @RequestBody Login input) throws JOSEException {
        return token(authenticate(input), false);
    }

    @PostMapping("/admin-login")
    Map<String, Object> adminLogin(@Valid @RequestBody Login input) throws JOSEException {
        return token(authenticate(input), true);
    }

    record Account(String customerId, String email, boolean admin, OffsetDateTime createdAt) {}
    record Accounts(List<Account> items, String nextBefore) {}

    @GetMapping("/admin/accounts")
    Accounts accounts(@RequestHeader(value = "Authorization", required = false) String authorization,
                      @RequestParam(defaultValue = "") @Size(max = 254) String email,
                      @RequestParam(required = false) @Positive Long before) {
        long adminId = requireAdmin(authorization);
        boolean active = jdbc.sql("SELECT is_admin FROM customers WHERE customer_id = :id")
                .param("id", adminId).query(Boolean.class).optional().orElse(false);
        if (!active) {
            throw new ApiError(403, "FORBIDDEN", "관리자 권한이 필요합니다.");
        }
        List<Account> rows = jdbc.sql("""
                SELECT customer_id, email, is_admin, created_at FROM customers
                WHERE (CAST(:before AS bigint) IS NULL OR customer_id < :before)
                AND position(:email in email) > 0
                ORDER BY customer_id DESC LIMIT 21
                """).param("before", before).param("email", normalize(email))
                .query((rs, row) -> new Account(Long.toString(rs.getLong(1)), rs.getString(2), rs.getBoolean(3),
                        rs.getObject(4, OffsetDateTime.class))).list();
        var page = rows.subList(0, Math.min(rows.size(), 20));
        return new Accounts(page, rows.size() > 20 ? page.get(19).customerId() : null);
    }

    private long requireAdmin(String authorization) {
        if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            try {
                var jwt = SignedJWT.parse(authorization.substring(7).trim());
                if (JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm()) && jwt.verify(adminVerifier)) {
                    var claims = jwt.getJWTClaimsSet();
                    if ((issuer + "/admin").equals(claims.getIssuer())
                            && List.of("catalog-admin").equals(claims.getAudience())
                            && claims.getExpirationTime() != null
                            && claims.getExpirationTime().toInstant().isAfter(Instant.now())) {
                        long id = Long.parseLong(claims.getSubject());
                        if (id > 0) {
                            return id;
                        }
                    }
                }
            } catch (ParseException | JOSEException | NumberFormatException ignored) {
                // Use the same response as missing authorization.
            }
        }
        throw new ApiError(401, "UNAUTHORIZED", "관리자 로그인이 필요합니다.");
    }

    private Customer authenticate(Login input) {
        Customer customer = jdbc.sql("SELECT customer_id, password_hash, is_admin FROM customers WHERE email = :email")
                .param("email", normalize(input.email()))
                .query((rs, row) -> new Customer(rs.getLong(1), rs.getString(2), rs.getBoolean(3)))
                .optional().orElse(null);
        boolean matches = input.password().getBytes(StandardCharsets.UTF_8).length <= 72 &&
                passwords.matches(input.password(), customer == null ? dummyHash : customer.hash());
        if (customer == null || !matches) {
            throw new ApiError(401, "INVALID_CREDENTIALS", "이메일 또는 비밀번호가 올바르지 않습니다.");
        }
        return customer;
    }

    private Map<String, Object> token(Customer customer, boolean admin) throws JOSEException {
        var claims = new JWTClaimsSet.Builder().issuer(admin ? issuer + "/admin" : issuer)
                .subject(Long.toString(customer.id()))
                .expirationTime(Date.from(Instant.now().plusSeconds(TOKEN_LIFETIME_SECONDS)));
        if (admin) {
            if (!customer.admin()) {
                throw new ApiError(403, "FORBIDDEN", "관리자 권한이 필요합니다.");
            }
            claims.audience("catalog-admin");
        }
        SignedJWT token = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims.build());
        token.sign(new RSASSASigner(key));
        return Map.of("accessToken", token.serialize(), "tokenType", "Bearer", "expiresIn", TOKEN_LIFETIME_SECONDS);
    }

    private String normalize(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }
}
